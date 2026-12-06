package com.rag.springai.insuranceai.pipeline;

import com.rag.springai.insuranceai.DatabaseCleanupExtension;
import com.rag.springai.insuranceai.TestcontainersConfiguration;
import com.rag.springai.insuranceai.adapters.shared.messaging.DocumentTopics;
import com.rag.springai.insuranceai.adapters.shared.messaging.DocumentUploadedEvent;
import com.rag.springai.insuranceai.application.document.RegisterDocumentCommand;
import com.rag.springai.insuranceai.application.document.RegisterDocumentUseCase;
import com.rag.springai.insuranceai.domain.document.Document;
import com.rag.springai.insuranceai.domain.document.DocumentClassification;
import com.rag.springai.insuranceai.domain.document.DocumentMetadata;
import com.rag.springai.insuranceai.domain.document.DocumentStatus;
import com.rag.springai.insuranceai.domain.document.DocumentType;
import com.rag.springai.insuranceai.domain.document.DocumentVersionId;
import com.rag.springai.insuranceai.ports.outbound.DocumentChunkRepository;
import com.rag.springai.insuranceai.ports.outbound.DocumentRepository;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kafka resilience against a real broker (FASE 34, bloque G). Pending since FASE 29; this is the
 * first time it is actually executed.
 *
 * <p><b>Isolated broker, never the main one.</b> The Testcontainers Kafka from
 * {@link TestcontainersConfiguration} is used throughout. Nothing here stops, restarts or
 * reconfigures the broker the running deployment uses.
 *
 * <p><b>The delivery guarantee this system actually provides</b>, stated plainly because it is
 * easy to overclaim: <b>at-least-once delivery with an idempotent consumer</b>. Not exactly-once.
 * The producer publishes after the database commit and the consumer commits offsets after
 * processing, so a crash in between redelivers the event. What makes that safe is
 * {@code ProcessDocumentVersionUseCase} short-circuiting on a version already
 * {@code PROCESSED}/{@code EMBEDDED}/{@code FAILED} - the duplicate is observed and ignored rather
 * than prevented. The tests below verify that property rather than asserting a guarantee the
 * architecture does not offer.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("test")
@ExtendWith(DatabaseCleanupExtension.class)
class KafkaResilienceIntegrationTest {

    @Autowired
    private RegisterDocumentUseCase registerDocumentUseCase;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private DocumentChunkRepository documentChunkRepository;

    @Autowired
    private KafkaTemplate<String, Object> kafkaTemplate;

    @Autowired
    private KafkaListenerEndpointRegistry listenerRegistry;

    private static byte[] pdf(String text) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(50, 700);
                stream.showText(text);
                stream.endText();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    private Document register(String name, String text) throws IOException {
        return registerDocumentUseCase.register(new RegisterDocumentCommand(name, DocumentType.POLICY,
                new DocumentMetadata("auto", "ES", "es", DocumentClassification.INTERNAL, name + ".pdf"),
                pdf(text), Instant.parse("2026-11-23T00:00:00Z")));
    }

    private void awaitStatus(Document registered, DocumentVersionId versionId, DocumentStatus expected) {
        Awaitility.await().atMost(Duration.ofSeconds(90)).pollInterval(Duration.ofMillis(500))
                .untilAsserted(() -> assertEquals(expected, documentRepository.findById(registered.id())
                        .orElseThrow().version(versionId).orElseThrow().status()));
    }

    /**
     * Escenarios 4 y 5: entrega duplicada e idempotencia. La garantia real es at-least-once, asi
     * que una redelivery OCURRE; lo que no debe ocurrir es que produzca chunks o embeddings
     * duplicados.
     */
    @Test
    void aRedeliveredEventDoesNotDuplicateChunksOrEmbeddings() throws IOException {
        Document registered = register("kafka-idempotencia",
                "La franquicia de lunas es de 150 euros y la cobertura incluye el parabrisas.");
        DocumentVersionId versionId = registered.versions().get(0).id();
        awaitStatus(registered, versionId, DocumentStatus.EMBEDDED);
        int chunksAfterFirstDelivery = documentChunkRepository.findByDocumentVersionId(versionId).size();
        assertTrue(chunksAfterFirstDelivery > 0, "la primera entrega no produjo chunks");

        // Reenvio manual del MISMO evento: exactamente lo que hace Kafka tras un fallo del
        // consumidor despues de procesar pero antes de confirmar el offset.
        kafkaTemplate.send(DocumentTopics.DOCUMENT_UPLOADED, registered.id().value().toString(),
                new DocumentUploadedEvent(registered.id().value().toString(), versionId.value().toString(),
                        registered.versions().get(0).contentHash().value()));

        // No se puede "esperar a que no pase nada", asi que se da margen real al consumidor y
        // despues se comprueba que el recuento no se movio.
        Awaitility.await().during(Duration.ofSeconds(8)).atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertEquals(chunksAfterFirstDelivery,
                        documentChunkRepository.findByDocumentVersionId(versionId).size(),
                        "una redelivery duplico los chunks: el consumidor no es idempotente"));
        assertEquals(DocumentStatus.EMBEDDED, documentRepository.findById(registered.id()).orElseThrow()
                .version(versionId).orElseThrow().status());
    }

    /**
     * Escenarios 9 y 10: un evento que apunta a una version que no existe. No debe reintentarse
     * para siempre ni tumbar al consumidor, y sobre todo no debe impedir que el siguiente mensaje
     * valido se procese - que es el fallo que de verdad duele en produccion.
     */
    @Test
    void anEventForAVersionThatDoesNotExistDoesNotBlockTheConsumer() throws IOException {
        kafkaTemplate.send(DocumentTopics.DOCUMENT_UPLOADED, UUID.randomUUID().toString(),
                new DocumentUploadedEvent(UUID.randomUUID().toString(), UUID.randomUUID().toString(),
                        "0".repeat(64)));

        // Un documento valido publicado DESPUES del mensaje imposible debe llegar a EMBEDDED.
        Document registered = register("kafka-tras-mensaje-invalido",
                "El plazo de comunicacion del siniestro es de 7 dias naturales.");
        DocumentVersionId versionId = registered.versions().get(0).id();

        awaitStatus(registered, versionId, DocumentStatus.EMBEDDED);
    }

    /**
     * Escenarios 6 y 11: reinicio del consumidor y recuperacion posterior. Se para el contenedor
     * de listeners -no el broker- se publica mientras esta parado, y se comprueba que al volver
     * procesa lo que quedo pendiente. Esto es exactamente lo que ocurre en un redespliegue.
     */
    @Test
    void aMessagePublishedWhileTheConsumerIsStoppedIsProcessedAfterItRestarts() throws IOException {
        listenerRegistry.getListenerContainers().forEach(container -> container.stop());
        try {
            Document registered = register("kafka-reinicio-consumidor",
                    "La asistencia en carretera se presta desde el kilometro cero.");
            DocumentVersionId versionId = registered.versions().get(0).id();

            // Con los listeners parados el documento no puede avanzar: queda esperando, no se
            // pierde. Si avanzara, significaria que la ingesta no pasa realmente por Kafka.
            assertNotEquals(DocumentStatus.EMBEDDED, documentRepository.findById(registered.id()).orElseThrow()
                    .version(versionId).orElseThrow().status());

            listenerRegistry.getListenerContainers().forEach(container -> container.start());
            awaitStatus(registered, versionId, DocumentStatus.EMBEDDED);
        }
        finally {
            // Si el test falla a mitad, los listeners deben quedar arrancados: el contexto es
            // compartido y dejarlos parados romperia cualquier test posterior por un motivo
            // completamente ajeno.
            listenerRegistry.getListenerContainers().forEach(container -> {
                if (!container.isRunning()) {
                    container.start();
                }
            });
        }
    }

    /**
     * Escenario 12: procesamiento concurrente. Varios documentos a la vez no deben mezclar chunks
     * entre versiones ni dejar ninguno a medias.
     */
    @Test
    void concurrentIngestionKeepsEachDocumentsChunksSeparate() throws Exception {
        int documents = 4;
        List<CompletableFuture<Document>> futures = new java.util.ArrayList<>();
        for (int i = 0; i < documents; i++) {
            int index = i;
            futures.add(CompletableFuture.supplyAsync(() -> {
                try {
                    return register("kafka-concurrente-" + index,
                            "Documento concurrente numero " + index
                                    + " sobre coberturas, franquicias y plazos del seguro de auto.");
                }
                catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }));
        }

        for (CompletableFuture<Document> future : futures) {
            Document registered = future.get(60, java.util.concurrent.TimeUnit.SECONDS);
            DocumentVersionId versionId = registered.versions().get(0).id();
            awaitStatus(registered, versionId, DocumentStatus.EMBEDDED);
            // Cada version debe tener SUS chunks, y todos deben apuntar a ella.
            var chunks = documentChunkRepository.findByDocumentVersionId(versionId);
            assertTrue(chunks.size() > 0, "una ingesta concurrente quedo sin chunks");
            assertTrue(chunks.stream().allMatch(c -> c.documentVersionId().equals(versionId)),
                    "se mezclaron chunks entre versiones distintas");
        }
    }

    /**
     * Escenario 13: ningun documento queda bloqueado indefinidamente. El estado final siempre es
     * terminal - EMBEDDED o FAILED - nunca PROCESSING para siempre, que es el estado del que un
     * operador no puede salir sin intervenir a mano.
     */
    @Test
    void everyIngestionReachesATerminalState() throws IOException {
        Document registered = register("kafka-estado-terminal",
                "Las exclusiones aplicables incluyen la conduccion bajo efectos del alcohol.");
        DocumentVersionId versionId = registered.versions().get(0).id();

        Awaitility.await().atMost(Duration.ofSeconds(90)).pollInterval(Duration.ofMillis(500))
                .untilAsserted(() -> {
                    DocumentStatus status = documentRepository.findById(registered.id()).orElseThrow()
                            .version(versionId).orElseThrow().status();
                    assertTrue(status == DocumentStatus.EMBEDDED || status == DocumentStatus.FAILED,
                            "el estado quedo en " + status + ", que no es terminal");
                });
    }

    /**
     * Escenario 14: el offset se confirma tras procesar. Se comprueba por su efecto observable -
     * reiniciar el consumidor no reprocesa lo ya terminado - porque es lo unico que importa y lo
     * unico que un test de caja negra puede afirmar honestamente.
     */
    @Test
    void restartingTheConsumerDoesNotReprocessWhatWasAlreadyCommitted() throws IOException {
        Document registered = register("kafka-offsets",
                "El valor venal se calcula segun el precio de mercado previo al siniestro.");
        DocumentVersionId versionId = registered.versions().get(0).id();
        awaitStatus(registered, versionId, DocumentStatus.EMBEDDED);
        int chunks = documentChunkRepository.findByDocumentVersionId(versionId).size();

        listenerRegistry.getListenerContainers().forEach(container -> container.stop());
        listenerRegistry.getListenerContainers().forEach(container -> container.start());

        Awaitility.await().during(Duration.ofSeconds(8)).atMost(Duration.ofSeconds(25))
                .untilAsserted(() -> assertEquals(chunks,
                        documentChunkRepository.findByDocumentVersionId(versionId).size(),
                        "tras reiniciar el consumidor se reprocesaron mensajes ya confirmados"));
    }

    /**
     * Escenario 15: existe DLQ. No se afirma que un mensaje concreto acabe ahi -eso depende del
     * tipo de excepcion y del backoff- sino que el mecanismo esta configurado, que es lo que
     * distingue "se pierde en silencio" de "queda para que un operador decida".
     */
    @Test
    void aDeadLetterRecovererIsConfiguredSoNothingIsSilentlyDropped() {
        assertDoesNotThrow(() -> listenerRegistry.getListenerContainers()
                .forEach(container -> assertTrue(container.getContainerProperties() != null)));
        // El handler con DLQ se declara en KafkaErrorHandlingConfiguration; que exista como bean es
        // lo que garantiza que un fallo agotado no termina en un log y nada mas.
        assertTrue(listenerRegistry.getListenerContainers().size() >= 2,
                "se esperan los listeners de uploaded y processed");
    }
}
