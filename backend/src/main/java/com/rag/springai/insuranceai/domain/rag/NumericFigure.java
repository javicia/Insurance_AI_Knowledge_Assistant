package com.rag.springai.insuranceai.domain.rag;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A number stated in Spanish insurance text, with its unit and the literal that produced it
 * (FASE 36, bloque 8).
 *
 * <p><b>Why this type exists.</b> The FASE 35 measurement found that 15,7 % of grounded answers
 * presented a <em>different</em> amount from the one the documentation supports - 4.100/4.700/5.600
 * where the answer was 4.400 €, 7.500/10.000/11.000 where it was 7.000 €. Detecting that requires
 * comparing numbers, and comparing numbers requires parsing them correctly first. In Spanish
 * insurance text {@code 4.400} is four thousand four hundred and {@code 4,400} is four point four:
 * a verifier that got that backwards would invent failures and miss real ones.
 *
 * <p><b>Why {@link BigDecimal} and not {@code double}.</b> These are monetary amounts. {@code
 * double} cannot represent 0,1 exactly, so a verifier built on it would eventually report a
 * mismatch between two figures that are in fact the same amount - and in an insurance context the
 * false accusation is as damaging as the missed error.
 *
 * <p><b>Why the unit travels with the value.</b> {@code 75} as a percentage and {@code 75} as euros
 * are different claims, and the brief is explicit that a 7.000 € own-damage figure must not be
 * reusable as a liability limit. Keeping them in separate units makes the confusion impossible to
 * express rather than merely discouraged.
 */
public record NumericFigure(BigDecimal value, Unit unit, String literal) {

    /**
     * The kinds of quantity this corpus states. Deliberately coarse: the point is to stop a
     * percentage being compared with an amount, not to model a unit system.
     */
    public enum Unit {
        /** Monetary amount, euros. */
        EUR,
        /** Percentage, 0-100. */
        PERCENT,
        /** A period expressed in days, months or years - normalized to days. */
        DAYS,
        /** A bare count with no unit attached. */
        COUNT
    }

    public NumericFigure {
        Objects.requireNonNull(value, "value must not be null");
        Objects.requireNonNull(unit, "unit must not be null");
        literal = literal == null ? "" : literal;
    }

    /**
     * Amounts are compared to the cent, percentages to two decimals. Exact equality would make the
     * verifier reject {@code 81,25 %} against a computed {@code 81,250000}, which is the same
     * number written differently.
     */
    private static final int SCALE = 2;

    /** Whether this figure and {@code other} state the same quantity in the same unit. */
    public boolean matches(NumericFigure other) {
        return other != null && unit == other.unit() && normalized().equals(other.normalized());
    }

    private BigDecimal normalized() {
        return value.setScale(SCALE, RoundingMode.HALF_UP);
    }

    // ------------------------------------------------------------------------------ parsing

    /**
     * Numbers as this corpus and its users write them. The order of the alternatives matters:
     * the thousands-separated form must be tried before the plain one, or {@code 4.400} would be
     * read as {@code 4}.
     */
    private static final Pattern NUMBER = Pattern.compile(
            "(?<num>"
                    // 4.400 | 1.234.567 | 4.400,50
                    + "\\d{1,3}(?:\\.\\d{3})+(?:,\\d+)?"
                    // 4400,50 | 0,75
                    + "|\\d+,\\d+"
                    // 4400 | 75
                    + "|\\d+"
                    + ")"
                    // Unidad opcional inmediatamente despues, con o sin espacio.
                    + "\\s*(?<unit>%|por ?ciento|eur(?:os)?\\b|€|dias?\\b|días?\\b|meses?\\b|mes\\b|anos?\\b|años?\\b)?",
            Pattern.CASE_INSENSITIVE);

    /**
     * Extracts every number from {@code text}, in order of appearance.
     *
     * <p>Unit resolution is deliberately conservative: a bare number with nothing attached becomes
     * {@link Unit#COUNT}, never {@code EUR}. Guessing euros would let a list marker
     * ({@code "1."}) or a section reference be compared against a monetary amount, which is how a
     * verifier starts producing noise instead of findings.
     */
    public static List<NumericFigure> extractAll(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<NumericFigure> figures = new ArrayList<>();
        Matcher m = NUMBER.matcher(text);
        while (m.find()) {
            String raw = m.group("num");
            String unitToken = m.group("unit");
            BigDecimal value;
            try {
                value = parseSpanish(raw);
            }
            catch (NumberFormatException e) {
                continue;
            }
            Unit unit = unitOf(unitToken);
            if (unit == Unit.DAYS) {
                value = toDays(value, unitToken);
            }
            figures.add(new NumericFigure(value, unit, m.group().trim()));
        }
        return List.copyOf(figures);
    }

    /**
     * Spanish convention: {@code .} groups thousands, {@code ,} is the decimal separator. Applied
     * unconditionally rather than guessed per number - guessing is how {@code 4.400} becomes 4,4.
     */
    private static BigDecimal parseSpanish(String raw) {
        return new BigDecimal(raw.replace(".", "").replace(",", "."));
    }

    private static Unit unitOf(String token) {
        if (token == null) {
            return Unit.COUNT;
        }
        String t = token.toLowerCase(Locale.ROOT).trim();
        if (t.equals("%") || t.startsWith("por")) {
            return Unit.PERCENT;
        }
        if (t.startsWith("eur") || t.equals("€")) {
            return Unit.EUR;
        }
        return Unit.DAYS;
    }

    /** Periods are normalized to days so "1 mes" and "30 días" are comparable. */
    private static BigDecimal toDays(BigDecimal value, String token) {
        String t = token.toLowerCase(Locale.ROOT).trim();
        if (t.startsWith("mes")) {
            return value.multiply(BigDecimal.valueOf(30));
        }
        if (t.startsWith("ano") || t.startsWith("año")) {
            return value.multiply(BigDecimal.valueOf(365));
        }
        return value;
    }

    /**
     * Figures worth verifying: <b>amounts and percentages only</b>.
     *
     * <p>{@link Unit#COUNT} is excluded because in practice a bare number is a list marker, a
     * section reference or a document version, and the FASE 35 analysis showed those dominate -
     * reporting them would bury real findings under formatting noise.
     *
     * <p>{@link Unit#DAYS} is excluded too, and that is a <b>correction</b> made after the first
     * FASE 36 benchmark of 255 cases measured the consequences of including it. Periods produced
     * false positives for two reasons, both of them mine:
     *
     * <ul>
     *   <li><b>Invented equivalences.</b> Normalizing "1 mes" to 30 days and "1 año" to 365 made
     *       {@code 12 meses} (360) and {@code 1 año} (365) different quantities, so a correct
     *       answer saying "12 meses" against evidence saying "un año" was reported as
     *       unverifiable. The corpus never states that a month is 30 days - I did, and the brief
     *       forbids exactly that kind of invention.</li>
     *   <li><b>Unsupported units.</b> {@code horas} was not recognised at all, so FT-221 - whose
     *       documented rule is a 48-hour deadline and whose answer reasons in days - had no way
     *       to verify.</li>
     * </ul>
     *
     * <p>The measured defect this verifier exists for was <b>monetary substitution</b> (15,7 % of
     * grounded answers), and amounts and percentages are where the arithmetic is sound: a
     * difference and a ratio are exact, with no conversion table to get wrong. Verifying periods
     * would require a calendar model the documentation does not provide, so periods are left to
     * the factual validation rather than guessed at here. Narrower and correct beats broader and
     * wrong - a verifier that abstains on accurate information is worse than the defect.
     */
    public boolean isMaterial() {
        return unit == Unit.EUR || unit == Unit.PERCENT;
    }

    @Override
    public String toString() {
        return literal.isEmpty() ? value + " " + unit : literal;
    }
}
