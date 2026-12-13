package com.rag.springai.insuranceai;

import java.time.Duration;

import org.testcontainers.utility.DockerImageName;

/**
 * The one place that decides WHICH container images the test suites run and HOW LONG they are
 * given to become ready.
 *
 * <p>Before this class the settings were scattered: the image tags lived in
 * {@link TestcontainersConfiguration}, Keycloak's budget was a literal inside
 * {@code KeycloakJwtValidationTest}, and PostgreSQL and Kafka had no budget at all - they used
 * Testcontainers' 60 s default. That default is what produced a suite that collected all 744
 * tests, reported <em>zero assertion failures</em>, and still failed: 122-127 errors, every one of
 * them a container that had not finished starting. Fourteen of them were literally
 * {@code Timed out waiting for log output matching '.*database system is ready to accept
 * connections.*'}.
 *
 * <h2>Why the budgets differ, and why they are not round numbers pulled from the air</h2>
 * Each value below is a measurement with margin, not a guess, and they differ by an order of
 * magnitude because the services differ by an order of magnitude:
 * <ul>
 *   <li><b>PostgreSQL / Kafka - 180 s.</b> Starting {@code pgvector/pgvector:pg16} by hand on this
 *       machine takes 60-100 s: {@code initdb} runs on first boot and Docker Desktop's WSL2
 *       backend writes many small files slowly. 60 s sat right on top of that range, which is why
 *       the failures looked intermittent rather than systematic.</li>
 *   <li><b>Keycloak - 900 s.</b> Not padding. The Keycloak container runs Quarkus' augmentation
 *       phase at startup, and its own log has been observed saying
 *       {@code Quarkus augmentation completed in 594151ms} (9,9 min), with the container still
 *       doing schema initialisation at 685,8 s total. Capping this at 180 s would not stabilise
 *       the test, it would break a test that was going to pass.</li>
 * </ul>
 *
 * <p>Every budget is overridable without touching code, so a faster machine or CI can shorten them
 * and this host can lengthen them if the drift continues:
 * <pre>
 *   ./mvnw test -Dinsurance-ai.test.startup-timeout.postgres=240s
 *   ./mvnw test -Dinsurance-ai.test.startup-timeout.keycloak=20m
 * </pre>
 *
 * <h2>Why reuse is OFF by default</h2>
 * {@code withReuse(true)} does not merely cache a container - it <em>excludes it from Ryuk</em>,
 * the reaper that removes test containers when the JVM exits. Reuse then only adopts a container
 * that is still RUNNING, so the moment Docker Desktop restarts and the leftovers exit, the next
 * run creates a fresh container and the old one survives forever with nothing left to clean it up.
 * That loop was measured on this machine: twelve abandoned containers accumulated between
 * 22 November and 6 December, sharing exactly two reuse hashes - six {@code pgvector} and six
 * {@code apache/kafka}, one per run.
 *
 * <p>So reuse is opt-in now. With it off, Ryuk removes the containers when the suite ends AND
 * after an interrupted run, which is the behaviour the project actually wants. The speed it gave
 * up is small: within a single {@code ./mvnw} invocation the containers are already shared through
 * Spring's {@code ApplicationContext} cache, which is the mechanism that matters. Opt in with
 * {@code -Dinsurance-ai.test.reuse=true} when iterating on one test class locally.
 */
public final class TestInfrastructure {

    /**
     * Pinned, not {@code latest}. The broker under test is now the same version the product runs
     * in the all-in-one image (Kafka 4.3.1), so a broker upgrade cannot change the suite's meaning
     * silently - which is exactly what a floating tag allows.
     */
    public static final DockerImageName KAFKA_IMAGE = DockerImageName.parse("apache/kafka:4.3.1");

    /** The image that wrote the production vectors, so the extension that reads them matches. */
    public static final DockerImageName POSTGRES_IMAGE =
            DockerImageName.parse("pgvector/pgvector:pg16");

    /** Same major/minor as the deployed identity provider. */
    public static final String KEYCLOAK_IMAGE = "quay.io/keycloak/keycloak:26.0";

    private static final String TIMEOUT_PREFIX = "insurance-ai.test.startup-timeout.";
    private static final String REUSE_PROPERTY = "insurance-ai.test.reuse";

    private TestInfrastructure() {
    }

    /**
     * 300 s, raised from 180 s by measurement rather than by reflex.
     *
     * <p>180 s took the suite from 122-127 errors to 8, and the 8 that remained were a single
     * cause: {@code DocumentarySecurityRealModelIntegrationTest} declares its own
     * {@code @SpringBootTest} properties, so it gets its own Spring context and therefore its own
     * container pair - the FOURTH simultaneous {@code pgvector} of the run, started at the tail of
     * the suite with Keycloak just finished and the deployment container also running. A cold
     * {@code initdb} that takes 60-100 s on an idle machine does not take 60-100 s there.
     *
     * <p>The number of containers is the real cost, not this timeout: each distinct context
     * property set spawns another pair, which is precisely what {@code withReuse(true)} used to
     * hide - at the price of leaking every one of them. Cutting the number of distinct contexts is
     * a test-design change, not an infrastructure setting, so it is not done here.
     */
    public static Duration postgresStartupTimeout() {
        return startupTimeout("postgres", Duration.ofSeconds(300));
    }

    public static Duration kafkaStartupTimeout() {
        return startupTimeout("kafka", Duration.ofSeconds(180));
    }

    public static Duration keycloakStartupTimeout() {
        return startupTimeout("keycloak", Duration.ofMinutes(15));
    }

    /**
     * Reuse is off unless explicitly requested. Reading a property rather than hard-coding
     * {@code false} keeps the local-iteration speed-up available without letting it become the
     * default that silently leaks containers.
     */
    public static boolean reuseEnabled() {
        return Boolean.parseBoolean(resolve(REUSE_PROPERTY, "false"));
    }

    private static Duration startupTimeout(String service, Duration fallback) {
        String configured = resolve(TIMEOUT_PREFIX + service, null);
        if (configured == null || configured.isBlank()) {
            return fallback;
        }
        // Accepts the ISO-8601-ish shorthand Spring users expect (90s, 5m) so the override reads
        // the same way the application's own duration properties do.
        String trimmed = configured.trim().toLowerCase();
        if (trimmed.endsWith("ms")) {
            return Duration.ofMillis(Long.parseLong(trimmed.substring(0, trimmed.length() - 2)));
        }
        if (trimmed.endsWith("s")) {
            return Duration.ofSeconds(Long.parseLong(trimmed.substring(0, trimmed.length() - 1)));
        }
        if (trimmed.endsWith("m")) {
            return Duration.ofMinutes(Long.parseLong(trimmed.substring(0, trimmed.length() - 1)));
        }
        return Duration.ofSeconds(Long.parseLong(trimmed));
    }

    /**
     * System property first, then environment variable. The environment form matters for CI, where
     * the dotted name is not expressible: {@code INSURANCE_AI_TEST_STARTUP_TIMEOUT_POSTGRES}.
     */
    private static String resolve(String property, String fallback) {
        String value = System.getProperty(property);
        if (value != null && !value.isBlank()) {
            return value;
        }
        value = System.getenv(property.replace('.', '_').replace('-', '_').toUpperCase());
        return value != null && !value.isBlank() ? value : fallback;
    }
}
