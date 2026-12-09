package com.rag.springai.insuranceai.domain.rag;

/**
 * Checks a prompt against the model's context window before it is sent (FASE 36, bloque O3).
 *
 * <p><b>Why this is needed even though the window was sized from measurements.</b> FASE 36 set
 * {@code num_ctx} to 4096 after measuring 206 real requests - p50 915, p95 1103, max 1205 tokens,
 * and zero truncations in 451 requests. The window is right. What was missing is what happens on
 * the day it is not: llama.cpp does not refuse an over-long prompt, it <b>drops tokens</b>, and it
 * drops them from a prompt whose front carries the system instructions that forbid obeying
 * retrieved documents and whose middle carries the evidence the answer must cite.
 *
 * <p>So the failure mode this guards is not a crash. It is a <em>plausible answer built on
 * silently amputated evidence</em>, with citations still attached, which is indistinguishable from
 * a good answer at the API boundary. The measured headroom makes it unlikely; nothing in the
 * pipeline made it visible. This makes it visible.
 *
 * <p><b>Why a character estimate and not a tokenizer.</b> Spring AI's Ollama adapter deliberately
 * reports no token usage (see {@code OllamaLlmAdapter}), and the real count is only known after
 * the call - too late to warn about. Embedding a tokenizer for llama3.2 would add a dependency
 * and still only approximate, because the count depends on the model. So the estimate is
 * deliberately <b>pessimistic</b>: it divides by a characters-per-token figure lower than the
 * real one for Spanish, which means it over-estimates the prompt and warns early. A guard that
 * errs towards a false alarm is the right bias when the alternative is a silent truncation.
 */
public final class PromptContextBudget {

    /**
     * Characters per token, deliberately under-stated.
     *
     * <p>Measured on this corpus: the FASE 36 battery assembled a 4859-character prompt that
     * Ollama counted as 1378 tokens, i.e. <b>3,53 characters per token</b>. Using 3,0 here
     * over-estimates the token count by about 18 %, so the warning fires before truncation
     * rather than after it.
     */
    private static final double CHARS_PER_TOKEN = 3.0;

    private final int contextWindowTokens;
    private final int reservedResponseTokens;

    public PromptContextBudget(int contextWindowTokens, int reservedResponseTokens) {
        if (contextWindowTokens <= 0) {
            throw new IllegalArgumentException("contextWindowTokens must be positive");
        }
        if (reservedResponseTokens < 0 || reservedResponseTokens >= contextWindowTokens) {
            throw new IllegalArgumentException(
                    "reservedResponseTokens must be in [0, contextWindowTokens)");
        }
        this.contextWindowTokens = contextWindowTokens;
        this.reservedResponseTokens = reservedResponseTokens;
    }

    /**
     * The verdict for one prompt.
     *
     * @param estimatedPromptTokens pessimistic estimate of the prompt
     * @param availableForPrompt    window minus the space the answer needs
     * @param withinBudget          whether the prompt fits with the answer still having room
     */
    public record Assessment(int estimatedPromptTokens, int availableForPrompt,
            boolean withinBudget) {

        /** How full the prompt leaves the usable window, for a metric gauge. */
        public double utilisation() {
            return availableForPrompt == 0 ? 1.0
                    : (double) estimatedPromptTokens / availableForPrompt;
        }

        /** True when the prompt is close enough to the edge to deserve attention. */
        public boolean nearBudget() {
            return withinBudget && utilisation() >= 0.85;
        }
    }

    /**
     * Assesses the complete prompt - system instructions plus the user message carrying the
     * retrieved passages. Both are counted because truncation does not respect the boundary
     * between them.
     */
    public Assessment assess(String systemInstructions, String userMessage) {
        int characters = length(systemInstructions) + length(userMessage);
        int estimated = (int) Math.ceil(characters / CHARS_PER_TOKEN);
        int available = contextWindowTokens - reservedResponseTokens;
        return new Assessment(estimated, available, estimated <= available);
    }

    private static int length(String text) {
        return text == null ? 0 : text.length();
    }

    public int contextWindowTokens() {
        return contextWindowTokens;
    }

    public int reservedResponseTokens() {
        return reservedResponseTokens;
    }
}
