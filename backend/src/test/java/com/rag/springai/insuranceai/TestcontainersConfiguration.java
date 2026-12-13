package com.rag.springai.insuranceai;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The single source of truth for this project's integration-test infrastructure (brief
 * "Testcontainers Stability" audit, section 4). Every {@code @SpringBootTest} class {@code
 * @Import}s this same configuration with the same active profile (see {@code
 * application-test.yaml}), so Spring's {@code ApplicationContext} cache treats them as one
 * {@code MergedContextConfiguration} and reuses one running Postgres + one running Kafka across
 * the entire suite within a single {@code ./mvnw} invocation - see
 * {@code docs/testing/TESTCONTAINERS.md} for the full lifecycle explanation.
 *
 * <p>Images, startup budgets and the reuse decision all come from {@link TestInfrastructure} so
 * there is exactly one place to change them - and so the Keycloak container in
 * {@code KeycloakJwtValidationTest} is configured by the same rules as these two.
 *
 * <p>Two settings here were defects rather than choices, and both are now gone. The containers had
 * no startup budget, so they inherited Testcontainers' 60 s default while {@code pgvector} needs
 * 60-100 s to run {@code initdb} on this host: the suite reported zero assertion failures and
 * still failed, on more than a hundred errors that were all containers not yet ready. And
 * {@code withReuse(true)} was unconditional, which exempts a container from Ryuk's cleanup and
 * leaked twelve of them over two weeks. {@link TestInfrastructure} explains both in full.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer pgvectorContainer() {
        return new PostgreSQLContainer(TestInfrastructure.POSTGRES_IMAGE)
                .withStartupTimeout(TestInfrastructure.postgresStartupTimeout())
                .withReuse(TestInfrastructure.reuseEnabled());
    }

    @Bean
    @ServiceConnection("kafka")
    KafkaContainer kafkaContainer() {
        return new KafkaContainer(TestInfrastructure.KAFKA_IMAGE)
                .withStartupTimeout(TestInfrastructure.kafkaStartupTimeout())
                .withReuse(TestInfrastructure.reuseEnabled());
    }

}
