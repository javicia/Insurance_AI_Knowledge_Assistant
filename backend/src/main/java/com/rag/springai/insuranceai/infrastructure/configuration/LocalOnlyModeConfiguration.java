package com.rag.springai.insuranceai.infrastructure.configuration;

import com.rag.springai.insuranceai.application.configuration.InsuranceAiProperties;
import com.rag.springai.insuranceai.application.configuration.InsuranceAiProperties.EmbeddingProvider;
import com.rag.springai.insuranceai.application.configuration.InsuranceAiProperties.SupportedAiProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;

import java.util.ArrayList;
import java.util.List;

import java.util.Objects;

/**
 * Refuses to start a deployment that declares itself local-only but is configured to reach a
 * commercial provider (FASE 34).
 *
 * <p><b>Why this exists.</b> {@link EmbeddingProviderConfiguration} and
 * {@link ChatProviderConfiguration} check <em>internal consistency</em> - that this application's
 * provider and Spring AI's selector name the same thing. Both would happily pass a deployment
 * configured end-to-end for OpenAI, because that is a consistent configuration. What they cannot
 * express is the project's actual constraint: <b>this deployment must not call a paid API at
 * all</b>.
 *
 * <p>That constraint was violated silently and for an unknown length of time. The container ran
 * with {@code INSURANCE_AI_EMBEDDING_PROVIDER} undefined, so it inherited {@code openai} from
 * {@code application.yaml} and called the billable embeddings API on every single question. The
 * only reason anyone noticed is that the account had run out of credit and the log filled with
 * {@code 429 You have no credits remaining} - had there been credit, it would have kept working,
 * kept charging, and nothing would have looked wrong.
 *
 * <p>An absent variable falling back to a paid default is the whole failure mode, so the fix is a
 * switch that has to be turned <em>on</em> for the strict posture and that then rejects anything
 * non-local, including an omission.
 *
 * <p><b>Why {@code fake} is also rejected.</b> Local-only describes a real deployment serving real
 * users. The deterministic stub is local, costs nothing, and is exactly what F33-001 turned out to
 * be: a deployment that looked configured and answered
 * {@code [FAKE PROVIDER - not a real LLM call]} to everyone. A flag meant to assert "this is a
 * genuine local deployment" that accepted the stub would assert nothing.
 *
 * <p><b>Ships off.</b> The default is {@code false}, so no existing configuration changes meaning
 * and the test profile - which depends on the stub - is unaffected. {@code docker-compose.yml}
 * turns it on, because that is the deployment this constraint is about.
 *
 * <p><b>Never prints a value.</b> Every message names the offending property and the value it
 * should hold, never what it currently holds: these properties sit next to API keys in the same
 * {@code .env}, and an error message is exactly the kind of text that ends up pasted into an issue
 * tracker.
 */
@Configuration(proxyBeanMethods = false)
public class LocalOnlyModeConfiguration {

    static final String LOCAL_ONLY_PROPERTY = "insurance-ai.ai.local-only";

    private final InsuranceAiProperties properties;

    public LocalOnlyModeConfiguration(InsuranceAiProperties properties) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    @EventListener(ApplicationReadyEvent.class)
    void verifyLocalOnlyPosture() {
        verify(properties.ai().localOnly(), properties.ai().provider(), properties.ai().embeddingProvider(),
                properties.rag().generalAiFallback().enabled());
    }

    /**
     * Package-private and static so every combination is unit testable without a Spring context.
     *
     * @param localOnly whether the deployment declares itself local-only
     * @param chat the configured chat provider
     * @param embedding the configured embedding provider
     * @param generalAiFallbackEnabled whether the general-AI fallback path is enabled
     */
    static void verify(boolean localOnly, SupportedAiProvider chat, EmbeddingProvider embedding,
            boolean generalAiFallbackEnabled) {
        if (!localOnly) {
            return;
        }

        List<String> problems = new ArrayList<>();
        if (chat != SupportedAiProvider.OLLAMA) {
            problems.add(("insurance-ai.ai.provider must be 'ollama' when %s is enabled"
                    + (chat == SupportedAiProvider.FAKE
                            ? " - the deterministic stub is local but answers nothing real, which is "
                                    + "the defect recorded as F33-001"
                            : " - the configured provider reaches a commercial API"))
                    .formatted(LOCAL_ONLY_PROPERTY));
        }
        if (embedding != EmbeddingProvider.OLLAMA) {
            problems.add(("insurance-ai.ai.embedding-provider must be 'ollama' when %s is enabled. "
                    + "Note that leaving it UNSET is not neutral: it inherits the 'openai' default from "
                    + "application.yaml, which is how this deployment ended up making billable calls")
                    .formatted(LOCAL_ONLY_PROPERTY));
        }
        // The fallback path uses the same LlmProvider, so with a local chat provider it is local
        // too. Flagged only when the chat provider is NOT local, where it would widen an already
        // rejected configuration into one that also forwards questions with no documentary backing.
        if (generalAiFallbackEnabled && chat != SupportedAiProvider.OLLAMA) {
            problems.add("insurance-ai.rag.general-ai-fallback.enabled must be false unless the chat "
                    + "provider is local: the fallback forwards questions that have no documentary "
                    + "support to whatever provider is configured");
        }

        if (!problems.isEmpty()) {
            throw new IllegalStateException("This deployment declares %s=true but is not configured for "
                    .formatted(LOCAL_ONLY_PROPERTY)
                    + "local-only inference:\n  - " + String.join("\n  - ", problems)
                    + "\nSet the properties above, or disable " + LOCAL_ONLY_PROPERTY
                    + " deliberately. No property value is reported here on purpose - these live "
                    + "alongside API keys.");
        }
    }
}
