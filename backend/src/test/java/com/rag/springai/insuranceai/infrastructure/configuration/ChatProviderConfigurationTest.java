package com.rag.springai.insuranceai.infrastructure.configuration;

import com.rag.springai.insuranceai.application.configuration.InsuranceAiProperties.SupportedAiProvider;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The consistency rule between this application's chat provider and Spring AI's own chat
 * model-selection property (FASE 34, F33-001).
 *
 * <p>Tested as a pure function, for the same reason as
 * {@link EmbeddingProviderConfigurationTest}: the rule is the valuable part, and a
 * context-per-combination test would be slow enough to end up covering one case instead of all.
 */
class ChatProviderConfigurationTest {

    @Test
    void acceptsEveryRealProviderPairedWithItsOwnSpringAiSelection() {
        assertDoesNotThrow(() -> ChatProviderConfiguration.verify(SupportedAiProvider.OPENAI, "openai"));
        assertDoesNotThrow(() -> ChatProviderConfiguration.verify(SupportedAiProvider.ANTHROPIC, "anthropic"));
        assertDoesNotThrow(() -> ChatProviderConfiguration.verify(SupportedAiProvider.OLLAMA, "ollama"));
    }

    /**
     * The exact state F33-001 was found in. `docker-compose.yml` asked for a real model and set
     * `spring.ai.model.chat=ollama`, but `INSURANCE_AI_PROVIDER=fake` left in the untracked `.env`
     * overrode the compose default. The Ollama ChatModel was autoconfigured and then every answer
     * was served by the stub, prefixed "[FAKE PROVIDER - not a real LLM call]". Nothing failed and
     * the configuration read as if a real model were in use.
     */
    @Test
    void rejectsTheStubWhileSpringAiIsAskedForARealChatModel() {
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> ChatProviderConfiguration.verify(SupportedAiProvider.FAKE, "ollama"));

        // The message has to name the override, because the misconfiguration is not visible in any
        // file under version control - that is what made it survive a deliberate fix.
        assertTrue(thrown.getMessage().contains("F33-001"), thrown.getMessage());
        assertTrue(thrown.getMessage().contains(".env"), thrown.getMessage());

        assertThrows(IllegalStateException.class,
                () -> ChatProviderConfiguration.verify(SupportedAiProvider.FAKE, "openai"));
    }

    @Test
    void acceptsTheStubWhenNoRealChatModelIsRequested() {
        // Running with no credentials at all is a supported configuration, and the test profile
        // depends on it. What is rejected is only the combination that LOOKS real and is not.
        assertDoesNotThrow(() -> ChatProviderConfiguration.verify(SupportedAiProvider.FAKE, ""));
        assertDoesNotThrow(() -> ChatProviderConfiguration.verify(SupportedAiProvider.FAKE, null));
        assertDoesNotThrow(() -> ChatProviderConfiguration.verify(SupportedAiProvider.FAKE, "none"));
    }

    @Test
    void rejectsARealProviderPairedWithAnotherProvidersSelection() {
        assertThrows(IllegalStateException.class,
                () -> ChatProviderConfiguration.verify(SupportedAiProvider.OLLAMA, "openai"));
        assertThrows(IllegalStateException.class,
                () -> ChatProviderConfiguration.verify(SupportedAiProvider.OPENAI, "anthropic"));
    }

    /**
     * Deliberately permitted. Which ChatModel Spring AI autoconfigures with the property absent is
     * the framework's decision, and this rule must not be stricter than reality - in FASE 31 the
     * equivalent embedding rule was, and it broke 31 test contexts by forbidding a configuration
     * that worked. If the wrong bean is injected, bean creation fails on its own.
     */
    @Test
    void doesNotJudgeAnUnsetSelection() {
        assertDoesNotThrow(() -> ChatProviderConfiguration.verify(SupportedAiProvider.OLLAMA, ""));
        assertDoesNotThrow(() -> ChatProviderConfiguration.verify(SupportedAiProvider.OPENAI, null));
    }

    @Test
    void comparesSelectionsCaseInsensitivelyAndIgnoringSurroundingSpace() {
        assertDoesNotThrow(() -> ChatProviderConfiguration.verify(SupportedAiProvider.OLLAMA, "  OLLAMA "));
    }
}
