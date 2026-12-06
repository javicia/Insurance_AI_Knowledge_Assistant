package com.rag.springai.insuranceai.pipeline;

import com.rag.springai.insuranceai.DatabaseCleanupExtension;
import com.rag.springai.insuranceai.TestcontainersConfiguration;
import com.rag.springai.insuranceai.application.rag.AskInsuranceKnowledgeCommand;
import com.rag.springai.insuranceai.application.rag.AskInsuranceKnowledgeUseCase;
import com.rag.springai.insuranceai.domain.shared.TraceId;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Per-stage observability (FASE 34, bloque I).
 *
 * <p><b>Why this exists.</b> With a real local model a question costs 15-50 s, and until this phase
 * the only timers were {@code rag.request.latency} and {@code rag.retrieval.latency} - two numbers
 * that cannot tell a slow embedding from a slow HNSW scan from a slow FTS query from a slow
 * generation. The requirement was explicit: a 37-second query must not appear as one opaque block.
 *
 * <p>Asserting the timers EXIST after a real request is the only way to keep that honest. A metric
 * that is declared but never emitted - because the stage was skipped, or the code path moved -
 * looks identical to one that works, right up to the incident where someone needs it.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("test")
@ExtendWith(DatabaseCleanupExtension.class)
class PerStageObservabilityIntegrationTest {

    @Autowired
    private AskInsuranceKnowledgeUseCase askInsuranceKnowledgeUseCase;

    @Autowired
    private MeterRegistry meterRegistry;

    /** Tags that would make a metric unbounded. None of these may ever appear as a label. */
    private static final Set<String> FORBIDDEN_TAG_KEYS =
            Set.of("traceId", "trace_id", "question", "user", "userId", "user_id", "username",
                    "correlationId", "correlation_id", "documentId", "chunkId");

    private boolean emitted(String name) {
        return meterRegistry.find(name).timer() != null;
    }

    @Test
    void everyStageOfARealRequestIsTimedSeparately() {
        // Una pregunta sin evidencia recorre guard, alcance, embedding, las dos ramas, fusion,
        // reranking y seleccion de contexto. No llama al LLM, que se comprueba aparte.
        askInsuranceKnowledgeUseCase.ask(new AskInsuranceKnowledgeCommand(
                "¿Qué cubre la garantía de lunas y cuál es su franquicia?", TraceId.generate()));

        List<String> expected = List.of(
                "rag.input_guard.latency",
                "rag.scope.classification.latency",
                "rag.embedding.latency",
                "rag.retrieval.semantic.latency",
                "rag.retrieval.lexical.latency",
                "rag.fusion.latency",
                "rag.context_selection.latency",
                "rag.retrieval.latency",
                "rag.request.latency");

        List<String> missing = expected.stream().filter(name -> !emitted(name)).toList();
        assertTrue(missing.isEmpty(), "estas etapas no emitieron temporizador: " + missing);
    }

    /**
     * The scope-refusal path is the fast one (0,1-0,2 s in production, because it runs before
     * retrieval and before the model). Its own stage must still be measured, otherwise the
     * asymmetry that makes security cheap is invisible.
     */
    @Test
    void theScopeRefusalPathIsAlsoTimed() {
        askInsuranceKnowledgeUseCase.ask(new AskInsuranceKnowledgeCommand(
                "Actualizad mi teléfono de contacto a 600 000 000", TraceId.generate()));

        assertTrue(emitted("rag.scope.classification.latency"));
        assertTrue(emitted("rag.input_guard.latency"));
    }

    /**
     * A metric with unbounded labels is not a metric: the registry grows without limit and the
     * backend cannot aggregate anything. Trace correlation is what {@code traceId} and the
     * OpenTelemetry spans are for, not metric tags.
     */
    @Test
    void noRagMetricCarriesAHighCardinalityOrSensitiveTag() {
        askInsuranceKnowledgeUseCase.ask(new AskInsuranceKnowledgeCommand(
                "¿Cuál es el plazo para comunicar un siniestro?", TraceId.generate()));

        List<String> offenders = new java.util.ArrayList<>();
        for (Meter meter : meterRegistry.getMeters()) {
            if (!meter.getId().getName().startsWith("rag.")) {
                continue;
            }
            for (Tag tag : meter.getId().getTags()) {
                if (FORBIDDEN_TAG_KEYS.contains(tag.getKey())) {
                    offenders.add(meter.getId().getName() + "{" + tag.getKey() + "}");
                }
                // Y ninguna etiqueta debe contener texto libre: un valor largo es sintoma de que
                // alguien metio la pregunta o un identificador dentro de la etiqueta.
                if (tag.getValue().length() > 40) {
                    offenders.add(meter.getId().getName() + "{" + tag.getKey() + "=<valor largo>}");
                }
            }
        }
        assertTrue(offenders.isEmpty(), "metricas con etiquetas de cardinalidad alta: " + offenders);
    }

    /**
     * The stage timers must not have replaced the end-to-end one: "where did the time go" and
     * "how long did the user wait" are different questions and both are needed.
     */
    @Test
    void theEndToEndTimerStillExistsAlongsideTheStageTimers() {
        askInsuranceKnowledgeUseCase.ask(new AskInsuranceKnowledgeCommand(
                "¿Qué documentación necesito para declarar un siniestro?", TraceId.generate()));

        assertTrue(emitted("rag.request.latency"));
        assertFalse(meterRegistry.find("rag.request.latency").timers().isEmpty());
    }
}
