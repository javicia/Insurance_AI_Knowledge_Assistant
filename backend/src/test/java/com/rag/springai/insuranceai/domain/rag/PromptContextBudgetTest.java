package com.rag.springai.insuranceai.domain.rag;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The context budget, checked against the sizes this deployment actually produces
 * (FASE 36, bloque O3).
 *
 * <p>The numbers in these tests are measurements, not illustrations: 4096 and 512 are the
 * configured {@code num_ctx} and {@code num_predict}, and 1205 / 1378 tokens are the largest
 * prompts observed in the Ollama server log over 206 and then 451 real requests. The point of
 * asserting them is that a future change to retrieval breadth - {@code final-top-k} from 8 to
 * 16, say - fails here rather than in production, where the symptom would be a fluent answer
 * built on truncated evidence.
 */
class PromptContextBudgetTest {

    /** The deployed configuration. */
    private final PromptContextBudget budget = new PromptContextBudget(4096, 512);

    @Test
    void theLargestPromptEverObservedFitsWithRoomToSpare() {
        // 1378 tokens was the real count Ollama reported for the 8-chunk battery prompt, which
        // measured 4859 characters. Reconstructed at that size here.
        String evidence = "x".repeat(4859 - 400);
        String system = "y".repeat(400);

        var assessment = budget.assess(system, evidence);

        assertTrue(assessment.withinBudget(),
                () -> "el prompt real mas grande medido debe caber: ~"
                        + assessment.estimatedPromptTokens() + " de "
                        + assessment.availableForPrompt());
        assertEquals(3584, assessment.availableForPrompt(), "4096 - 512 reservados");
    }

    /**
     * The estimate must be pessimistic. If it under-counted, the warning would arrive after the
     * truncation it exists to pre-empt.
     */
    @Test
    void theEstimateOvercountsRatherThanUndercounts() {
        // Measured on this corpus: 4859 characters were 1378 real tokens (3,53 chars/token).
        var assessment = budget.assess("", "x".repeat(4859));

        assertTrue(assessment.estimatedPromptTokens() > 1378,
                () -> "debe sobreestimar los 1378 tokens reales, no subestimarlos: "
                        + assessment.estimatedPromptTokens());
    }

    @Test
    void aPromptBeyondTheWindowIsReportedAsOverBudget() {
        var assessment = budget.assess("", "x".repeat(20_000));

        assertFalse(assessment.withinBudget());
        assertTrue(assessment.utilisation() > 1.0);
    }

    /**
     * The near-budget band exists so the condition is seen while it is still harmless. Truncation
     * that is only detected once it happens has already cost an answer.
     */
    @Test
    void thePromptIsFlaggedBeforeItOverflowsNotAfter() {
        // 90 % of the 3584 usable tokens, in characters at the pessimistic 3,0 ratio.
        int characters = (int) (3584 * 0.90 * 3.0);

        var assessment = budget.assess("", "x".repeat(characters));

        assertTrue(assessment.withinBudget(), "todavia cabe");
        assertTrue(assessment.nearBudget(),
                () -> "al " + Math.round(assessment.utilisation() * 100)
                        + "% debe avisar antes de desbordar");
    }

    @Test
    void anEmptyPromptIsTriviallyWithinBudget() {
        var assessment = budget.assess(null, null);

        assertTrue(assessment.withinBudget());
        assertEquals(0, assessment.estimatedPromptTokens());
        assertFalse(assessment.nearBudget());
    }

    /**
     * A budget reserving the whole window, or none of it, is a configuration mistake rather than
     * a usable setting - and it must fail at startup, not on the first question.
     */
    @Test
    void anImpossibleBudgetIsRejectedAtConstruction() {
        assertThrows(IllegalArgumentException.class, () -> new PromptContextBudget(0, 0));
        assertThrows(IllegalArgumentException.class, () -> new PromptContextBudget(4096, 4096));
        assertThrows(IllegalArgumentException.class, () -> new PromptContextBudget(4096, -1));
    }

    /**
     * Guards the decision recorded in {@code application.yaml}: 2048 was rejected because the
     * measured peak of 1514 tokens (prompt plus answer) leaves too little margin. This states
     * the arithmetic so the rejection is not just prose.
     */
    @Test
    void theRejectedTwoThousandWindowWouldLeaveNoMargin() {
        var narrow = new PromptContextBudget(2048, 512);

        assertEquals(1536, narrow.contextWindowTokens() - narrow.reservedResponseTokens());
        // The largest real prompt was 1205 tokens, so a 1536-token allowance leaves 331 - under a
        // quarter of one retrieved passage at the sizes this corpus produces.
        var assessment = narrow.assess("", "x".repeat((int) (1205 * 3.53)));
        assertTrue(assessment.nearBudget() || !assessment.withinBudget(),
                () -> "con 2048 el maximo medido ya queda en zona de riesgo: "
                        + Math.round(assessment.utilisation() * 100) + "%");
    }
}
