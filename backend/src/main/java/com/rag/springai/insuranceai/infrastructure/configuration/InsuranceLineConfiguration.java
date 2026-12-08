package com.rag.springai.insuranceai.infrastructure.configuration;

import com.rag.springai.insuranceai.application.rag.ExclusionPolarityVerifier;
import com.rag.springai.insuranceai.application.rag.InsuranceLineClassifier;
import com.rag.springai.insuranceai.application.rag.NumericClaimVerifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires {@link InsuranceLineClassifier} (FASE 36, bloque 2) with the insurance line this corpus
 * documents.
 *
 * <p><b>Why the classifier is not a {@code @Component} reading {@code @Value} itself.</b> It
 * lives in the application layer, and {@code ArchitectureTest}'s
 * {@code applicationMustNotDependOnFrameworkBehaviour} rule forbids framework types there. That
 * rule is not pedantry: it was added in FASE 35 precisely because
 * {@code AskInsuranceKnowledgeUseCase} had been reading Spring Security's
 * {@code SecurityContextHolder} for several phases without anything failing. It caught this class
 * on the first run after it was written, which is the rule doing its job.
 *
 * <p>So the split is the usual one: infrastructure reads configuration and decides what to build,
 * the application layer receives a plain {@code String} and contains the logic.
 *
 * <p>The property name mirrors the {@code product} metadata the curated corpus already carries
 * ({@code auto}), so documenting a second line is a property change plus vocabulary in the
 * classifier - not a change to this pipeline.
 */
@Configuration(proxyBeanMethods = false)
public class InsuranceLineConfiguration {

    @Bean
    InsuranceLineClassifier insuranceLineClassifier(
            @Value("${insurance-ai.rag.corpus.insurance-line:auto}") String supportedLine) {
        return new InsuranceLineClassifier(supportedLine);
    }

    /**
     * FASE 36 (bloque 8). Declared here rather than annotated as a {@code @Component} for the same
     * reason as the classifier above: it is application-layer logic, and the ArchUnit rule keeps
     * framework annotations out of that layer. It takes no configuration - the verification is
     * purely arithmetic - so this is wiring and nothing more.
     */
    @Bean
    NumericClaimVerifier numericClaimVerifier() {
        return new NumericClaimVerifier();
    }

    /** FASE 36 (bloque 9). Same reasoning: application logic, wired from infrastructure. */
    @Bean
    ExclusionPolarityVerifier exclusionPolarityVerifier() {
        return new ExclusionPolarityVerifier();
    }
}
