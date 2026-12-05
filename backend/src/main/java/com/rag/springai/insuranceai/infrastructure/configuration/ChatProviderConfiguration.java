package com.rag.springai.insuranceai.infrastructure.configuration;

import com.rag.springai.insuranceai.application.configuration.InsuranceAiProperties;
import com.rag.springai.insuranceai.application.configuration.InsuranceAiProperties.SupportedAiProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;

import java.util.Locale;
import java.util.Objects;

/**
 * Fails fast when the application's chat provider and Spring AI's own model-selection property
 * disagree (FASE 34, F33-001).
 *
 * <p>{@link EmbeddingProviderConfiguration} has guarded the embedding side since FASE 31. The chat
 * side had no equivalent, and that gap is what let F33-001 survive a deliberate fix: the compose
 * file asked for {@code ollama} and set {@code spring.ai.model.chat=ollama}, but an
 * {@code INSURANCE_AI_PROVIDER=fake} left over in the untracked {@code .env} overrode the compose
 * default. The container therefore autoconfigured the Ollama {@code ChatModel} and then served
 * every answer through {@code FakeLlmAdapter}, prefixed
 * {@code [FAKE PROVIDER - not a real LLM call]}. Nothing failed, nothing warned, and the
 * configuration read as if a real model were in use - which is precisely why the FASE 33 audit
 * concluded the deployment was not running what the repository contained.
 *
 * <p>The asymmetry with the embedding check is deliberate. A mismatched embedding provider
 * mislabels stored vectors, which is data corruption. A mismatched chat provider serves a stub
 * instead of an answer, which is a product defect: less permanent, equally invisible, and the one
 * users actually experienced.
 *
 * <p>{@code FAKE} is still a legitimate configuration - the test profile depends on it, and it is
 * what lets the product run with no credentials at all. What is rejected is only the combination
 * that <em>looks</em> real and is not: a Spring AI chat selection naming a provider the application
 * is not going to use.
 *
 * <p>Runs on {@link ApplicationReadyEvent} for the same reason as the embedding check: it sees the
 * fully-resolved environment and cannot affect bean creation order.
 */
@Configuration(proxyBeanMethods = false)
public class ChatProviderConfiguration {

    static final String SPRING_AI_CHAT_PROPERTY = "spring.ai.model.chat";

    private final InsuranceAiProperties properties;
    private final Environment environment;

    public ChatProviderConfiguration(InsuranceAiProperties properties, Environment environment) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.environment = Objects.requireNonNull(environment, "environment must not be null");
    }

    @EventListener(ApplicationReadyEvent.class)
    void verifyChatProviderIsConsistent() {
        verify(properties.ai().provider(), environment.getProperty(SPRING_AI_CHAT_PROPERTY, ""));
    }

    /** Package-private and static so the rule is unit testable without booting a context. */
    static void verify(SupportedAiProvider configured, String springAiSelection) {
        String actual = springAiSelection == null ? "" : springAiSelection.trim().toLowerCase(Locale.ROOT);

        if (configured == SupportedAiProvider.FAKE) {
            // The stub injects no ChatModel, so an unset or `none` selection is consistent. What is
            // not consistent is asking Spring AI to wire a real provider's ChatModel while serving
            // answers from the stub: that is the exact state F33-001 was found in, and it reads
            // like a real deployment from the outside.
            if (actual.isEmpty() || "none".equals(actual)) {
                return;
            }
            throw new IllegalStateException(("Inconsistent chat configuration: "
                    + "insurance-ai.ai.provider=fake serves the deterministic stub, but %s=%s asks Spring AI to "
                    + "autoconfigure a real %s ChatModel. Every answer would carry the "
                    + "'[FAKE PROVIDER - not a real LLM call]' marker while the configuration claimed a real "
                    + "model - the defect recorded as F33-001. Set insurance-ai.ai.provider=%s to use that "
                    + "model, or clear %s to use the stub deliberately. Note that a value in an untracked .env "
                    + "overrides the docker-compose.yml default.")
                    .formatted(SPRING_AI_CHAT_PROPERTY, actual, actual, actual, SPRING_AI_CHAT_PROPERTY));
        }

        // An unset selector is NOT treated as a mismatch. Which ChatModel Spring AI autoconfigures
        // when the property is absent is the framework's decision, and this check must not be
        // stricter than reality: in FASE 31 the equivalent embedding rule was, and it broke 31 test
        // contexts by forbidding a configuration that actually worked. If the selector is absent
        // and the wrong bean ends up injected, bean creation fails on its own with a clear message.
        if (actual.isEmpty()) {
            return;
        }

        String expected = switch (configured) {
            case OPENAI -> "openai";
            case ANTHROPIC -> "anthropic";
            case OLLAMA -> "ollama";
            case FAKE -> throw new IllegalStateException("unreachable: handled above");
        };
        if (!expected.equals(actual)) {
            throw new IllegalStateException(("Inconsistent chat configuration: "
                    + "insurance-ai.ai.provider=%s requires %s=%s, but it is '%s'. The first selects this "
                    + "application's LlmProvider adapter, the second selects which Spring AI ChatModel is "
                    + "autoconfigured; with no matching ChatModel bean the adapter cannot be created.")
                    .formatted(expected, SPRING_AI_CHAT_PROPERTY, expected, actual));
        }
    }
}
