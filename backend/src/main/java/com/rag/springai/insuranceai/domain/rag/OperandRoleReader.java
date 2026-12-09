package com.rag.springai.insuranceai.domain.rag;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads what each number in a Spanish insurance sentence <em>is</em> (FASE 36, bloque O2).
 *
 * <p>Needed because {@link NumericClaimVerifier} compared values and nothing else, so it accepted
 * <em>"5.000 − 300 = 4.700 €"</em> for a question that had supplied a 600 € deductible: 300 € was
 * in the retrieved conditions, so the subtraction was derivable. Objecting to that requires
 * knowing 300 € was a <em>deductible</em> and that the asker had already given a different one -
 * see {@link NumericOperand}.
 *
 * <p><b>How a role is decided.</b> By the cue word nearest to the number, searched in a window
 * before it and a shorter one after it. Spanish puts the quantity after its noun far more often
 * than before - <em>"franquicia de 300 €"</em>, <em>"un daño peritado de 5.000 €"</em> - so the
 * backward window is the wider of the two, but both are searched because
 * <em>"5.000 € de daño peritado"</em> is also ordinary.
 *
 * <p><b>Why the nearest cue and not the first.</b> One sentence routinely carries several roles:
 * <em>"con franquicia de 300 €, un daño de 12.000 € y un valor venal de 9.000 €"</em>. Taking the
 * first cue found would label all three as deductibles. Distance is a crude rule but it is the
 * one that matches how these sentences are written.
 *
 * <p><b>What it refuses to do.</b> No role is guessed. A number with no cue within range is
 * {@link NumericOperand.Role#UNKNOWN}, which is the commonest outcome and the correct one: most
 * figures in a contract passage are incidental - article numbers, versions, dates - and promoting
 * them to a role would reintroduce, from the other direction, exactly the confident-but-wrong
 * behaviour this class is here to prevent.
 */
public final class OperandRoleReader {

    /**
     * How far to look for a cue. 48 characters backwards covers <em>"una franquicia contratada
     * de"</em> with room to spare while stopping short of the previous clause; 24 forwards covers
     * <em>"de franquicia"</em>. Wider windows were not chosen for tidiness: they let a cue leak
     * across a comma into the next quantity, which is the failure the nearest-cue rule exists to
     * avoid.
     */
    private static final int LOOK_BACK = 48;
    private static final int LOOK_FORWARD = 24;

    /** See the forward branch of {@link #roleAt} for why postfixed cues are weighted down. */
    private static final int FORWARD_PENALTY = 10;

    /**
     * Windows for RETRIEVED text.
     *
     * <p>32 rather than the question's 48, and the figure is derived rather than picked: the
     * window must hold the WHOLE cue word plus the words between it and the number.
     * "La franquicia general es de 300 €" needs 25 characters from the start of {@code
     * franquicia} to the digit, so a 20-character window - tried first - cut the cue in half and
     * left even this plainly-roled amount unlabelled. 32 covers the real phrasings with slack
     * while still excluding the next clause.
     */
    private static final int STRICT_LOOK_BACK = 32;
    private static final int STRICT_LOOK_FORWARD = 12;

    /**
     * Cues per role, accent-free because {@link #normalize} strips diacritics - a rule that can be
     * bypassed by omitting a tilde is not a rule.
     *
     * <p>Only the vocabulary the curated corpus and the dataset actually use. This is not an
     * attempt at an insurance ontology.
     */
    private static final Map<NumericOperand.Role, Pattern> CUES =
            new EnumMap<>(NumericOperand.Role.class);

    static {
        CUES.put(NumericOperand.Role.DEDUCTIBLE,
                Pattern.compile("franquicia|deducible"));
        CUES.put(NumericOperand.Role.ASSESSED_DAMAGE,
                Pattern.compile("dano peritado|peritado|importe del dano|dano de|danos de|"
                        + "dano valorado|siniestro de|cuantia del dano|dano"));
        CUES.put(NumericOperand.Role.MARKET_VALUE,
                Pattern.compile("valor venal|valor de mercado|valor del vehiculo|venal"));
        CUES.put(NumericOperand.Role.REPAIR_COST,
                Pattern.compile("reparacion|reparar|coste de reparar|repararlo|arreglar"));
        // `por siniestro` was here and had to be removed: it is a FREQUENCY qualifier, not a
        // limit, and being postfixed it sat two characters from the number in
        // "...con franquicia es de 300 € por siniestro" - close enough to outrank the
        // `franquicia` seven characters behind it. The deductible was read as a coverage limit,
        // so no deductible conflict could ever be found and the headline substitution case went
        // undetected. A cue that attaches to several roles is worse than no cue.
        CUES.put(NumericOperand.Role.COVERAGE_LIMIT,
                Pattern.compile("limite|sublimite|maximo|hasta un maximo|tope|capital asegurado|"
                        + "suma asegurada"));
        CUES.put(NumericOperand.Role.THRESHOLD_PERCENT,
                Pattern.compile("umbral|supera el|excede el|por encima del|a partir del"));
        CUES.put(NumericOperand.Role.INDEMNITY,
                Pattern.compile("indemnizacion|indemniza|se abona|abonara|a cargo de la "
                        + "aseguradora|cobras|percibira|asume la aseguradora"));
    }

    private OperandRoleReader() {
    }

    /**
     * Every material figure in {@code text}, each with the role its context gives it.
     *
     * <p>Only {@linkplain NumericFigure#isMaterial() material} figures are returned - amounts and
     * percentages. Bare counts are list markers and article numbers, and periods were measured in
     * FASE 36 to produce false positives through conversions the corpus never states.
     */
    public static List<NumericOperand> read(String text, NumericOperand.Provenance provenance) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        // Retrieved passages are read STRICTLY; a question is read generously. This asymmetry is
        // the correction of a measured failure, and the numbers behind it matter.
        //
        // A question is one or two short clauses written by the asker, where every cue genuinely
        // belongs to the number beside it. A retrieved chunk is several hundred words of contract
        // in which the word `franquicia` appears once and a dozen unrelated amounts follow. With
        // the question's window applied to evidence, ONE real question produced fourteen
        // "conflicts" - including `DEDUCTIBLE: 300 € vs 6.820 €` and a deductible read as 4.700 €.
        //
        // That noise was not cosmetic. Each spurious conflict widens the set of results the
        // verifier treats as substitutions, and the deployed system went from answering numeric
        // questions wrongly to abstaining on ALL of them - the outcome the brief explicitly
        // rules out. So for evidence the cue must sit essentially against the number:
        // "franquicia de 300 €" spans fifteen characters, and a contract that does not put the
        // noun next to the figure is not confident evidence of that figure's role.
        boolean strict = provenance == NumericOperand.Provenance.CONTRACT_RETRIEVED;
        int lookBack = strict ? STRICT_LOOK_BACK : LOOK_BACK;
        int lookForward = strict ? STRICT_LOOK_FORWARD : LOOK_FORWARD;

        String haystack = normalize(text);
        List<NumericOperand> operands = new ArrayList<>();
        for (NumericFigure.Located located : NumericFigure.locateAll(text)) {
            if (!located.figure().isMaterial()) {
                continue;
            }
            operands.add(new NumericOperand(located.figure(),
                    roleAt(haystack, located.start(), located.end(), lookBack, lookForward),
                    provenance, ""));
        }
        return List.copyOf(operands);
    }

    /**
     * The role whose cue sits closest to the figure.
     *
     * <p>A percentage next to a total-loss rule is a threshold rather than any monetary role, and
     * that is resolved by the cue vocabulary rather than by a special case: the percentage cues
     * ({@code supera el}, {@code umbral}) are distinct from the amount cues.
     */
    private static NumericOperand.Role roleAt(String text, int start, int end,
            int lookBack, int lookForward) {
        int backFrom = Math.max(0, start - lookBack);
        int forwardTo = Math.min(text.length(), end + lookForward);
        String before = text.substring(backFrom, Math.min(start, text.length()));
        String after = text.substring(Math.min(end, text.length()), forwardTo);

        NumericOperand.Role best = NumericOperand.Role.UNKNOWN;
        int bestDistance = Integer.MAX_VALUE;

        for (Map.Entry<NumericOperand.Role, Pattern> entry : CUES.entrySet()) {
            // Backwards: the LAST match is the nearest one to the number.
            Matcher backward = entry.getValue().matcher(before);
            int lastEnd = -1;
            while (backward.find()) {
                lastEnd = backward.end();
            }
            if (lastEnd >= 0) {
                int distance = before.length() - lastEnd;
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = entry.getKey();
                }
            }
            // Forwards: the FIRST match is the nearest.
            Matcher forward = entry.getValue().matcher(after);
            if (forward.find()) {
                // Penalised by a constant, and the constant is the point. Spanish normally puts
                // the noun BEFORE its quantity ("franquicia de 300 €"), and a postfixed word is
                // weaker evidence - it may belong to the next clause rather than to this number.
                // Without the penalty a trailing qualifier two characters away beats the real
                // noun seven characters behind, which is exactly how a deductible came to be read
                // as a coverage limit. FORWARD_PENALTY is set just above the typical "<noun> de "
                // gap so a genuine preceding noun wins, while "5.000 € de daño peritado" - where
                // the noun really does follow - still resolves.
                int distance = forward.start() + FORWARD_PENALTY;
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = entry.getKey();
                }
            }
        }
        return best;
    }

    /**
     * Lower-cases and strips accents <b>without changing the length of the string</b>.
     *
     * <p>This is load-bearing and was wrong in the first version, which is worth recording. It
     * used the usual idiom - NFD-decompose, then delete the combining marks with a regex - and
     * that idiom <em>shortens</em> the text: {@code "ó"} becomes two code units and then one
     * again. The offsets come from {@link NumericFigure#locateAll} and are taken on the ORIGINAL
     * string, so every window after the first accented character was displaced. The effect was
     * total rather than subtle: no role was ever read, and the acceptance battery caught it on
     * its first run with the headline substitution case passing through unchallenged.
     *
     * <p>So each character is mapped individually here. A decomposed character contributes its
     * base letter and nothing else, which keeps indices aligned by construction instead of by
     * assumption.
     */
    private static String normalize(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            String decomposed = Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFD);
            char base = decomposed.charAt(0);
            // A combining mark as the first code unit would mean the character carries no base
            // letter of its own; keep the original so the length is still one for one.
            out.append(Character.getType(base) == Character.NON_SPACING_MARK ? c : base);
        }
        return out.toString();
    }
}
