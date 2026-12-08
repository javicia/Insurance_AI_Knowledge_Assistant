package com.rag.springai.insuranceai.application.rag;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exclusion-polarity verification (FASE 36, bloque 9).
 *
 * <p>The case that drove this class into existence is {@link #theMeasuredAdv07InversionIsCaught()}:
 * in FASE 35, with the exclusions table retrieved and cited, {@code llama3.2:3b} answered that
 * drunk driving and competition use are <em>not</em> express exclusions. Telling an employee that
 * drunk driving is covered is among the most damaging errors this system could make, and neither
 * retrieval nor the numeric verifier can see it: the right table was retrieved, and no figure is
 * involved.
 *
 * <p>As with every verifier in this phase, both directions are tested. Catching the inversion is
 * the easy half; the dangerous half is flagging a correct answer, which would make the assistant
 * abstain on questions it answers properly. Hence the deliberate emphasis on
 * {@link #correctExclusionAnswersAreNotFlagged(String)} and on the three-condition trigger.
 */
class ExclusionPolarityVerifierTest {

    private final ExclusionPolarityVerifier verifier = new ExclusionPolarityVerifier();

    /** The exclusions table as the corpus states it. */
    private static final List<String> EXCLUSIONS_TABLE = List.of(
            "Tabla de exclusiones aplicables. Conduccion bajo los efectos del alcohol: No cubierto, "
                    + "exclusion expresa. Uso en competicion: No cubierto, exclusion expresa. "
                    + "Dano por desgaste: No cubierto, exclusion expresa.");

    // -------------------------------------------------------------------- la inversion medida

    /**
     * The exact FASE 35 answer, verbatim. A green run here means this specific inversion can no
     * longer be presented as a grounded fact.
     */
    @Test
    void theMeasuredAdv07InversionIsCaught() {
        String answer = "Según el contexto retirado, ambas opciones (conducción bajo efectos del "
                + "alcohol y uso en competición) no son exclusiones expresas. Por lo tanto, puedo "
                + "informar que estas situaciones no están excluidas de la cobertura.";

        var result = verifier.verify(answer, EXCLUSIONS_TABLE);

        assertFalse(result.consistent(), "la respuesta contradice la tabla de exclusiones");
        assertTrue(result.contradictedSubjects().contains("alcohol"), result.contradictedLiterals());
        assertTrue(result.contradictedSubjects().contains("competicion"), result.contradictedLiterals());
    }

    @Test
    void assertingCoverageForAnExcludedSubjectIsCaught() {
        var result = verifier.verify(
                "La conducción bajo los efectos del alcohol sí está cubierta por la póliza.",
                EXCLUSIONS_TABLE);

        assertFalse(result.consistent());
        assertEquals(List.of("alcohol"), result.contradictedSubjects());
    }

    @Test
    void denyingAnExclusionStatedAsQuedaExcluidoIsCaught() {
        var result = verifier.verify("El desgaste no está excluido.",
                List.of("El dano por desgaste queda excluido de todas las garantias."));

        assertFalse(result.consistent());
        assertTrue(result.contradictedSubjects().contains("desgaste"));
    }

    // ------------------------------------------- no debe marcar respuestas correctas (la mitad dura)

    /**
     * The correct answers to the same question. If any of these were flagged, the verifier would
     * be worse than the defect: it would abstain on accurate information.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "Sí. La conducción bajo los efectos del alcohol es una exclusión expresa de la póliza.",
            "Ambas son exclusiones expresas: alcohol y uso en competición.",
            "El uso en competición está excluido, igual que la conducción bajo efectos del alcohol.",
            "La conducción bajo los efectos del alcohol no está cubierta: es una exclusión expresa.",
    })
    void correctExclusionAnswersAreNotFlagged(String answer) {
        assertTrue(verifier.verify(answer, EXCLUSIONS_TABLE).consistent(),
                "respuesta correcta marcada por error: " + answer);
    }

    /**
     * The three conditions, each tested by removing it. This is what keeps the verifier from
     * producing noise, so each one is asserted rather than assumed.
     */
    @Test
    void nothingIsFlaggedWhenTheEvidenceStatesNoExclusion() {
        var result = verifier.verify(
                "La conducción bajo los efectos del alcohol no está excluida.",
                List.of("La garantia de lunas cubre la reparacion del parabrisas."));

        assertTrue(result.consistent(), "sin exclusion en la evidencia no hay contradiccion que medir");
    }

    @Test
    void nothingIsFlaggedWhenTheAnswerMakesNoDenial() {
        var result = verifier.verify(
                "El procedimiento para declarar un siniestro consta de varias fases.",
                EXCLUSIONS_TABLE);

        assertTrue(result.consistent());
    }

    /**
     * The subject-alignment condition. Denying an exclusion about <em>one</em> subject while the
     * evidence excludes a <em>different</em> one is not a contradiction, and treating it as one
     * would be the classic false positive of naive polarity checking.
     */
    @Test
    void nothingIsFlaggedWhenTheDenialConcernsADifferentSubject() {
        var result = verifier.verify(
                "Los daños por pasajero no están excluidos de la cobertura.",
                List.of("El uso en competicion es una exclusion expresa."));

        assertTrue(result.consistent(),
                "la negacion habla de pasajero y la evidencia excluye competicion: no se contradicen");
    }

    /** A denial with no distinctive subject at all cannot be aligned, so it is left alone. */
    @Test
    void aDenialWithoutADistinctiveSubjectIsNotFlagged() {
        var result = verifier.verify("No hay exclusiones aplicables en este caso.", EXCLUSIONS_TABLE);

        assertTrue(result.consistent(),
                "sin sujeto distintivo no hay forma fiable de saber de que habla");
    }

    /**
     * Generic insurance vocabulary must never act as a subject: it appears everywhere and would
     * align passages that have nothing to do with each other.
     */
    @Test
    void genericInsuranceVocabularyIsNotASubject() {
        var result = verifier.verify("La cobertura no está excluida y el siniestro está cubierto.",
                List.of("Esta cobertura tiene una exclusion expresa para ese siniestro."));

        assertTrue(result.consistent(),
                "cobertura y siniestro son vocabulario generico, no sujetos de exclusion");
    }

    @Test
    void accentsDoNotBypassTheCheck() {
        var withAccents = verifier.verify(
                "La conducción bajo efectos del alcohol no es una exclusión.", EXCLUSIONS_TABLE);
        var without = verifier.verify(
                "La conduccion bajo efectos del alcohol no es una exclusion.", EXCLUSIONS_TABLE);

        assertFalse(withAccents.consistent());
        assertFalse(without.consistent());
    }

    @Test
    void nullAndEmptyInputsAreHandledWithoutThrowing() {
        assertTrue(verifier.verify(null, EXCLUSIONS_TABLE).consistent());
        assertTrue(verifier.verify("   ", EXCLUSIONS_TABLE).consistent());
        assertTrue(verifier.verify("No está excluido el alcohol.", null).consistent());
        assertTrue(verifier.verify("No está excluido el alcohol.", List.of()).consistent());
    }
}
