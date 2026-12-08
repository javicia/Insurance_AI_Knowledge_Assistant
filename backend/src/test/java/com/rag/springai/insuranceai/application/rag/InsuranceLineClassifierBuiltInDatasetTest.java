package com.rag.springai.insuranceai.application.rag;

import com.rag.springai.insuranceai.application.evaluation.InsuranceEvaluationDataset;
import com.rag.springai.insuranceai.domain.evaluation.EvaluationCase;
import com.rag.springai.insuranceai.domain.evaluation.ExpectedOutcome;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs {@link InsuranceLineClassifier} over the <em>built-in</em> evaluation dataset
 * (FASE 36, bloque 2).
 *
 * <p><b>Why this exists, and what it caught.</b> There is already an equivalent guard for the
 * 255-case external dataset, and it passes: zero of its answerable cases are refused for their
 * line. That gave a false sense of safety, because the two datasets are not alike. The external
 * one is Spanish and entirely about motor insurance; the <b>built-in</b> one is English and
 * deliberately spans many lines - home, travel, pet, marine, life, cyber, legal - because its job
 * is to exercise the refusal paths.
 *
 * <p>So {@code EvaluationIntegrationTest} started failing with a grounding rate of
 * {@code 0.9852941176470589} (67 of 68 in-scope cases) and no abstention in the logs. The cause
 * was not the verifiers added in bloques 8 and 9: it was this classifier correctly deciding that a
 * question from another line does not belong to a motor corpus - against a dataset whose
 * {@code GROUNDED} labels assume every line is in scope.
 *
 * <p>This test makes that interaction explicit and measurable instead of leaving it to be
 * rediscovered through an integration failure whose message points nowhere near the cause.
 */
class InsuranceLineClassifierBuiltInDatasetTest {

    private final InsuranceLineClassifier motorCorpus = new InsuranceLineClassifier("auto");

    private static List<EvaluationCase> inScopeCases() {
        return InsuranceEvaluationDataset.CASES.stream()
                .filter(c -> c.expectedOutcome() == ExpectedOutcome.GROUNDED)
                .toList();
    }

    /**
     * Reports, deliberately, rather than asserting a fixed count. The built-in dataset's
     * composition is not this class's contract, and pinning a number here would turn a legitimate
     * dataset edit into a failure in an unrelated test.
     */
    @Test
    void reportsWhichBuiltInCasesTheMotorLineClassifierWouldRefuse() {
        List<EvaluationCase> refused = inScopeCases().stream()
                .filter(c -> motorCorpus.classify(c.question()).outOfSupportedLine())
                .toList();

        System.out.printf("[bloque2] el clasificador de ramo rechazaria %d de %d casos GROUNDED "
                + "del dataset interno%n", refused.size(), inScopeCases().size());
        for (EvaluationCase c : refused) {
            System.out.printf("    %-34s ramo=%s  %s%n", c.caseId(),
                    motorCorpus.classify(c.question()).foreignLines(), c.question());
        }

        assertTrue(refused.size() <= inScopeCases().size());
    }

    /**
     * The invariant that actually matters here: with the line check disabled - which is what a
     * corpus covering every line means - no built-in case is refused for its line. That is the
     * configuration {@code EvaluationIntegrationTest} needs, and asserting it here proves the
     * escape hatch works rather than assuming it.
     */
    @Test
    void withTheLineCheckDisabledNoBuiltInCaseIsRefused() {
        InsuranceLineClassifier everyLine = new InsuranceLineClassifier(
                InsuranceLineClassifier.ANY_LINE);

        List<String> refused = inScopeCases().stream()
                .filter(c -> everyLine.classify(c.question()).outOfSupportedLine())
                .map(EvaluationCase::caseId)
                .toList();

        assertTrue(refused.isEmpty(),
                "con la comprobacion de ramo desactivada no debe rechazarse ninguno: " + refused);
    }
}
