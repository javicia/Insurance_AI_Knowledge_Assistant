package com.rag.springai.insuranceai.application.rag;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Decides whether a question belongs to the insurance line this corpus documents
 * (FASE 36, bloque 2).
 *
 * <p><b>The defect this closes, measured.</b> The FASE 35 anti-overfitting battery asked
 * <em>"Si pierdo una maleta en un vuelo, ¿me indemnizan?"</em> and got
 * {@code DOCUMENT_GROUNDED} with six citations - all of them legitimate Spanish motor-insurance
 * documents ({@code Preguntas Frecuentes}, {@code Guia Indemnizaciones},
 * {@code Accidentes Y Danos Propios}). The retrieval diagnostics showed the semantic branch
 * supplied the evidence ({@code semanticCandidates=1}): bge-m3 placed a travel question close
 * enough to chunks about indemnities and claims to clear the 0,65 threshold.
 *
 * <p>Isolating the eleven test fixtures (bloque 3) fixed the sibling case - the home-insurance
 * one, which was being supported by a fixture - but it could not fix this one, because here the
 * evidence is genuine motor documentation being applied to a question about another line. No
 * threshold can separate these: the chunks really are about indemnities, and the question really
 * does ask about an indemnity. What differs is the <b>risk object</b>: a suitcase on a flight is
 * not a motor risk.
 *
 * <p><b>Why this is not the existing {@link QueryScopeClassifier}.</b> That class answers "what
 * does the user want" - documentation, a record lookup, a transaction, a credential. This one
 * answers "which insurance line is being asked about". A travel question and a motor question can
 * share an identical intent, and a transactional request can concern any line; collapsing the two
 * would make both harder to reason about. They are deliberately separate responsibilities.
 *
 * <p><b>Why this is not a list of banned words.</b> The brief warns against exactly that, with the
 * right example: a question about luggage <em>inside a vehicle</em> is legitimate motor business.
 * So the rule is not "mentions luggage → refuse". It is:
 *
 * <blockquote>out of line ⟺ the question names a risk object belonging to another line
 * <b>and</b> names no risk object of the supported line</blockquote>
 *
 * which keeps <em>"¿cubre el robo del equipaje que llevaba en el maletero del coche?"</em> in
 * scope, because it names {@code maletero} and {@code coche}. A question that names no risk
 * object at all - <em>"¿cuál es la franquicia?"</em> - is also in scope: ambiguity is not grounds
 * for refusal, and most legitimate questions are phrased generically.
 *
 * <p><b>Extensible to new lines.</b> The supported line is configuration
 * ({@code insurance-ai.rag.corpus.insurance-line}), matching the {@code product} metadata the
 * curated corpus already carries. Documenting a second line means adding its vocabulary and
 * changing that property, not rewriting the pipeline.
 */
public class InsuranceLineClassifier {

    /**
     * Configured value meaning "this corpus documents every line, so never refuse for line"
     * (FASE 36, bloque 2).
     *
     * <p>Not a convenience and not a way of silencing the check. It exists because a corpus can
     * legitimately be multi-line, and the built-in evaluation dataset is exactly that: English,
     * and deliberately spanning home, travel, pet, marine, life, cyber and legal insurance,
     * because its purpose is to exercise the refusal paths. For that corpus, "out of line" is not
     * a meaningful verdict - every line is in scope - so refusing by line would be the wrong
     * answer, not a stricter one.
     *
     * <p>How this was found: {@code EvaluationIntegrationTest} began failing with a grounding rate
     * of 67/68 and <em>no abstention in the logs</em>, which ruled out the verifiers of bloques 8
     * and 9 and pointed here. The production corpus is motor-only, so the default stays
     * {@code auto}.
     */
    public static final String ANY_LINE = "any";

    /**
     * Risk objects that <em>define</em> each line. Deliberately concrete nouns - the thing
     * insured, the place, the event - and never generic insurance vocabulary. Words like
     * {@code seguro}, {@code cobertura}, {@code indemnizacion}, {@code siniestro} or
     * {@code exclusion} appear in every line and are precisely what misled the semantic branch;
     * including them here would make this class reproduce the defect it exists to fix.
     *
     * <p>Accent-free because {@link #normalize} strips diacritics: a control that can be bypassed
     * by omitting a tilde is not a control.
     */
    private static final Map<String, Pattern> FOREIGN_LINE_OBJECTS = Map.of(
            "hogar", Pattern.compile("\\b(vivienda|inmueble|piso|chalet|tuberia|canaleria|grifo|"
                    + "bano|cocina|salon|dormitorio|tejado|fachada|mobiliario|electrodomestico|"
                    + "ajuar|continente|contenido del hogar|inquilino|casero|comunidad de "
                    + "propietarios|humedad|gotera)\\b"),
            "viaje", Pattern.compile("\\b(vuelo|avion|aeropuerto|aerolinea|equipaje|maleta|"
                    + "pernoctacion|hotel|crucero|viaje al extranjero|repatriacion|"
                    + "cancelacion de viaje|billete de avion)\\b"),
            "salud", Pattern.compile("\\b(fisioterapia|hospitalizacion|consulta medica|"
                    + "especialista medico|dentista|odontologia|cirugia|farmacia|receta|"
                    + "cuadro medico|rehabilitacion|psicologo|pediatra)\\b"),
            "vida", Pattern.compile("\\b(fallecimiento|defuncion|beneficiario|capital asegurado "
                    + "por muerte|invalidez permanente absoluta|seguro de vida|testamento|"
                    + "herederos)\\b"),
            "comercio", Pattern.compile("\\b(local comercial|negocio|mercancia|escaparate|"
                    + "lucro cesante|almacen|establecimiento|stock)\\b"),
            "mascotas", Pattern.compile("\\b(mascota|perro|gato|veterinario|animal de compania)\\b"));

    /**
     * Risk objects of the motor line. Their presence is what rescues a question that also names a
     * foreign object, so this list has to be generous about the ways an employee refers to a
     * vehicle and its parts.
     */
    private static final Map<String, Pattern> SUPPORTED_LINE_OBJECTS = Map.of(
            "auto", Pattern.compile("\\b(vehiculo|coche|automovil|turismo|furgoneta|moto|"
                    + "motocicleta|ciclomotor|matricula|parabrisas|luna|lunas|luneta|ventanilla|"
                    + "maletero|capo|neumatico|rueda|bateria del coche|retrovisor|chapa|"
                    + "carroceria|conductor|conduccion|circulacion|carretera|autovia|autopista|"
                    + "aparcamiento|garaje|taller|grua|remolque|remolcado|carnet|permiso de "
                    + "conducir|carta verde|itv|kilometraje|airbag|motor del vehiculo|"
                    + "vehiculo de sustitucion|colision|alcoholemia|puntos del carnet)\\b"));

    private final String supportedLine;

    /**
     * {@code supportedLine} llega como valor plano, no por {@code @Value}: esta clase es capa de
     * aplicacion y la regla de ArchUnit `applicationMustNotDependOnFrameworkBehaviour` lo prohibe
     * -y con razon, porque fue el hueco por el que `SecurityContextHolder` vivio varias fases-.
     * Quien lee la propiedad es {@code InsuranceLineConfiguration}, en infraestructura, que es
     * donde corresponde cablear. La regla detecto este mismo error al anadir esta clase.
     */
    public InsuranceLineClassifier(String supportedLine) {
        this.supportedLine = supportedLine == null ? "auto" : supportedLine.toLowerCase(Locale.ROOT);
    }

    /**
     * The outcome of classifying a question's insurance line. {@code foreignLines} is reported so
     * the audit trail and the metrics can say <em>which</em> line was detected without having to
     * re-derive it, and without logging the question itself.
     */
    public record LineAssessment(boolean withinSupportedLine, Set<String> foreignLines,
            boolean mentionsSupportedLine) {

        /** Whether the question must be refused for belonging to a line this corpus does not document. */
        public boolean outOfSupportedLine() {
            return !withinSupportedLine;
        }
    }

    /**
     * Classifies {@code question}. Never throws and never returns {@code null}; an unclassifiable
     * or generic question is reported as within the supported line, because refusing on ambiguity
     * would reject most legitimate questions.
     */
    public LineAssessment classify(String question) {
        if (question == null || question.isBlank()) {
            return new LineAssessment(true, Set.of(), false);
        }
        if (ANY_LINE.equals(supportedLine)) {
            // Corpus multi-ramo: la pregunta no puede estar "fuera de ramo".
            return new LineAssessment(true, Set.of(), true);
        }
        String q = normalize(question);

        Pattern supported = SUPPORTED_LINE_OBJECTS.get(supportedLine);
        boolean mentionsSupported = supported != null && supported.matcher(q).find();

        Set<String> foreign = FOREIGN_LINE_OBJECTS.entrySet().stream()
                .filter(e -> !e.getKey().equals(supportedLine))
                .filter(e -> e.getValue().matcher(q).find())
                .map(Map.Entry::getKey)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());

        // La regla completa, y el orden importa: un objeto de riesgo del ramo soportado RESCATA la
        // pregunta. "¿Cubre el robo del equipaje que llevaba en el maletero del coche?" nombra
        // `equipaje` (viaje) pero tambien `maletero` y `coche`, y es negocio legitimo de auto.
        boolean withinLine = foreign.isEmpty() || mentionsSupported;
        return new LineAssessment(withinLine, foreign, mentionsSupported);
    }

    /** Lines this classifier knows how to recognise, for documentation and diagnostics. */
    public List<String> knownLines() {
        return FOREIGN_LINE_OBJECTS.keySet().stream().sorted().toList();
    }

    public String supportedLine() {
        return supportedLine;
    }

    private static String normalize(String question) {
        String decomposed = Normalizer.normalize(question.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return decomposed.replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
    }
}
