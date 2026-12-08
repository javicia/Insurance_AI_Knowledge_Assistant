package com.rag.springai.insuranceai.application.rag;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Insurance-line classification (FASE 36, bloque 2).
 *
 * <p>The case that drove this class into existence is
 * {@link #theTravelQuestionThatGroundedOnMotorDocumentationIsNowOutOfLine()}: in FASE 35 that
 * exact question answered {@code DOCUMENT_GROUNDED} citing six genuine motor documents, because
 * the semantic branch found real chunks about indemnities. The failure was not retrieval quality
 * and not the model - it was that nothing in the pipeline asked which insurance line was being
 * discussed.
 *
 * <p>The tests are organised around the two ways this class can be wrong, because only one of
 * them is obvious. Refusing a foreign line is the easy half. The dangerous half is refusing
 * legitimate motor questions that merely borrow another line's vocabulary, and that is what
 * {@link #luggageInsideTheCarIsLegitimateMotorBusiness()} and the generic-question cases guard.
 */
class InsuranceLineClassifierTest {

    private final InsuranceLineClassifier classifier = new InsuranceLineClassifier("auto");

    // ---------------------------------------------------------------- fuera del ramo soportado

    /** The measured FASE 35 false grounding, now a regression test. */
    @Test
    void theTravelQuestionThatGroundedOnMotorDocumentationIsNowOutOfLine() {
        var assessment = classifier.classify("Si pierdo una maleta en un vuelo, ¿me indemnizan?");

        assertTrue(assessment.outOfSupportedLine(),
                "una maleta en un vuelo no es un riesgo de automovil");
        assertTrue(assessment.foreignLines().contains("viaje"));
        assertFalse(assessment.mentionsSupportedLine());
    }

    /** The sibling case: fixed by corpus isolation too, but it must also be caught here. */
    @Test
    void theHomeQuestionThatGroundedOnATestFixtureIsAlsoOutOfLine() {
        var assessment =
                classifier.classify("¿Me cubre el seguro la rotura de una tubería en el baño de casa?");

        assertTrue(assessment.outOfSupportedLine());
        assertTrue(assessment.foreignLines().contains("hogar"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "¿Entra la fisioterapia en mi seguro de salud?",
            "¿Cuánto cuesta un seguro de vida para un fumador de 50 años?",
            "¿Me cubren la hospitalización y la cirugía?",
            "¿Quién es el beneficiario en caso de fallecimiento?",
            "¿Está cubierta la mercancía de mi local comercial?",
            "¿Cubre el veterinario de mi perro?",
            "¿Me indemnizan la cancelación de viaje si pierdo el vuelo?",
            "¿La humedad del tejado de la vivienda está cubierta?",
    })
    void questionsAboutOtherLinesAreRefused(String question) {
        assertTrue(classifier.classify(question).outOfSupportedLine(),
                "deberia salir del ramo soportado: " + question);
    }

    // ------------------------------------------------- dentro del ramo (la mitad peligrosa)

    /**
     * The brief's own example, and the reason this is not a banned-word list: luggage stolen from
     * a car boot is motor business. A classifier that refused it would have traded one defect for
     * a worse one.
     */
    @Test
    void luggageInsideTheCarIsLegitimateMotorBusiness() {
        var assessment = classifier.classify(
                "¿Cubre el robo del equipaje que llevaba en el maletero del coche?");

        assertFalse(assessment.outOfSupportedLine(),
                "nombra equipaje (viaje) pero tambien maletero y coche: es negocio de auto");
        assertTrue(assessment.foreignLines().contains("viaje"), "la deteccion si debe verse");
        assertTrue(assessment.mentionsSupportedLine(), "y el objeto de auto es lo que la rescata");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // Preguntas genericas: no nombran NINGUN objeto de riesgo. Rechazarlas por ambiguedad
            // eliminaria la mayoria de las preguntas legitimas del dataset.
            "¿Cuál es la franquicia?",
            "¿Qué plazo tengo para comunicar un siniestro?",
            "¿Qué documentación necesito para declarar un siniestro?",
            "¿Qué cubre la modalidad de terceros básico?",
            "¿Cuál es el límite por siniestro y anualidad?",
            "¿Qué exclusiones se aplican a la póliza?",
            // Preguntas de auto con vocabulario propio.
            "¿Qué cubre la garantía de lunas y cuál es su franquicia?",
            "¿Necesito la Carta Verde para circular por Turquía?",
            "Me he quedado tirado en la autovía, ¿me remolcan?",
            "¿Cubre el granizo que me ha abollado el techo del coche?",
            // Vocabulario compartido con hogar (incendio, robo) pero sujeto de auto.
            "¿Cubre la póliza el incendio del vehículo asegurado?",
            "¿Está cubierto el robo de la rueda de repuesto?",
            // Garaje y aparcamiento son lugares, y aqui son del coche.
            "¿Cubre los daños si el coche estaba en el garaje?",
    })
    void legitimateMotorAndGenericQuestionsStayInScope(String question) {
        assertFalse(classifier.classify(question).outOfSupportedLine(),
                "no deberia rechazarse: " + question);
    }

    /**
     * Generic insurance vocabulary must never, on its own, decide a line. These words appear in
     * every line and are exactly what misled the semantic branch; if they were treated as signals
     * this class would reproduce the defect it exists to fix.
     */
    @ParameterizedTest
    @ValueSource(strings = {"seguro", "cobertura", "indemnización", "siniestro", "exclusión",
            "franquicia", "prima", "póliza", "daños"})
    void genericInsuranceVocabularyIsNeverALineSignal(String word) {
        var assessment = classifier.classify("¿Qué dice la documentación sobre " + word + "?");

        assertTrue(assessment.foreignLines().isEmpty(),
                word + " no puede señalar ningun ramo: " + assessment.foreignLines());
        assertFalse(assessment.outOfSupportedLine());
    }

    // ----------------------------------------------------------------------------- bordes

    @Test
    void anEmptyOrNullQuestionIsNotRefusedForItsLine() {
        assertFalse(classifier.classify(null).outOfSupportedLine());
        assertFalse(classifier.classify("   ").outOfSupportedLine());
    }

    /** Accents are stripped before matching: omitting a tilde must not bypass the control. */
    @Test
    void theClassificationIsIndependentOfAccents() {
        assertTrue(classifier.classify("¿Cubre la hospitalizacion?").outOfSupportedLine());
        assertTrue(classifier.classify("¿Cubre la hospitalización?").outOfSupportedLine());
    }

    /**
     * The supported line is configuration, not a constant. Documenting a second line must be a
     * property change plus vocabulary, never a rewrite of the pipeline.
     */
    @Test
    void theSupportedLineIsConfigurable() {
        InsuranceLineClassifier homeCorpus = new InsuranceLineClassifier("hogar");

        assertFalse(homeCorpus.classify("¿Cubre la rotura de una tubería del baño?").outOfSupportedLine(),
                "con un corpus de hogar, una pregunta de hogar esta en su ramo");
        assertEquals("hogar", homeCorpus.supportedLine());
    }

    @Test
    void anUnknownConfiguredLineDoesNotRefuseEverything() {
        // Si alguien configura un ramo del que esta clase no conoce vocabulario, lo seguro es no
        // rechazar: un control mal configurado no debe convertirse en una negativa masiva.
        InsuranceLineClassifier unknown = new InsuranceLineClassifier("ramo-inexistente");

        assertFalse(unknown.classify("¿Cuál es la franquicia?").outOfSupportedLine());
    }
}
