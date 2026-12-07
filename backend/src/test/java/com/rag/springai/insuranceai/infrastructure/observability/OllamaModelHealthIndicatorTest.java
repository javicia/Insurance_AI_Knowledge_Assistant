package com.rag.springai.insuranceai.infrastructure.observability;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit test for the embedding-model health contributor (FASE 35, bloque 6).
 *
 * <p>Against a real local HTTP server rather than a mocked {@code HttpClient}: the behaviour under
 * test is "what does this report when the model server is absent, broken, or missing the model",
 * and a mock would only prove that the mock was configured as expected. A throwaway
 * {@link HttpServer} on an ephemeral port costs milliseconds and exercises the actual socket path,
 * including the unreachable case, which is the one that matters most and the hardest to fake
 * convincingly.
 */
class OllamaModelHealthIndicatorTest {

    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    /** Starts a stub model server and returns its base URL. */
    private String serverAnswering(int status, String body) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/tags", exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static final String TAGS_WITH_BGE =
            "{\"models\":[{\"name\":\"bge-m3:latest\"},{\"name\":\"llama3.2:3b\"}]}";

    @Test
    void reportsUpWhenTheServerListsTheConfiguredModel() throws IOException {
        String base = serverAnswering(200, TAGS_WITH_BGE);

        Health health = new OllamaModelHealthIndicator(base, "bge-m3:latest", "ollama").health();

        assertEquals(Status.UP, health.getStatus());
        assertEquals("bge-m3:latest", health.getDetails().get("embeddingModel"));
    }

    /**
     * The whole reason this class exists: before it, a stopped Ollama produced a green
     * {@code /actuator/health} and the UI badge said the AI system was operational.
     */
    @Test
    void reportsDownWhenTheServerIsNotListening() {
        // Puerto cerrado a proposito: no se arranca ningun servidor.
        Health health = new OllamaModelHealthIndicator("http://127.0.0.1:1", "bge-m3:latest", "ollama").health();

        assertEquals(Status.DOWN, health.getStatus());
        assertTrue(health.getDetails().get("reason").toString().startsWith("unreachable"),
                "debe decir que no se pudo alcanzar: " + health.getDetails().get("reason"));
    }

    /**
     * A model that was pulled away fails exactly like an unreachable server from the user's side,
     * but the fix is {@code ollama pull}, not "start Ollama" - so the two must be distinguishable
     * by whoever reads the health detail.
     */
    @Test
    void reportsDownWithAnActionableReasonWhenTheModelIsMissing() throws IOException {
        String base = serverAnswering(200, "{\"models\":[{\"name\":\"llama3.2:3b\"}]}");

        Health health = new OllamaModelHealthIndicator(base, "bge-m3:latest", "ollama").health();

        assertEquals(Status.DOWN, health.getStatus());
        String reason = health.getDetails().get("reason").toString();
        assertTrue(reason.contains("ollama pull bge-m3:latest"),
                "el motivo debe decir como arreglarlo: " + reason);
    }

    @Test
    void reportsDownWhenTheServerAnswersAnError() throws IOException {
        String base = serverAnswering(500, "nope");

        Health health = new OllamaModelHealthIndicator(base, "bge-m3:latest", "ollama").health();

        assertEquals(Status.DOWN, health.getStatus());
        assertTrue(health.getDetails().get("reason").toString().contains("500"));
    }

    /** A configured name without the tag suffix must not read as a missing model. */
    @Test
    void toleratesTheModelBeingConfiguredWithoutTheLatestSuffix() throws IOException {
        String base = serverAnswering(200, TAGS_WITH_BGE);

        Health health = new OllamaModelHealthIndicator(base, "bge-m3", "ollama").health();

        assertEquals(Status.UP, health.getStatus());
    }

    /**
     * The contributor is registered for every provider, not only Ollama. The first version was
     * {@code @ConditionalOnProperty}, which broke 15 test contexts at once: the {@code readiness}
     * group names this contributor and Boot validates group membership at startup
     * ({@code Health contributor 'ollamaModel' ... does not exist}). It would equally have broken
     * the fake-provider run the README documents.
     */
    @Test
    void withTheFakeProviderItReportsUpAndSaysItDidNotProbeAnything() {
        // Puerto cerrado: si intentase sondear, saldria DOWN. Con el adaptador en proceso no hay
        // nada que sondear, y el detalle lo dice en lugar de afirmar una comprobacion que no hizo.
        Health health = new OllamaModelHealthIndicator("http://127.0.0.1:1", "irrelevant", "fake")
                .health();

        assertEquals(Status.UP, health.getStatus());
        assertEquals(false, health.getDetails().get("probed"));
        assertEquals("fake", health.getDetails().get("provider"));
    }

    @Test
    void withACommercialProviderItNeverMakesAPaidCallToFindOutIfItIsUp() {
        Health health = new OllamaModelHealthIndicator("http://127.0.0.1:1", "irrelevant", "openai")
                .health();

        assertEquals(Status.UP, health.getStatus());
        assertEquals(false, health.getDetails().get("probed"));
        assertTrue(health.getDetails().get("reason").toString().contains("paid API call"));
    }

    /** Health is polled continuously; the detail must never carry anything sensitive. */
    @Test
    void theDetailNeverCarriesCredentialsOrUserText() throws IOException {
        String base = serverAnswering(200, TAGS_WITH_BGE);

        Health health = new OllamaModelHealthIndicator(base, "bge-m3:latest", "ollama").health();

        assertEquals(2, health.getDetails().size(),
                "solo baseUrl y embeddingModel: " + health.getDetails().keySet());
        assertFalse(health.getDetails().toString().toLowerCase().contains("password"));
        assertFalse(health.getDetails().toString().toLowerCase().contains("token"));
    }
}
