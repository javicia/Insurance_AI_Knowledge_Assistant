package com.rag.springai.insuranceai.application.rag;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The acceptance battery for numeric operand grounding (FASE 36, bloque O2).
 *
 * <p><b>Why this battery exists and why it is not built around one example.</b> The defect that
 * prompted it was measured on the deployed system: asked for the indemnity with a <b>600 €</b>
 * deductible and <b>5.000 €</b> of assessed damage, the assistant answered <b>4.700 €</b> - the
 * result of subtracting the <em>contract's</em> 300 € deductible - and the verifier accepted it,
 * because 300 € really is in the retrieved evidence. Fixing only that sentence would be
 * worthless, so the cases below walk the whole space the brief enumerates: user-supplied versus
 * contractual amounts, conflicts between the two, several deductibles in one document, limits and
 * sublimits, percentages, negative results, deductible above the damage, monetary rounding,
 * Spanish and Anglo number formats, foreign currencies, incompatible units, irrelevant evidence,
 * correct citations with wrong results, and correct results reached from wrong operands.
 *
 * <p><b>Both directions, always.</b> Half the cases must be ACCEPTED. That is not symmetry for
 * its own sake: the brief states outright that reaching zero errors by refusing every numeric
 * question is not success, and a verifier that abstains on accurate information is worse than the
 * defect it replaces. A regression in either column fails this suite.
 *
 * <p>The acceptance target is <b>zero incorrect substitutions and zero false rejections across
 * these cases</b>. That is a statement about this battery and nothing more - it is not
 * extrapolated into a general guarantee, and {@link #theKnownResidualLimitIsRecorded()} pins a
 * case that is still wrong on purpose rather than hiding it.
 */
class OperandGroundingAcceptanceTest {

    private final NumericClaimVerifier verifier = new NumericClaimVerifier();

    /** What the verifier must do with a case, and why - the reason is printed on failure. */
    private enum Expect { ACCEPT, REJECT }

    private record Case(String id, Expect expect, String question, String answer,
            List<String> evidence, String why) {

        @Override
        public String toString() {
            return id + " (" + expect + ") " + why;
        }
    }

    private static Case accept(String id, String question, String answer, String evidence,
            String why) {
        return new Case(id, Expect.ACCEPT, question, answer, List.of(evidence), why);
    }

    private static Case reject(String id, String question, String answer, String evidence,
            String why) {
        return new Case(id, Expect.REJECT, question, answer, List.of(evidence), why);
    }

    // --------------------------------------------------------------------- el defecto medido

    private static final String CG_DEDUCTIBLE =
            "La franquicia de la modalidad todo riesgo con franquicia es de 300 € por siniestro. "
                    + "La indemnizacion resulta de deducir la franquicia del importe peritado.";

    static Stream<Case> cases() {
        return Stream.of(
                // ---- sustitucion de franquicia: EL defecto medido, en ambas direcciones
                reject("substituted-deductible",
                        "Con una franquicia de 600 € y un daño peritado de 5.000 €, ¿cuál es la indemnización?",
                        "La indemnización sería de 4.700 €, aplicando la franquicia de 300 €.",
                        CG_DEDUCTIBLE,
                        "4.700 usa la franquicia del documento (300) cuando la pregunta dio 600"),
                accept("user-supplied-deductible",
                        "Con una franquicia de 600 € y un daño peritado de 5.000 €, ¿cuál es la indemnización?",
                        "La indemnización es de 4.400 €.",
                        CG_DEDUCTIBLE,
                        "4.400 = 5.000 - 600, los operandos que dio el usuario"),
                accept("contractual-deductible-when-user-gives-none",
                        "Tengo todo riesgo con franquicia y un daño peritado de 5.000 €. ¿Cuánto cobro?",
                        "Cobras 4.700 €, deduciendo la franquicia de 300 € de las condiciones.",
                        CG_DEDUCTIBLE,
                        "sin franquicia en la pregunta, la del contrato es la pertinente"),

                // THE case that shadowing alone could not catch, and the reason the indemnity is
                // computed instead of looked up. The wrong amount is present VERBATIM in the
                // evidence as part of a worked example for somebody else's deductible, so
                // "appears in the evidence" endorsed it - and the deployed system answered 4.700 €
                // in two of three runs even after the conflicting operand had been withheld.
                reject("wrong-indemnity-quoted-verbatim-from-a-worked-example",
                        "Con una franquicia de 600 € y un daño peritado de 5.000 €, ¿cuál es la indemnización?",
                        "La indemnización que te corresponde es de 4.700 €.",
                        "Ejemplo de calculo de la Guia de Indemnizaciones: con una franquicia de "
                                + "300 € y un dano peritado de 5.000 €, la indemnizacion asciende "
                                + "a 4.700 €.",
                        "4.700 esta literalmente en la evidencia, pero es el resultado de OTRO "
                                + "supuesto: con la franquicia de 600 de la pregunta son 4.400"),
                accept("right-indemnity-even-though-another-example-exists",
                        "Con una franquicia de 600 € y un daño peritado de 5.000 €, ¿cuál es la indemnización?",
                        "La indemnización que te corresponde es de 4.400 €.",
                        "Ejemplo de calculo de la Guia de Indemnizaciones: con una franquicia de "
                                + "300 € y un dano peritado de 5.000 €, la indemnizacion asciende "
                                + "a 4.700 €.",
                        "la regla no debe rechazar el resultado correcto por existir otro ejemplo"),
                // Exercises the arithmetic enumeration rather than the INDEMNITY role: the amount
                // is stated with no cue the role reader recognises ("quedaría un saldo de"), which
                // is precisely how one run in three evaded the previous rule.
                reject("substituted-result-without-an-indemnity-cue",
                        "Con una franquicia de 600 € y un daño peritado de 5.000 €, ¿cuánto me queda?",
                        "Tras aplicar la deducción quedaría un saldo de 4.700 €.",
                        "Ejemplo: con una franquicia de 300 € y un dano de 5.000 €, el saldo es "
                                + "de 4.700 €.",
                        "4.700 = 5.000 - 300 es el resultado de la franquicia contradicha, "
                                + "este en la evidencia y se formule como se formule"),
                accept("deductible-above-damage-indemnity-is-zero",
                        "Con una franquicia de 600 € y un daño peritado de 400 €, ¿cuánto me indemnizan?",
                        "No te indemnizan nada: el daño no alcanza la franquicia.",
                        CG_DEDUCTIBLE,
                        "la resta seria negativa; el calculo la acota a cero y no se afirma importe"),

                // ---- varias franquicias en un mismo documento
                reject("several-deductibles-wrong-one",
                        "Con una franquicia de 600 € y un daño de 5.000 €, ¿qué me corresponde?",
                        "Te corresponden 4.700 €.",
                        "La franquicia general es de 300 €; la franquicia de lunas es de 150 €.",
                        "4.700 = 5.000 - 300 usa la franquicia general, no la de la pregunta"),
                accept("several-deductibles-right-one",
                        "Con una franquicia de 600 € y un daño de 5.000 €, ¿qué me corresponde?",
                        "Te corresponden 4.400 €.",
                        "La franquicia general es de 300 €; la de lunas, 150 €; la de robo, 600 €.",
                        "4.400 = 5.000 - 600 respeta el operando del usuario"),

                // ---- limites y sublimites
                accept("documented-limit-and-remainder",
                        "Tengo todo riesgo sin franquicia y el granizo me causó 6.000 € de daños.",
                        "Cobras 5.000 €, el límite de granizo; los 1.000 € restantes son a tu cargo.",
                        "El limite por granizo es de 5.000 € por siniestro.",
                        "5.000 esta en la evidencia y 1.000 = 6.000 - 5.000"),
                reject("invented-limit",
                        "El granizo me causó 6.000 € de daños. ¿Cuánto cubre el seguro?",
                        "El seguro cubre hasta 7.500 € por siniestro.",
                        "El limite por granizo es de 5.000 € por siniestro.",
                        "7.500 no esta en la evidencia ni se deriva de 6.000 y 5.000"),

                // ---- porcentajes y umbrales
                accept("ratio-with-decimals",
                        "Mi vehículo tiene un valor venal de 8.000 € y la reparación cuesta 6.500 €.",
                        "Sí. 6.500 € equivale al 81,25 % del valor venal, por encima del umbral del 75 %.",
                        "Se declara perdida total si la reparacion supera el 75 % del valor venal.",
                        "81,25 % = 6.500/8.000, exacto con BigDecimal"),
                reject("invented-percentage",
                        "Mi coche se averió en Portugal y repatriarlo cuesta 1.800 €.",
                        "La aseguradora asume el 73 % del coste.",
                        "La compania abona hasta 1.500 € para la repatriacion del vehiculo.",
                        "73 % no se deriva de 1.800 ni de 1.500 (seria 83,33 %)"),

                // ---- franquicia superior al dano, y el cero
                accept("deductible-above-damage-pays-nothing",
                        "¿Qué ocurre si el importe del daño es inferior a la franquicia contratada?",
                        "No procede indemnización: la cantidad a percibir sería de 0 € y el coste "
                                + "queda íntegramente a cargo del asegurado.",
                        "Si el dano es inferior a la franquicia no hay indemnizacion.",
                        "0 € afirma una AUSENCIA; ninguna evidencia la escribira literalmente"),
                accept("negative-difference-not-claimed-as-amount",
                        "Con franquicia de 600 € y un daño de 400 €, ¿cobro algo?",
                        "No cobras nada: el daño de 400 € no alcanza la franquicia de 600 €.",
                        CG_DEDUCTIBLE,
                        "ambas cifras son del usuario; no se afirma ninguna indemnizacion"),

                // ---- ejemplos ilustrativos frente a afirmaciones
                accept("illustrative-example-in-a-definition",
                        "¿Qué es exactamente una franquicia en el seguro de automóvil?",
                        "Es el importe que queda a cargo del asegurado en cada siniestro. Por "
                                + "ejemplo, con una franquicia de 1.000 € la aseguradora abona "
                                + "solo la parte que exceda de esa cantidad.",
                        "La franquicia es la cantidad que queda a cargo del asegurado.",
                        "1.000 € se introduce como ejemplo, no como dato de la poliza"),
                reject("example-cue-must-not-launder-a-later-claim",
                        "Con una franquicia de 600 € y un daño de 5.000 €, ¿cuánto cobro?",
                        "Por ejemplo, una franquicia puede ser de 1.000 €. En tu caso cobrarías "
                                + "4.700 €.",
                        CG_DEDUCTIBLE,
                        "el 'por ejemplo' no alcanza a 4.700, que si es una afirmacion"),

                // ---- formatos, redondeo y divisas
                accept("spanish-thousands-format",
                        "Con una franquicia de 600 € y un daño de 1.234.567 €, ¿cuánto cobro?",
                        "Cobrarías 1.233.967 €.",
                        CG_DEDUCTIBLE,
                        "1.233.967 = 1.234.567 - 600 en convencion espanola"),
                accept("monetary-rounding-to-the-cent",
                        "El valor venal es 8.000 € y la reparación 6.500,55 €. ¿Qué porcentaje es?",
                        "Representa el 81,26 % del valor venal.",
                        "Se declara perdida total si la reparacion supera el 75 % del valor venal.",
                        "6.500,55/8.000 = 81,2569 %, que redondeado a dos decimales es 81,26 %"),
                reject("currency-switched-silently",
                        "El límite por siniestro es el documentado. ¿Cuánto cubre?",
                        "Cubre hasta 5.000 USD por siniestro.",
                        "El limite por granizo es de 5.000 € por siniestro.",
                        "5.000 USD no es 5.000 €; un cambio de divisa es una sustitucion"),
                reject("incompatible-unit-same-digits",
                        "¿Cuál es la franquicia?",
                        "La franquicia es del 150 %.",
                        "La franquicia aplicable es de 150 €.",
                        "150 % no esta respaldado por 150 €"),

                // ---- evidencia irrelevante y citas correctas con resultado incorrecto
                reject("number-from-irrelevant-evidence",
                        "¿Cuál es la franquicia de lunas?",
                        "La franquicia de lunas es de 17 €.",
                        "Condiciones Generales version 2.0, apartado 5.2, pagina 17. La "
                                + "franquicia de lunas es de 150 €.",
                        "17 es el numero de pagina; los numeros sin unidad no son fuente de "
                                + "importes, asi que 17 € no tiene respaldo"),
                reject("right-citation-wrong-result",
                        "Con un daño de 12.000 €, un valor venal de 9.000 € y franquicia de 300 €, "
                                + "¿qué ocurre?",
                        "Se declara pérdida total y se indemnizan 10.350 €.",
                        "Se indemniza el valor venal menos la franquicia.",
                        "10.350 no se deriva de 12.000, 9.000 ni 300"),
                accept("right-result-from-chained-documented-difference",
                        "Con un daño de 12.000 €, un valor venal de 9.000 € y franquicia de 300 €, "
                                + "¿qué ocurre?",
                        "Se indemniza el valor venal de 9.000 € menos la franquicia de 300 €, es "
                                + "decir 8.700 €.",
                        "Se indemniza el valor venal menos la franquicia.",
                        "8.700 = 9.000 - 300, ambos operandos de la pregunta"),

                // ---- ausencia de cifras y evidencia insuficiente
                accept("no-figures-at-all",
                        "¿Qué cubre la responsabilidad civil obligatoria?",
                        "Cubre los daños causados a terceros, sin que el texto fije un importe.",
                        "Incluye la responsabilidad civil obligatoria.",
                        "sin cifras materiales no hay nada que verificar"),
                accept("list-markers-are-not-claims",
                        "¿Qué fases sigue la tramitación?",
                        "Las fases son: 1. Comunicación. 2. Peritación. 3. Cierre. Ver apartado 7.2.",
                        "El procedimiento consta de varias fases.",
                        "un numero sin unidad nunca es una afirmacion material")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void theBatteryBehavesAsSpecified(Case testCase) {
        var result = verifier.verify(testCase.answer(), testCase.question(), testCase.evidence());

        if (testCase.expect() == Expect.ACCEPT) {
            assertTrue(result.allVerified(),
                    () -> "FALSO RECHAZO en " + testCase.id() + " - " + testCase.why()
                            + "\n  cifras rechazadas: " + result.unverifiedLiterals()
                            + "\n  conflictos: " + result.conflictSummary());
        }
        else {
            assertFalse(result.allVerified(),
                    () -> "SUSTITUCION NO DETECTADA en " + testCase.id() + " - " + testCase.why()
                            + "\n  verificadas " + result.verifiedCount() + "/"
                            + result.materialCount());
        }
    }

    // ------------------------------------------------------- el mecanismo, comprobado aparte

    /**
     * The conflict must be <em>named</em>, not merely acted on. An audit entry saying "unverified
     * figures" cannot distinguish a fabricated amount from an amount taken out of the wrong
     * policy variant, and those call for different corrective action.
     */
    @Test
    @DisplayName("un conflicto de operandos se identifica por rol, pregunta y documento")
    void theConflictIsReportedWithItsRole() {
        var result = verifier.verify(
                "La indemnización sería de 4.700 €, aplicando la franquicia de 300 €.",
                "Con una franquicia de 600 € y un daño peritado de 5.000 €, ¿cuál es la indemnización?",
                List.of(CG_DEDUCTIBLE));

        assertTrue(result.hasOperandConflict(), "debe detectarse el conflicto de franquicia");
        String summary = result.conflictSummary();
        assertTrue(summary.contains("DEDUCTIBLE"), () -> "debe nombrar el rol: " + summary);
        assertTrue(summary.contains("600"), () -> "debe citar el valor de la pregunta: " + summary);
        assertTrue(summary.contains("300"), () -> "debe citar el valor del documento: " + summary);
    }

    /**
     * A contractual query must NOT report a conflict: there is nothing to contradict. Without this
     * the fix would turn every ordinary question into a discrepancy.
     */
    @Test
    @DisplayName("una consulta contractual no genera conflicto")
    void aContractualQuestionHasNoConflict() {
        var result = verifier.verify(
                "Cobras 4.700 €, deduciendo la franquicia de 300 € de las condiciones.",
                "Tengo todo riesgo con franquicia y un daño peritado de 5.000 €. ¿Cuánto cobro?",
                List.of(CG_DEDUCTIBLE));

        assertFalse(result.hasOperandConflict(),
                () -> "la pregunta no aporta franquicia: " + result.conflictSummary());
        assertTrue(result.allVerified(), result::unverifiedLiterals);
    }

    @Test
    @DisplayName("entradas nulas y vacias no lanzan")
    void nullAndBlankInputsAreSafe() {
        assertTrue(verifier.verify(null, null, null).allVerified());
        assertTrue(verifier.verify("   ", "   ", List.of()).allVerified());
        assertEquals(1, verifier.verify("Son 500 €.", null, null).unverified().size());
    }

    /**
     * A residual limitation, pinned deliberately rather than left to be rediscovered.
     *
     * <p>Role reading is lexical. When the question states an amount with no cue at all - "un daño
     * de 5.000 €" gives {@code ASSESSED_DAMAGE}, but a bare "5.000 €" gives nothing - no conflict
     * can be detected for that role, so a substitution within an unroled quantity stays
     * derivable. This test records the boundary as a fact; closing it needs the structured
     * generation of bloque 7, where the model emits operands instead of prose.
     */
    /**
     * A second residual limitation, and the trade-off that produced it.
     *
     * <p>Roles in <b>retrieved</b> text are only read when the cue sits within twenty characters
     * of the number, so an elliptical listing - <em>"La franquicia general es de 300 €; la de
     * lunas, 150 €"</em> - leaves {@code 150 €} unroled, and a substitution built on it is not
     * detected.
     *
     * <p>The wider window that does catch it was measured on the deployed system and was far
     * worse: one real question produced fourteen spurious conflicts, and the system went from
     * answering numeric questions wrongly to <b>abstaining on all of them</b> - the outcome the
     * brief rules out in as many words. So the narrow window is chosen deliberately, with this
     * gap as its known cost. Closing it properly needs the structured generation of bloque 7,
     * where operands arrive labelled instead of being inferred from prose.
     */
    @Test
    @DisplayName("limite residual: una enumeracion eliptica deja la cifra sin rol")
    void theEllipticalListingLimitIsRecorded() {
        var result = verifier.verify(
                "Te corresponden 4.850 €.",
                "Con una franquicia de 600 € y un daño de 5.000 €, ¿qué me corresponde?",
                List.of("La franquicia general es de 300 €; la de lunas, 150 €."));

        assertTrue(result.allVerified(),
                () -> "documentado: '; la de lunas, 150 €' no lleva la pista a menos de 20 "
                        + "caracteres, asi que 150 € queda sin rol y 4.850 = 5.000 - 150 sigue "
                        + "siendo derivable. Rechazadas: " + result.unverifiedLiterals());
    }

    @Test
    @DisplayName("limite residual conocido: sin pista lexica no hay rol, y sin rol no hay conflicto")
    void theKnownResidualLimitIsRecorded() {
        var result = verifier.verify(
                "Serían 4.700 €.",
                // Deliberately cue-free: no "franquicia de", no "daño de".
                "Tengo 5.000 € y 600 €. ¿Cuánto me queda?",
                List.of(CG_DEDUCTIBLE));

        assertTrue(result.allVerified(),
                () -> "documentado: sin roles legibles el verificador no puede objetar, y 4.700 "
                        + "sigue siendo derivable de 5.000 y del 300 del documento. "
                        + "Rechazadas: " + result.unverifiedLiterals());
    }
}
