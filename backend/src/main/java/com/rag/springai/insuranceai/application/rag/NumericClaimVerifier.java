package com.rag.springai.insuranceai.application.rag;

import com.rag.springai.insuranceai.domain.rag.NumericFigure;
import com.rag.springai.insuranceai.domain.rag.NumericOperand;
import com.rag.springai.insuranceai.domain.rag.OperandRoleReader;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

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
 * recommendation. A larger model is not usable on this host, though the first measurement of why
 * was wrong and is worth stating correctly: {@code gemma4:latest} does <em>not</em> "fail to
 * load" - it loads and answers, but takes <b>300,4 s</b> to cold-load, which exceeds the
 * backend's 180 s read timeout toward Ollama, so the first request after any idle period could
 * never succeed. It also generates 26 % slower.
 *
 * <p>But the deterministic check is the better engineering answer regardless of model size: a
 * {@link BigDecimal} subtraction is not wrong 15,7 % of the time, and no number of parameters
 * makes arithmetic stop being probabilistic for a language model.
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
    public record Verification(List<NumericFigure> unverified, int verifiedCount, int materialCount,
            List<OperandGroundingPolicy.Conflict> conflicts) {

        public Verification(List<NumericFigure> unverified, int verifiedCount, int materialCount) {
            this(unverified, verifiedCount, materialCount, List.of());
        }

        public boolean allVerified() {
            return unverified.isEmpty();
        }

        /** Figures as written, for an audit record that must not contain the answer text. */
        public String unverifiedLiterals() {
            return unverified.stream().map(NumericFigure::toString).distinct()
                    .reduce((a, b) -> a + ", " + b).orElse("");
        }

        /**
         * Roles the question and the documentation filled differently.
         *
         * <p>Reported separately from {@link #unverifiedLiterals()} because the two mean different
         * things to whoever reads the audit trail: an unverified literal is a figure with no
         * support, whereas a conflict is a figure with support that belongs to a <em>different
         * case</em> than the one asked about. Lumping them together is what made the 4.700 €
         * answer look acceptable.
         */
        public String conflictSummary() {
            // Capped at three: one real question produced fourteen conflict lines, which pushed
            // the actual unverified figures off the end of the audit entry.
            List<String> described = conflicts.stream()
                    .map(OperandGroundingPolicy.Conflict::describe).distinct().toList();
            String head = described.stream().limit(3).reduce((a, b) -> a + "; " + b).orElse("");
            return described.size() > 3 ? head + " (+" + (described.size() - 3) + " mas)" : head;
        }

        public boolean hasOperandConflict() {
            return !conflicts.isEmpty();
        }
    }

    /**
     * Verifies the figures in {@code answer} against {@code question} and {@code evidencePassages}.
     *
     * <p>Never throws: a verifier that can fail with an exception would turn a wrong amount into a
     * 500, which is a worse outcome than the one it exists to prevent.
     */
    public Verification verify(String answer, String question, List<String> evidencePassages) {
        List<NumericFigure> claimed = claimsIn(answer);
        OperandGroundingPolicy.Grounding grounding = policy.ground(question, evidencePassages);

        if (claimed.isEmpty()) {
            return new Verification(List.of(), 0, 0, grounding.conflicts());
        }

        // The role-aware pool: operands the question contradicted have already been withheld by
        // the policy, which is what makes a substituted deductible unreachable instead of
        // derivable. See OperandGroundingPolicy for why removal beats recomputation here.
        Set<NumericFigure> sources = grounding.usable().stream()
                .map(NumericOperand::figure)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Set<NumericFigure> derivable = deriveAll(sources);

        // Figures the answer presents AS THIS CLAIM'S indemnity, which are held to the computed
        // value rather than to mere presence in the evidence. See checkIndemnity.
        Set<NumericFigure> statedIndemnities = grounding.hasExpectedIndemnity()
                ? OperandRoleReader.read(answer, NumericOperand.Provenance.CALCULATED).stream()
                        .filter(o -> o.hasRole(NumericOperand.Role.INDEMNITY))
                        .map(NumericOperand::figure)
                        .filter(f -> f.unit() == NumericFigure.Unit.EUR)
                        .collect(Collectors.toCollection(LinkedHashSet::new))
                : Set.of();

        List<NumericFigure> unverified = new ArrayList<>();
        int verified = 0;
        for (NumericFigure figure : claimed) {
            if (isSubstitutedResult(figure, grounding)) {
                // The answer to a question that was not asked: this amount is what the operation
                // yields using an operand the question explicitly contradicted. Rejected
                // regardless of documentary support, because the support belongs to the other
                // case. Checked before the INDEMNITY rule since it does not depend on how the
                // sentence is worded, which is the gap that let one run in three through.
                unverified.add(figure);
                continue;
            }
            if (statedIndemnities.stream().anyMatch(figure::matches)
                    && !matchesExpectedIndemnity(figure, grounding)) {
                // Presented as the result for a case whose operands the question fixed, and not
                // equal to that result. Documentary support is irrelevant here: a worked example
                // elsewhere in the corpus is not support for THIS claim.
                unverified.add(figure);
                continue;
            }
            boolean supported = sources.stream().anyMatch(figure::matches)
                    || derivable.stream().anyMatch(figure::matches);
            if (supported) {
                verified++;
            }
            else {
                unverified.add(figure);
            }
        }
        return new Verification(List.copyOf(unverified), verified, claimed.size(),
                grounding.conflicts());
    }

    /**
     * Whether a figure offered as the indemnity equals the one the question's operands determine.
     *
     * <p>This is the rule that finally closed the measured defect, and the reason it was needed
     * is worth stating. Shadowing the contract's contradicting deductible made 5.000 − 300
     * unreachable by <em>derivation</em>, and the deployed system still answered 4.700 € in two
     * of three runs - because {@code 4.700 €} appears <b>verbatim</b> in the indemnities guide as
     * part of a worked example, and "the figure is in the evidence" was enough to pass.
     *
     * <p>For a limit or a documented deductible that rule is right. For a <em>result</em> it is
     * not: an amount asserted as this claim's indemnity is a statement about the asker's case,
     * and an example computed for somebody else's case is not evidence for it. So where the
     * question determines the arithmetic, the result is computed and compared, to the cent.
     */
    private static boolean matchesExpectedIndemnity(NumericFigure figure,
            OperandGroundingPolicy.Grounding grounding) {
        return figure.value().setScale(2, RoundingMode.HALF_UP)
                .compareTo(grounding.expectedIndemnity()) == 0;
    }

    /** Whether this amount is the result the operation gives with a contradicted operand. */
    private static boolean isSubstitutedResult(NumericFigure figure,
            OperandGroundingPolicy.Grounding grounding) {
        if (figure.unit() != NumericFigure.Unit.EUR
                || grounding.substitutedResults().isEmpty()) {
            return false;
        }
        BigDecimal scaled = figure.value().setScale(2, RoundingMode.HALF_UP);
        return grounding.substitutedResults().stream().anyMatch(v -> v.compareTo(scaled) == 0);
    }

    /**
     * The figures in an answer that are actually factual claims about this case.
     *
     * <p>Two exclusions, both of them corrections of <b>measured false rejections</b> from the
     * 255-case run of 2026-12-08, where four cases regressed against FASE 35 and two did so for
     * no good reason. Each is a rule about what a claim <em>is</em>, not an exception carved out
     * for a benchmark id.
     *
     * <ul>
     *   <li><b>Zero.</b> FT-039 asks what happens when the damage is below the deductible, and the
     *       correct answer is that nothing is paid. The model said {@code 0 €}, and the verifier
     *       rejected it because no passage states {@code 0 €} literally - no passage ever will.
     *       Zero is an assertion of <em>absence</em>, it carries no risk of economic
     *       substitution, and demanding documentary support for it would force an abstention on
     *       exactly the answer the documentation implies.</li>
     *   <li><b>Illustrative examples.</b> FT-036 asks what a deductible <em>is</em>. The answer
     *       was a correct definition that illustrated itself with "por ejemplo, 1.000 €", and the
     *       whole answer was discarded over that one figure. A number introduced as an example is
     *       explicitly not a claim about the user's policy, and the answer says so. Rejecting it
     *       is the failure mode the brief warns about: reaching zero errors by refusing
     *       everything.</li>
     * </ul>
     */
    private List<NumericFigure> claimsIn(String answer) {
        List<NumericFigure> claims = new ArrayList<>();
        for (NumericFigure.Located located : NumericFigure.locateAll(answer)) {
            NumericFigure figure = located.figure();
            if (!figure.isMaterial() || figure.value().signum() == 0) {
                continue;
            }
            if (isIllustrative(answer, located.start())) {
                continue;
            }
            claims.add(figure);
        }
        return List.copyOf(claims);
    }

    /**
     * Whether the figure at {@code start} falls inside a hypothetical clause.
     *
     * <p><b>Scoped to the sentence</b>, which is a correction of a measured failure rather than a
     * refinement. The first version looked back a fixed 40 characters, and FT-036 still abstained
     * in two of three runs on <em>"1.000 euros, 700 euros"</em>: the model writes <em>"Por
     * ejemplo, con una franquicia de 1.000 euros y un daño de 700 euros..."</em>, where the
     * second amount sits well beyond any fixed window and the first is reached only sometimes.
     * A character count was the wrong unit - what makes those figures hypothetical is that they
     * belong to the same clause as the cue.
     *
     * <p>The sentence boundary is also what keeps this from becoming a loophole. In <em>"Por
     * ejemplo, una franquicia puede ser de 1.000 €. En tu caso cobrarías 4.700 €."</em> the
     * example ends at the full stop, so 4.700 € remains a claim and is still checked - which the
     * battery pins down.
     */
    private static boolean isIllustrative(String answer, int start) {
        String haystack = answer.toLowerCase(Locale.ROOT);
        Matcher cue = ILLUSTRATIVE_CUE.matcher(haystack);
        while (cue.find()) {
            if (cue.start() > start) {
                break;
            }
            int sentenceEnd = sentenceEndAfter(haystack, cue.end());
            if (start < sentenceEnd) {
                return true;
            }
        }
        return false;
    }

    /** The end of the clause a cue opens: the next sentence terminator, or the end of the text. */
    private static int sentenceEndAfter(String text, int from) {
        Matcher terminator = SENTENCE_END.matcher(text);
        return terminator.find(from) ? terminator.start() : text.length();
    }

    /**
     * A full stop, question or exclamation mark, or a line break.
     *
     * <p>A decimal comma cannot be mistaken for a terminator because only {@code .} is listed and
     * Spanish writes decimals with {@code ,}. The lookahead excludes a dot between digits so
     * {@code 1.000} - thousands-separated - does not end the sentence either.
     */
    private static final Pattern SENTENCE_END = Pattern.compile("(?<!\\d)\\.(?!\\d)|[!?\\n\\r]");

    private static final Pattern ILLUSTRATIVE_CUE = Pattern.compile(
            "por ejemplo|p\\. ?ej\\.|pongamos|supongamos|imaginemos|imagina|a modo de ejemplo|"
                    + "por poner un (?:caso|ejemplo)|a modo ilustrativo|supuesto en el que|"
                    + "si (?:la|el|tu|su) [\\wáéíóúñ ]{0,24}(?:fuera|fuese|es) de");

    private final OperandGroundingPolicy policy;

    public NumericClaimVerifier() {
        this(new OperandGroundingPolicy());
    }

    public NumericClaimVerifier(OperandGroundingPolicy policy) {
        this.policy = policy == null ? new OperandGroundingPolicy() : policy;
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
