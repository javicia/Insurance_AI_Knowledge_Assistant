package com.rag.springai.insuranceai.application.rag;

import com.rag.springai.insuranceai.domain.rag.NumericFigure;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Checks that every amount, percentage and period an answer states can be traced to the evidence,
 * to the question, or to a deterministic calculation over those (FASE 36, bloque 8).
 *
 * <p><b>The defect this closes, measured.</b> FASE 35 found that <b>15,7 %</b> of grounded answers
 * presented a different amount from the one the documentation supports, <em>with the correct
 * citation in front of them</em>:
 *
 * <ul>
 *   <li>FT-211 - 600 € deductible, 5.000 € damage. Correct answer 4.400 €. The model said
 *       4.100 €, 4.700 € and 5.600 €.</li>
 *   <li>FT-213 - 10.000 € market value, 7.000 € repair. Correct answer 70 %. The model said
 *       7.500 €, 10.000 € and 11.000 €.</li>
 * </ul>
 *
 * <p>In insurance a wrong amount has economic consequences, so this is the defect that most
 * clearly disqualified the previous release for production use.
 *
 * <p><b>Why a deterministic verifier and not a better model.</b> That was the FASE 35
 * recommendation, and FASE 36 measured it as unavailable: on this host {@code gemma4:latest}
 * (9,61 GB) and {@code deepseek-r1:14b} (8,99 GB) both fail to load with HTTP 500 after five
 * minutes, with ~1 GB of RAM free. But the substitution is the better engineering answer anyway: a
 * {@link BigDecimal} subtraction is not wrong 15,7 % of the time, and no model size makes
 * arithmetic a probabilistic matter again.
 *
 * <p><b>The rule.</b> A material figure is <em>verified</em> when it appears in the retrieved
 * evidence, or in the user's own question, or equals a value this class computed from those by a
 * documented operation. Anything else is unverified, and an unverified amount must not be
 * presented as fact.
 *
 * <p><b>Why the question counts as a source.</b> These cases state their own operands - "con
 * franquicia de 600 € y un daño peritado de 5.000 €". Echoing 600 € back is not a hallucination,
 * it is quoting the asker. Treating it as unverified would make the verifier reject every
 * correctly-answered arithmetic question.
 *
 * <p><b>Scope limit, deliberately.</b> This does not implement an insurance calculation engine -
 * the brief forbids it and it would be far outside an informational assistant's remit. It computes
 * only the combinations the corpus documents and the dataset exercises: a difference (damage minus
 * deductible), a ratio as a percentage (repair over market value), and a value capped at a
 * documented limit. No formula is invented; if the operands for a combination are not present,
 * nothing is computed and the figure is simply reported as unverified.
 */
public class NumericClaimVerifier {

    /**
     * The outcome. {@code unverified} is what the caller acts on; {@code verifiedCount} is
     * reported too so coverage can be measured - the brief is explicit that reaching zero errors
     * by refusing every numeric question would not count as success.
     */
    public record Verification(List<NumericFigure> unverified, int verifiedCount, int materialCount) {

        public boolean allVerified() {
            return unverified.isEmpty();
        }

        /** Figures as written, for an audit record that must not contain the answer text. */
        public String unverifiedLiterals() {
            return unverified.stream().map(NumericFigure::toString).distinct()
                    .reduce((a, b) -> a + ", " + b).orElse("");
        }
    }

    /**
     * Verifies the figures in {@code answer} against {@code question} and {@code evidencePassages}.
     *
     * <p>Never throws: a verifier that can fail with an exception would turn a wrong amount into a
     * 500, which is a worse outcome than the one it exists to prevent.
     */
    public Verification verify(String answer, String question, List<String> evidencePassages) {
        List<NumericFigure> claimed = NumericFigure.extractAll(answer).stream()
                .filter(NumericFigure::isMaterial)
                .toList();
        if (claimed.isEmpty()) {
            return new Verification(List.of(), 0, 0);
        }

        Set<NumericFigure> sources = new LinkedHashSet<>(NumericFigure.extractAll(question));
        if (evidencePassages != null) {
            for (String passage : evidencePassages) {
                sources.addAll(NumericFigure.extractAll(passage));
            }
        }
        Set<NumericFigure> derivable = deriveAll(sources);

        List<NumericFigure> unverified = new ArrayList<>();
        int verified = 0;
        for (NumericFigure figure : claimed) {
            boolean supported = sources.stream().anyMatch(figure::matches)
                    || derivable.stream().anyMatch(figure::matches);
            if (supported) {
                verified++;
            }
            else {
                unverified.add(figure);
            }
        }
        return new Verification(List.copyOf(unverified), verified, claimed.size());
    }

    /**
     * Values obtainable from {@code sources} by the operations this corpus documents.
     *
     * <p>Computed over all ordered pairs rather than by trying to parse which number is the
     * deductible and which the damage. Deciding that from free text would be a guess, and a wrong
     * guess produces a confidently wrong "correct" answer - the exact failure mode being fixed.
     * Enumerating the arithmetically reachable values is weaker but honest: it can only ever
     * <em>accept</em> a figure the documentation and the question make reachable, and it never
     * asserts which operation the answer should have used.
     *
     * <p>Bounded on purpose. With {@code n} source figures this is O(n²); the pool is the question
     * plus eight retrieved passages, so n is small, and the cap below keeps a pathological
     * document from turning verification into a cost centre.
     */
    private Set<NumericFigure> deriveAll(Set<NumericFigure> sources) {
        List<NumericFigure> amounts = sources.stream()
                .filter(f -> f.unit() == NumericFigure.Unit.EUR)
                .limit(24)
                .toList();
        List<NumericFigure> percentages = sources.stream()
                .filter(f -> f.unit() == NumericFigure.Unit.PERCENT)
                .limit(12)
                .toList();

        Set<NumericFigure> derived = new LinkedHashSet<>();
        for (NumericFigure a : amounts) {
            for (NumericFigure b : amounts) {
                if (a == b) {
                    continue;
                }
                // Diferencia: indemnizacion = dano - franquicia (FT-211, FT-227).
                BigDecimal difference = a.value().subtract(b.value());
                if (difference.signum() > 0) {
                    derived.add(new NumericFigure(difference, NumericFigure.Unit.EUR, "calculado"));
                }
                // Razon como porcentaje: reparacion / valor venal (FT-212, FT-213).
                if (b.value().signum() != 0) {
                    BigDecimal ratio = a.value()
                            .multiply(BigDecimal.valueOf(100))
                            .divide(b.value(), 4, RoundingMode.HALF_UP);
                    if (ratio.compareTo(BigDecimal.ZERO) > 0
                            && ratio.compareTo(BigDecimal.valueOf(1000)) <= 0) {
                        derived.add(new NumericFigure(ratio, NumericFigure.Unit.PERCENT, "calculado"));
                    }
                }
                // Porcentaje documentado aplicado a un importe: el 75 % del valor venal.
                for (NumericFigure p : percentages) {
                    BigDecimal part = a.value()
                            .multiply(p.value())
                            .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
                    derived.add(new NumericFigure(part, NumericFigure.Unit.EUR, "calculado"));
                }
            }
        }
        return derived;
    }
}
