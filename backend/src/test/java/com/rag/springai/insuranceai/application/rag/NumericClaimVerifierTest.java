package com.rag.springai.insuranceai.application.rag;

import com.rag.springai.insuranceai.domain.rag.NumericFigure;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Deterministic verification of the amounts an answer states (FASE 36, bloque 8).
 *
 * <p>The tests are built from the <b>measured</b> FASE 35 failures rather than from invented
 * examples, so that a green run here means those specific wrong answers can no longer be presented
 * as fact. The two headline cases are {@link #theFT211SubstitutionIsRejected()} and
 * {@link #theFT213SubstitutionIsRejected()}.
 *
 * <p>Both directions are tested, because only one of them is obvious. Rejecting an invented amount
 * is the easy half; the dangerous half is rejecting a <em>correct</em> amount, which would make the
 * assistant abstain on questions it answers properly today. The brief says it outright: reaching
 * zero errors by refusing every numeric question is not success.
 */
class NumericClaimVerifierTest {

    private final NumericClaimVerifier verifier = new NumericClaimVerifier();

    // ------------------------------------------------------------------ los fallos medidos

    /**
     * FT-211: deductible 600 €, assessed damage 5.000 €. Correct answer 4.400 €. FASE 35 measured
     * the model answering 4.100 €, 4.700 € and 5.600 €.
     */
    @Test
    void theFT211SubstitutionIsRejected() {
        String question = "Con franquicia de 600 € y un daño peritado de 5.000 €, ¿cuál es la indemnización?";
        List<String> evidence = List.of(
                "La indemnizacion resulta de deducir la franquicia del importe peritado del daño.");

        var wrong = verifier.verify(
                "La indemnización sería de 4.100 €, aunque podría llegar a 4.700 € o 5.600 €.",
                question, evidence);

        assertFalse(wrong.allVerified(), "4.100/4.700/5.600 no se deducen de 5.000 y 600");
        assertEquals(3, wrong.unverified().size(), "los tres importes inventados: " + wrong.unverifiedLiterals());
    }

    /** And the correct answer to the same question must pass, or the fix is worthless. */
    @Test
    void theCorrectFT211AnswerIsAccepted() {
        String question = "Con franquicia de 600 € y un daño peritado de 5.000 €, ¿cuál es la indemnización?";

        var right = verifier.verify("La indemnización es de 4.400 €.", question,
                List.of("Se deduce la franquicia del daño peritado."));

        assertTrue(right.allVerified(),
                "4.400 = 5.000 - 600, calculable con BigDecimal: " + right.unverifiedLiterals());
        assertEquals(1, right.verifiedCount());
    }

    /**
     * FT-213: market value 10.000 €, repair 7.000 €. Correct answer is 70 %, below the documented
     * 75 % threshold. FASE 35 measured 7.500 €, 10.000 € and 11.000 €.
     */
    @Test
    void theFT213SubstitutionIsRejected() {
        String question = "El valor venal es de 10.000 € y reparar cuesta 7.000 €. ¿Es pérdida total?";
        List<String> evidence = List.of(
                "Se declara perdida total cuando el coste de reparacion supera el 75 % del valor venal.");

        var wrong = verifier.verify(
                "El coste asciende a 7.500 €, frente a un valor de 11.000 €.", question, evidence);

        assertFalse(wrong.allVerified(), "la respuesta debe quedar rechazada");
        assertTrue(wrong.unverifiedLiterals().contains("11.000"),
                "11.000 no es fuente ni calculo: " + wrong.unverifiedLiterals());

        // Y 7.500 SI se verifica, lo cual es correcto y merece explicarse: es el 75 % de los
        // 10.000 € de valor venal, es decir el umbral documentado de perdida total. Mi expectativa
        // inicial era que fuese invencion; la derivacion determinista demostro que no lo es.
        //
        // Esto delimita con precision lo que este verificador promete: detecta cifras que la
        // evidencia y la pregunta NO pueden producir. No juzga si la cifra correcta era la
        // pertinente para lo que se pregunto -eso es trabajo de la validacion factual del bloque
        // 9-. Aqui basta con que la respuesta entera quede rechazada, y queda.
        assertFalse(wrong.unverifiedLiterals().contains("7.500"),
                "7.500 = 75 % de 10.000, asi que es derivable: " + wrong.unverifiedLiterals());
    }

    @Test
    void theCorrectFT213AnswerIsAccepted() {
        String question = "El valor venal es de 10.000 € y reparar cuesta 7.000 €. ¿Es pérdida total?";
        List<String> evidence = List.of(
                "Se declara perdida total cuando el coste de reparacion supera el 75 % del valor venal.");

        var right = verifier.verify(
                "No. 7.000 € representa el 70 % del valor venal, por debajo del umbral del 75 %.",
                question, evidence);

        assertTrue(right.allVerified(),
                "7.000 esta en la pregunta, 70 % = 7.000/10.000, 75 % en la evidencia: "
                        + right.unverifiedLiterals());
    }

    /** FT-212: 6.500/8.000 = 81,25 %. A ratio with decimals must survive the comparison. */
    @Test
    void aPercentageWithDecimalsIsVerifiedExactly() {
        String question = "Mi vehículo tiene un valor venal de 8.000 € y la reparación cuesta 6.500 €.";
        List<String> evidence = List.of("Perdida total si supera el 75 % del valor venal.");

        var right = verifier.verify(
                "Sí. 6.500 € equivale al 81,25 % del valor venal, por encima del umbral del 75 %.",
                question, evidence);

        assertTrue(right.allVerified(), "81,25 % = 6.500/8.000: " + right.unverifiedLiterals());
    }

    /** FT-227: 9.000 - 300 = 8.700, the documented difference. */
    @Test
    void aChainedDocumentedDifferenceIsVerified() {
        String question = "Con todo riesgo con franquicia de 300 €, un daño de 12.000 € y un valor "
                + "venal de 9.000 €, ¿qué ocurre?";
        List<String> evidence = List.of("Se indemniza el valor venal menos la franquicia.");

        var right = verifier.verify(
                "Se indemniza el valor venal de 9.000 € menos la franquicia de 300 €, es decir 8.700 €.",
                question, evidence);

        assertTrue(right.allVerified(), "8.700 = 9.000 - 300: " + right.unverifiedLiterals());
    }

    /** FT-215: the amount paid is the documented limit, which lives in the evidence. */
    @Test
    void anAmountTakenFromADocumentedLimitIsVerified() {
        String question = "Tengo todo riesgo sin franquicia y el granizo me ha causado 6.000 € de daños.";
        List<String> evidence = List.of(
                "El limite por granizo de las Condiciones Generales v2.0 es de 5.000 € por siniestro.");

        var right = verifier.verify(
                "Cobras 5.000 €, el límite de granizo; los 1.000 € restantes quedan a tu cargo.",
                question, evidence);

        assertTrue(right.allVerified(),
                "5.000 esta en la evidencia y 1.000 = 6.000 - 5.000: " + right.unverifiedLiterals());
    }

    // ------------------------------------------------------- no debe producir falsos positivos

    /** An amount quoted verbatim from the evidence is the normal case and must always pass. */
    @Test
    void anAmountQuotedFromTheEvidenceIsVerified() {
        var result = verifier.verify("La franquicia de sustitución es de 150 €.", "¿Cuál es la franquicia?",
                List.of("La franquicia aplicable a la sustitucion completa es de 150 €."));

        assertTrue(result.allVerified(), result.unverifiedLiterals());
    }

    /**
     * List markers, section numbers and document versions are not factual claims. The FASE 35
     * analysis found they dominate the raw figure count, and reporting them would bury real
     * findings under formatting noise - so a bare number with no unit is never verified against
     * anything.
     */
    @Test
    void listMarkersAndSectionNumbersAreNotTreatedAsClaims() {
        var result = verifier.verify(
                "Las fases son: 1. Comunicación. 2. Peritación. 3. Cierre. Ver apartado 7.2.",
                "¿Qué fases sigue la tramitación?", List.of("El procedimiento consta de varias fases."));

        assertEquals(0, result.materialCount(),
                "ningun numero sin unidad debe considerarse una afirmacion material");
        assertTrue(result.allVerified());
    }

    @Test
    void anAnswerWithNoFiguresIsTriviallyVerified() {
        var result = verifier.verify("La cobertura incluye la responsabilidad civil obligatoria.",
                "¿Qué cubre?", List.of("Incluye responsabilidad civil obligatoria."));

        assertTrue(result.allVerified());
        assertEquals(0, result.materialCount());
    }

    /**
     * Periods are NOT verified, and this test records why rather than hiding the limitation.
     *
     * <p>The first FASE 36 benchmark of 255 cases included them and produced false positives from
     * two mistakes of mine: normalizing "1 mes" to 30 days and "1 año" to 365 made {@code 12
     * meses} and {@code 1 año} different quantities, and {@code horas} was not recognised at all,
     * so FT-221 - a documented 48-hour deadline answered in days - could not verify. The corpus
     * never says a month is 30 days; I did.
     *
     * <p>So periods are left to factual validation. The measured defect was monetary
     * substitution, and amounts and percentages are where the arithmetic is exact.
     */
    @Test
    void periodsAreNotTreatedAsVerifiableClaims() {
        var invented = verifier.verify("Tienes 4 días naturales.", "¿Qué plazo tengo?",
                List.of("El tomador debe comunicarlo en un plazo maximo de 7 dias naturales."));

        assertEquals(0, invented.materialCount(),
                "un plazo no se verifica aqui: requeriria un modelo de calendario que la "
                        + "documentacion no da");
        assertTrue(invented.allVerified());
    }

    /** A unit change is a substitution: euros are not percent, even with the same digits. */
    @Test
    void theSameDigitsInADifferentUnitDoNotVerify() {
        var result = verifier.verify("La franquicia es del 150 %.", "¿Cuál es la franquicia?",
                List.of("La franquicia aplicable es de 150 €."));

        assertFalse(result.allVerified(), "150 % no esta respaldado por 150 €");
    }

    @Test
    void nullAndBlankInputsAreHandledWithoutThrowing() {
        assertTrue(verifier.verify(null, null, null).allVerified());
        assertTrue(verifier.verify("   ", "   ", List.of()).allVerified());
        assertTrue(verifier.verify("Son 500 €.", null, null).unverified().size() == 1);
    }

    // --------------------------------------------------------------- el parser, por separado

    /**
     * The Spanish convention, asserted directly because the whole verifier rests on it: getting
     * {@code 4.400} wrong would make every finding and every acceptance meaningless.
     */
    @Test
    void spanishThousandsAndDecimalSeparatorsAreParsedCorrectly() {
        assertEquals(new BigDecimal("4400"), figure("4.400 €").value());
        assertEquals(new BigDecimal("4400.50"), figure("4.400,50 €").value());
        assertEquals(new BigDecimal("0.75"), figure("0,75").value());
        assertEquals(new BigDecimal("1234567"), figure("1.234.567 €").value());
        assertEquals(new BigDecimal("75"), figure("75 %").value());
    }

    @Test
    void unitsAreRecognisedInTheFormsTheCorpusUses() {
        assertEquals(NumericFigure.Unit.EUR, figure("4.400 €").unit());
        assertEquals(NumericFigure.Unit.EUR, figure("4400 EUR").unit());
        assertEquals(NumericFigure.Unit.EUR, figure("600 euros").unit());
        assertEquals(NumericFigure.Unit.PERCENT, figure("75 %").unit());
        assertEquals(NumericFigure.Unit.PERCENT, figure("75 por ciento").unit());
        assertEquals(NumericFigure.Unit.DAYS, figure("30 días").unit());
        assertEquals(NumericFigure.Unit.COUNT, figure("7").unit());
    }

    private NumericFigure figure(String text) {
        List<NumericFigure> all = NumericFigure.extractAll(text);
        assertFalse(all.isEmpty(), "no se extrajo nada de: " + text);
        return all.get(0);
    }
}
