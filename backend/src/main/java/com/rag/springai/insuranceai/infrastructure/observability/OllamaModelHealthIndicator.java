package com.rag.springai.insuranceai.infrastructure.observability;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Reports whether the local embedding model is actually reachable (FASE 35, bloque 6).
 *
 * <p><b>The gap this closes.</b> Until this phase there was no health contributor for Ollama at
 * all, so {@code /actuator/health} answered {@code UP} whenever the JVM, PostgreSQL and Kafka
 * were fine - even with Ollama stopped. The browser badge reads that endpoint through
 * {@code /api/health}, so it would have displayed <em>"AI System Operational"</em> while every
 * single question failed. That is F33-003 again, only inverted: there the badge wrongly said
 * unavailable, here it would wrongly say operational. A status indicator that cannot be wrong in
 * the reassuring direction is the whole point of having one.
 *
 * <p>Startup was already protected - the backend refuses to boot when the embedding model is
 * unreachable, which is why it crash-looped 31 times in FASE 34 rather than serving nonsense. The
 * uncovered case was Ollama dying <em>after</em> a successful start, which is not hypothetical:
 * it happened three times during FASE 34.
 *
 * <p><b>Why the embedding model and not the chat model.</b> Retrieval embeds the question on
 * <em>every</em> request, so without embeddings nothing works at all. The chat model is only
 * reached once sufficient evidence has been found - a question that refuses on scope or finds no
 * evidence never calls it. Embedding reachability is therefore the stricter and more honest
 * readiness signal. In the verified deployment both point at the same Ollama instance anyway,
 * because local-only mode requires it.
 *
 * <p><b>Why {@code /api/tags} and not an embedding call.</b> Health is polled continuously; an
 * embedding call would spend real CPU on every poll and, worse, could itself be the thing that
 * times out under load, turning a busy system into an apparently broken one. Listing the models
 * answers the two questions that matter - is the server there, and is the configured model
 * present - for the cost of a trivial HTTP GET. Model *presence* is checked because a pulled-away
 * or renamed model fails exactly like an unreachable server, and the difference matters to
 * whoever is paged.
 *
 * <p>The result is cached briefly so the Docker healthcheck interval and a human refreshing the
 * UI cannot combine into a request storm against the model server.
 */
@Component("embeddingModel")
public class OllamaModelHealthIndicator implements HealthIndicator {

    private static final Logger log = LoggerFactory.getLogger(OllamaModelHealthIndicator.class);

    /** Long enough to absorb the healthcheck interval, short enough that an outage surfaces fast. */
    private static final Duration CACHE_FOR = Duration.ofSeconds(10);
    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(3);

    private record Cached(Health health, long atNanos) {}

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(PROBE_TIMEOUT)
            .build();
    private final AtomicReference<Cached> cache = new AtomicReference<>();

    private final String baseUrl;
    private final String embeddingModel;
    private final String provider;

    public OllamaModelHealthIndicator(
            @Value("${spring.ai.ollama.base-url:http://localhost:11434}") String baseUrl,
            @Value("${spring.ai.ollama.embedding.options.model:bge-m3:latest}") String embeddingModel,
            @Value("${insurance-ai.ai.embedding-provider:ollama}") String provider) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.embeddingModel = embeddingModel;
        this.provider = provider;
    }

    @Override
    public Health health() {
        // Registrado SIEMPRE, no solo con el proveedor ollama. La primera version llevaba
        // @ConditionalOnProperty, y eso rompio 15 contextos de prueba de golpe: el grupo
        // `readiness` nombra este contribuidor, y Spring Boot valida al arrancar que exista
        // ("Health contributor 'ollamaModel' ... does not exist"). Habria roto tambien el
        // arranque con proveedor `fake` que el README documenta. Un indicador que solo existe
        // en una configuracion no puede pertenecer a un grupo declarado para todas.
        if (!"ollama".equalsIgnoreCase(provider)) {
            String reason = "fake".equalsIgnoreCase(provider)
                    ? "the in-process adapter has no external dependency to probe"
                    : "not probed: reaching this provider would mean a paid API call";
            // `probed: false` es deliberado. Decir UP sin haber comprobado nada seria una
            // afirmacion mas fuerte de la que se puede sostener; el detalle lo declara.
            return Health.up()
                    .withDetail("provider", provider)
                    .withDetail("probed", false)
                    .withDetail("reason", reason)
                    .build();
        }
        Cached cached = cache.get();
        if (cached != null && System.nanoTime() - cached.atNanos() < CACHE_FOR.toNanos()) {
            return cached.health();
        }
        Health health = probe();
        cache.set(new Cached(health, System.nanoTime()));
        return health;
    }

    private Health probe() {
        // El detalle NUNCA incluye credenciales ni la pregunta de ningun usuario: solo la URL del
        // servidor de modelos y el nombre del modelo, que ya estan en la configuracion publicada
        // en /actuator/info. Y show-details sigue siendo `never` para peticiones sin autenticar.
        Health.Builder builder = Health.up()
                .withDetail("baseUrl", baseUrl)
                .withDetail("embeddingModel", embeddingModel);
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/tags"))
                    .timeout(PROBE_TIMEOUT)
                    .GET()
                    .build();
            HttpResponse<String> response =
                    httpClient.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() != 200) {
                return builder.status("DOWN")
                        .withDetail("reason", "the model server answered HTTP " + response.statusCode())
                        .build();
            }
            if (!mentionsConfiguredModel(response.body())) {
                // Un modelo retirado falla igual que un servidor caido, pero la accion correctiva
                // es distinta: `ollama pull`, no "arrancar Ollama". Se distingue a proposito.
                return builder.status("DOWN")
                        .withDetail("reason", "the model server is reachable but does not list the "
                                + "configured embedding model - run: ollama pull " + embeddingModel)
                        .build();
            }
            return builder.build();
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return builder.status("DOWN").withDetail("reason", "interrupted while probing").build();
        }
        catch (Exception e) {  // noqa
            log.warn("Embedding model server unreachable at {}: {}", baseUrl, e.toString());
            return builder.status("DOWN")
                    .withDetail("reason", "unreachable: " + e.getClass().getSimpleName())
                    .build();
        }
    }

    /**
     * Ollama reports {@code bge-m3:latest} in its tag list, and the configured value may or may
     * not carry the {@code :latest} suffix - comparing the bare name avoids a false DOWN caused
     * only by that difference.
     */
    private boolean mentionsConfiguredModel(String body) {
        String bare = embeddingModel.contains(":")
                ? embeddingModel.substring(0, embeddingModel.indexOf(':'))
                : embeddingModel;
        return body.contains("\"" + embeddingModel + "\"") || body.contains("\"" + bare + ":");
    }
}
