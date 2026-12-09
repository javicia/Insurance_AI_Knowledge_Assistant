package com.rag.springai.insuranceai.application.rag;

import com.rag.springai.insuranceai.domain.rag.NumericFigure;
import com.rag.springai.insuranceai.domain.rag.NumericOperand;
import com.rag.springai.insuranceai.domain.rag.OperandRoleReader;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Decides which value a role takes when the question and the contract disagree
 * (FASE 36, bloque O2).
 *
 * <p><b>The measured defect.</b> Asked for the indemnity with a deductible of 600 € and assessed
 * damage of 5.000 €, the assistant answered 4.700 € - which is 5.000 minus the <em>contract's</em>
 * 300 € deductible - and {@link NumericClaimVerifier} accepted it, because 300 € is genuinely in
 * the retrieved evidence. Arithmetically sound, contractually wrong.
 *
 * <p><b>Why this is not "the user always wins".</b> The brief is explicit that neither side gets
 * universal priority, and it is right. Two different questions are being asked with the same
 * words:
 *
 * <ul>
 *   <li><b>A hypothesis.</b> <em>"Con una franquicia de 600 € y un daño de 5.000 €, ¿cuánto me
 *       corresponde?"</em> The asker is positing figures. Answering with the contract's 300 €
 *       answers a question nobody asked.</li>
 *   <li><b>A contractual query.</b> <em>"¿Cuánto me corresponde por este siniestro según mi
 *       póliza?"</em> Here the contract's deductible is the whole point, and substituting a
 *       number the user happened to mention would be the error.</li>
 * </ul>
 *
 * <p>So the decision is driven by <b>who supplied the role</b>, which is recorded in
 * {@link NumericOperand.Provenance}: a role the user filled in is a role they are asking about,
 * and for that role their value governs the arithmetic. A role they did not fill in is governed
 * by the documentation. No global precedence is declared.
 *
 * <p><b>How the fix actually works - by removal, not by calculation.</b> This class does not
 * compute the answer and compare it. It <em>shadows</em> the conflicting operands: when the user
 * supplies a deductible, contract figures carrying the deductible role with a different value are
 * withheld from the pool of sources the verifier may derive from. 4.700 € then has nothing to be
 * derived from and is reported unverified, while every other legitimate derivation is untouched.
 *
 * <p>That matters because the alternative - deciding which operation the answer <em>should</em>
 * have used and checking the result - means picking operands out of free text, and a wrong pick
 * yields a confidently wrong verdict. Removing a contradicted operand can only ever cause an
 * abstention, never a false endorsement, and abstention is the safe direction.
 */
public class OperandGroundingPolicy {

    /**
     * The outcome: the operands a verifier may use, and the conflicts that were suppressed.
     *
     * <p>{@code conflicts} is reported rather than silently applied so the abstention can say
     * <em>which</em> role contradicted - the brief requires the discrepancy be surfaced, and an
     * audit entry reading "unverified figures" without naming the clash explains nothing.
     */
    public record Grounding(List<NumericOperand> usable, List<Conflict> conflicts,
            Intent intent, BigDecimal expectedIndemnity, Set<BigDecimal> substitutedResults) {

        public boolean hasConflict() {
            return !conflicts.isEmpty();
        }

        /**
         * Role names, for an audit record that must never contain the question or answer text.
         *
         * <p>Capped at three. One real question produced fourteen conflict lines, which is not a
         * diagnosis, it is a wall of text - and it pushed the actual unverified figures off the
         * end of the audit entry.
         */
        public String conflictSummary() {
            List<String> described = conflicts.stream().map(Conflict::describe).distinct().toList();
            String head = described.stream().limit(3).reduce((a, b) -> a + "; " + b).orElse("");
            return described.size() > 3 ? head + " (+" + (described.size() - 3) + " mas)" : head;
        }

        /** Whether the question pinned down the indemnity arithmetic by itself. */
        public boolean hasExpectedIndemnity() {
            return expectedIndemnity != null;
        }

        /**
         * Results the same operation would give using an operand the question <em>contradicted</em>.
         *
         * <p>This is the last of three attempts at the measured defect, and the first to reach
         * zero on the deployed system, so the progression is worth recording:
         *
         * <ol>
         *   <li><b>Shadowing</b> the contract's conflicting deductible made 5.000 − 300
         *       underivable. The system still answered 4.700 € in two of three runs, because
         *       {@code 4.700 €} occurs verbatim in a worked example in the indemnities guide and
         *       "appears in the evidence" endorsed it.</li>
         *   <li><b>Binding the indemnity</b> to the computed value caught it when the answer
         *       phrased the figure as an indemnity. One run in three still slipped through: the
         *       model wrote the amount without a cue the role reader recognises, so no
         *       {@code INDEMNITY} role was attached and the rule never fired.</li>
         *   <li><b>This.</b> Instead of depending on how the answer words things, it enumerates
         *       the wrong answers <em>arithmetically</em>: for each contradicted deductible, the
         *       result that deductible would have produced. 4.700 € is on that list by
         *       construction, however the sentence is phrased.</li>
         * </ol>
         *
         * <p>It stays narrow on purpose. Only deductibles the question actually contradicted
         * generate entries, and only for the one documented operation, so a figure can land here
         * only by being the answer to a question that was not asked.
         */
    }

    /** A role filled with one value by the asker and a different one by the documentation. */
    public record Conflict(NumericOperand.Role role, NumericOperand userValue,
            NumericOperand contractValue) {

        public String describe() {
            return role + ": pregunta=" + userValue.figure() + " vs documento="
                    + contractValue.figure();
        }
    }

    /** What the question is for. Drives precedence, and nothing else. */
    public enum Intent {
        /** The asker posits the operands; their values govern. */
        HYPOTHETICAL,
        /** The asker asks what their documentation says; the contract governs. */
        CONTRACTUAL
    }

    /**
     * Builds the usable operand set for one question and its evidence.
     *
     * <p>Never throws and never returns {@code null}: this sits on the answer path, and a verifier
     * that can fail with an exception turns a wrong amount into an HTTP 500 - worse than the
     * defect it exists to prevent.
     */
    public Grounding ground(String question, List<String> evidencePassages) {
        List<NumericOperand> fromQuestion =
                OperandRoleReader.read(question, NumericOperand.Provenance.USER_SUPPLIED);
        List<NumericOperand> fromEvidence = new ArrayList<>();
        if (evidencePassages != null) {
            for (String passage : evidencePassages) {
                fromEvidence.addAll(
                        OperandRoleReader.read(passage, NumericOperand.Provenance.CONTRACT_RETRIEVED));
            }
        }

        // A question that supplies its own roled operands is positing a case. One that supplies
        // none - "¿qué es una franquicia?", "¿cuánto cubre mi póliza?" - is asking about the
        // documentation. This is read from the operands themselves rather than from phrasing
        // cues: "si tuviera" and "tengo" are used interchangeably by real users, whereas having
        // stated a deductible is unambiguous.
        Map<NumericOperand.Role, NumericOperand> userRoles =
                new EnumMap<>(NumericOperand.Role.class);
        for (NumericOperand operand : fromQuestion) {
            if (operand.role() != NumericOperand.Role.UNKNOWN
                    && operand.role() != NumericOperand.Role.INDEMNITY) {
                userRoles.putIfAbsent(operand.role(), operand);
            }
        }
        Intent intent = userRoles.isEmpty() ? Intent.CONTRACTUAL : Intent.HYPOTHETICAL;

        List<Conflict> conflicts = new ArrayList<>();
        Set<NumericOperand> usable = new LinkedHashSet<>(fromQuestion);

        for (NumericOperand candidate : fromEvidence) {
            NumericOperand userValue = userRoles.get(candidate.role());
            if (userValue != null && candidate.conflictsWith(userValue)) {
                // Suppressed, and recorded. This single branch is what makes 4.700 € unreachable.
                conflicts.add(new Conflict(candidate.role(), userValue, candidate));
                continue;
            }
            usable.add(candidate);
        }

        // Deduplicated by value+unit+role so eight passages repeating the same limit do not
        // inflate the O(n^2) derivation the verifier runs over this set.
        Map<String, NumericOperand> distinct = new LinkedHashMap<>();
        for (NumericOperand operand : usable) {
            distinct.putIfAbsent(operand.figure().value().stripTrailingZeros().toPlainString()
                    + "|" + operand.figure().unit() + "|" + operand.role(), operand);
        }
        BigDecimal expected = expectedIndemnity(userRoles);
        return new Grounding(List.copyOf(distinct.values()), List.copyOf(conflicts), intent,
                expected, substitutedResults(userRoles, conflicts));
    }

    /**
     * The indemnity the question's own figures determine, or {@code null} if they do not
     * determine one.
     *
     * <p><b>Why shadowing alone was not enough, measured.</b> Withholding the contract's
     * contradicting deductible makes 5.000 − 300 unreachable <em>by derivation</em> - and the
     * deployed system still answered 4.700 € twice in three runs. The reason is that
     * {@code 4.700 €} occurs <b>literally</b> in the corpus, inside a worked example in the
     * indemnities guide, so it was accepted under the oldest and most permissive rule of all:
     * the figure appears in the evidence.
     *
     * <p>That rule is correct for a limit or a documented deductible, and wrong for a result. An
     * amount presented as <em>this</em> claim's indemnity is an assertion about the user's case,
     * and a worked example elsewhere in the documentation is not support for it. So when the
     * question supplies the operands, the indemnity stops being something to look up and becomes
     * something to compute.
     *
     * <p><b>Scope.</b> One operation only - base minus deductible - because it is the only one
     * the corpus documents and the dataset exercises. {@code HALF_UP} to the cent, which is the
     * rounding insurance settlements use. If the question does not supply a deductible and a
     * base, this returns {@code null} and nothing is asserted: a contractual query is answered
     * from the documentation, exactly as before.
     */
    private static Set<BigDecimal> substitutedResults(
            Map<NumericOperand.Role, NumericOperand> userRoles, List<Conflict> conflicts) {
        BigDecimal base = indemnityBase(userRoles);
        if (base == null || userRoles.get(NumericOperand.Role.DEDUCTIBLE) == null) {
            return Set.of();
        }
        Set<BigDecimal> wrong = new LinkedHashSet<>();
        for (Conflict conflict : conflicts) {
            if (conflict.role() != NumericOperand.Role.DEDUCTIBLE
                    || conflict.contractValue().figure().unit() != NumericFigure.Unit.EUR) {
                continue;
            }
            BigDecimal result = base.subtract(conflict.contractValue().figure().value())
                    .setScale(2, RoundingMode.HALF_UP);
            if (result.signum() > 0) {
                wrong.add(result);
            }
        }
        // The correct result is never a substitution, even if some contradicted operand happens
        // to reproduce it.
        BigDecimal correct = expectedIndemnity(userRoles);
        if (correct != null) {
            wrong.removeIf(value -> value.compareTo(correct) == 0);
        }
        return Set.copyOf(wrong);
    }

    /** The amount a deduction applies to: the lesser of assessed damage and market value. */
    private static BigDecimal indemnityBase(Map<NumericOperand.Role, NumericOperand> userRoles) {
        BigDecimal base = null;
        for (NumericOperand.Role role : new NumericOperand.Role[] {
                NumericOperand.Role.ASSESSED_DAMAGE, NumericOperand.Role.MARKET_VALUE }) {
            NumericOperand candidate = userRoles.get(role);
            if (candidate == null || candidate.figure().unit() != NumericFigure.Unit.EUR) {
                continue;
            }
            base = base == null ? candidate.figure().value()
                    : base.min(candidate.figure().value());
        }
        return base;
    }

    private static BigDecimal expectedIndemnity(Map<NumericOperand.Role, NumericOperand> userRoles) {
        NumericOperand deductible = userRoles.get(NumericOperand.Role.DEDUCTIBLE);
        if (deductible == null || deductible.figure().unit() != NumericFigure.Unit.EUR) {
            return null;
        }
        // The assessed damage is the base; a market value is the base instead when the damage
        // exceeds it, which is the total-loss settlement the guide describes. Taking the smaller
        // of the two reproduces that without inventing a rule: you are never indemnified more
        // than the vehicle was worth, nor more than the damage done.
        BigDecimal base = indemnityBase(userRoles);
        if (base == null) {
            return null;
        }
        BigDecimal result = base.subtract(deductible.figure().value())
                .setScale(2, RoundingMode.HALF_UP);
        // A deductible above the base pays nothing rather than a negative amount.
        return result.signum() < 0 ? BigDecimal.ZERO.setScale(2) : result;
    }
}
