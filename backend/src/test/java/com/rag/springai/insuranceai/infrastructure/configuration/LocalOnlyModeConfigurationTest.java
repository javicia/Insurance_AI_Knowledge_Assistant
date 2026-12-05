package com.rag.springai.insuranceai.infrastructure.configuration;

import com.rag.springai.insuranceai.application.configuration.InsuranceAiProperties.EmbeddingProvider;
import com.rag.springai.insuranceai.application.configuration.InsuranceAiProperties.SupportedAiProvider;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The local-only posture (FASE 34): a deployment that declares it will not call a paid API must
 * refuse to start if it is configured to do so.
 *
 * <p>Tested as a pure function so every combination is covered. The combination that matters most
 * is {@link #rejectsOpenAiEmbeddingsWhichIsExactlyWhatHappened()}: that one was live, billing, and
 * invisible except for the credit having run out.
 */
class LocalOnlyModeConfigurationTest {

    private static final boolean LOCAL_ONLY = true;
    private static final boolean NO_FALLBACK = false;

    @Test
    void acceptsLocalChatWithLocalEmbeddings() {
        assertDoesNotThrow(() -> LocalOnlyModeConfiguration.verify(
                LOCAL_ONLY, SupportedAiProvider.OLLAMA, EmbeddingProvider.OLLAMA, NO_FALLBACK));
    }

    /**
     * The real incident. {@code INSURANCE_AI_EMBEDDING_PROVIDER} was simply not set in the
     * container, so it inherited {@code openai} from {@code application.yaml} and every question
     * made a billable call. An absent variable is not neutral, and that is what this rule exists
     * to catch - the enum arrives here already resolved to the inherited default.
     */
    @Test
    void rejectsOpenAiEmbeddingsWhichIsExactlyWhatHappened() {
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> LocalOnlyModeConfiguration.verify(
                        LOCAL_ONLY, SupportedAiProvider.OLLAMA, EmbeddingProvider.OPENAI, NO_FALLBACK));

        assertTrue(thrown.getMessage().contains("insurance-ai.ai.embedding-provider"), thrown.getMessage());
        // The message has to explain that omission is the dangerous case, not just that the value
        // is wrong: whoever reads it is probably looking at a variable that is not there.
        assertTrue(thrown.getMessage().contains("UNSET"), thrown.getMessage());
    }

    @Test
    void rejectsACommercialChatProvider() {
        assertThrows(IllegalStateException.class, () -> LocalOnlyModeConfiguration.verify(
                LOCAL_ONLY, SupportedAiProvider.OPENAI, EmbeddingProvider.OLLAMA, NO_FALLBACK));
        assertThrows(IllegalStateException.class, () -> LocalOnlyModeConfiguration.verify(
                LOCAL_ONLY, SupportedAiProvider.ANTHROPIC, EmbeddingProvider.OLLAMA, NO_FALLBACK));
    }

    /**
     * A local-only deployment is a real one serving real users. The stub is local and free, and it
     * is exactly what F33-001 turned out to be - a deployment that looked configured and answered
     * "[FAKE PROVIDER - not a real LLM call]" to everyone. A flag asserting "this is a genuine
     * local deployment" that accepted the stub would assert nothing.
     */
    @Test
    void rejectsTheDeterministicStubInALocalOnlyDeployment() {
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> LocalOnlyModeConfiguration.verify(
                        LOCAL_ONLY, SupportedAiProvider.FAKE, EmbeddingProvider.OLLAMA, NO_FALLBACK));

        assertTrue(thrown.getMessage().contains("F33-001"), thrown.getMessage());
    }

    @Test
    void reportsEveryProblemAtOnceRatherThanOnePerRestart() {
        // Two things wrong: fixing them one restart at a time is a bad way to spend ninety seconds
        // of container start-up.
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> LocalOnlyModeConfiguration.verify(
                        LOCAL_ONLY, SupportedAiProvider.OPENAI, EmbeddingProvider.OPENAI, NO_FALLBACK));

        assertTrue(thrown.getMessage().contains("insurance-ai.ai.provider"), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("insurance-ai.ai.embedding-provider"), thrown.getMessage());
    }

    @Test
    void rejectsTheGeneralAiFallbackWhenTheChatProviderIsNotLocal() {
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> LocalOnlyModeConfiguration.verify(
                        LOCAL_ONLY, SupportedAiProvider.OPENAI, EmbeddingProvider.OLLAMA, true));

        assertTrue(thrown.getMessage().contains("general-ai-fallback"), thrown.getMessage());
    }

    @Test
    void allowsTheGeneralAiFallbackWhenEverythingIsLocal() {
        // The fallback uses the same LlmProvider, so with a local chat model it is local too.
        // Refusing it here would forbid a configuration that breaks no constraint.
        assertDoesNotThrow(() -> LocalOnlyModeConfiguration.verify(
                LOCAL_ONLY, SupportedAiProvider.OLLAMA, EmbeddingProvider.OLLAMA, true));
    }

    /**
     * With the flag off nothing is judged, which is what keeps the test profile (stub chat, stub
     * embeddings) and any deliberate commercial configuration working unchanged.
     */
    @Test
    void judgesNothingWhenTheFlagIsOff() {
        assertDoesNotThrow(() -> LocalOnlyModeConfiguration.verify(
                false, SupportedAiProvider.FAKE, EmbeddingProvider.FAKE, false));
        assertDoesNotThrow(() -> LocalOnlyModeConfiguration.verify(
                false, SupportedAiProvider.OPENAI, EmbeddingProvider.OPENAI, true));
    }

    /**
     * These properties live in the same {@code .env} as the API keys, and an error message is
     * exactly the kind of text that gets pasted into an issue tracker. The message names the
     * property and the value it SHOULD hold, never what it currently holds.
     */
    @Test
    void neverReportsAConfiguredValue() {
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> LocalOnlyModeConfiguration.verify(
                        LOCAL_ONLY, SupportedAiProvider.ANTHROPIC, EmbeddingProvider.OPENAI, NO_FALLBACK));

        String message = thrown.getMessage();
        assertFalse(message.toLowerCase().contains("anthropic"), message);
        // "openai" IS expected in the text, but only as part of explaining the inherited default
        // that causes the problem - never as a report of the current setting.
        assertTrue(message.contains("inherits the 'openai' default"), message);
    }
}
