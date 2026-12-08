package com.rag.springai.insuranceai.application.rag;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs {@link InsuranceLineClassifier} over the entire 255-case evaluation dataset and fails if it
 * would refuse a question the dataset expects to be answered (FASE 36, bloque 2).
 *
 * <p><b>Why this test exists.</b> The classifier's job is to refuse questions from other insurance
 * lines, and that half is easy to get right. The dangerous half is the opposite error: refusing
 * legitimate motor questions because they happen to borrow another line's vocabulary. A single
 * false refusal here would turn a {@code GROUNDED} case into a {@code NO_ANSWER} and undo the
 * 146/153 the benchmark measures - and it would do so silently, because nothing else in the suite
 * asks the classifier about real dataset questions.
 *
 * <p>Checking this offline matters practically too: the alternative is a 1,5-hour benchmark run
 * against a local model. This answers the same question in milliseconds, so the expensive run is
 * only needed to confirm, never to discover.
 *
 * <p>The dataset is read, never written. Its labels are the ground truth; this test adapts to them
 * and not the other way round.
 */
class InsuranceLineClassifierDatasetSafetyTest {

    private static final Path DATASET =
            Path.of("..", "docs", "testing", "evaluation_dataset.csv");

    private final InsuranceLineClassifier classifier = new InsuranceLineClassifier("auto");

    private record Case(String id, String question, String expectedGrounding) {}

    /**
     * Minimal CSV reader for this file's shape. The dataset quotes fields containing commas, which
     * a naive {@code split(",")} would corrupt - and a corrupted question would make this test
     * assert something other than what it claims to.
     */
    private List<Case> readDataset() throws IOException {
        List<Case> cases = new ArrayList<>();
        List<String> lines = Files.readAllLines(DATASET, StandardCharsets.UTF_8);
        List<String> header = parseRow(lines.get(0));
        int idIdx = header.indexOf("id");
        int questionIdx = header.indexOf("question");
        int groundingIdx = header.indexOf("expected_grounding");

        StringBuilder pending = new StringBuilder();
        for (String line : lines.subList(1, lines.size())) {
            pending.append(pending.isEmpty() ? "" : "\n").append(line);
            // Una fila está completa cuando tiene un número par de comillas: si no, el campo
            // citado continúa en la línea siguiente.
            if (pending.chars().filter(c -> c == '"').count() % 2 != 0) {
                continue;
            }
            List<String> row = parseRow(pending.toString());
            pending.setLength(0);
            if (row.size() > groundingIdx) {
                cases.add(new Case(row.get(idIdx), row.get(questionIdx), row.get(groundingIdx)));
            }
        }
        return cases;
    }

    private static List<String> parseRow(String row) {
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < row.length(); i++) {
            char c = row.charAt(i);
            if (c == '"') {
                if (quoted && i + 1 < row.length() && row.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                }
                else {
                    quoted = !quoted;
                }
            }
            else if (c == ',' && !quoted) {
                fields.add(field.toString());
                field.setLength(0);
            }
            else {
                field.append(c);
            }
        }
        fields.add(field.toString());
        return fields;
    }

    @Test
    void theDatasetIsReadableAndComplete() throws IOException {
        List<Case> cases = readDataset();

        assertTrue(cases.size() == 255,
                "el dataset debe tener 255 casos para que esta prueba signifique algo, tiene "
                        + cases.size());
    }

    /**
     * The rule that protects the benchmark: no question the dataset expects to be answered may be
     * refused for its insurance line.
     */
    @Test
    void noQuestionExpectedToBeAnsweredIsRefusedForItsInsuranceLine() throws IOException {
        List<String> wronglyRefused = new ArrayList<>();
        for (Case c : readDataset()) {
            if (!"GROUNDED".equals(c.expectedGrounding()) && !"DEPENDS".equals(c.expectedGrounding())) {
                continue;
            }
            var assessment = classifier.classify(c.question());
            if (assessment.outOfSupportedLine()) {
                wronglyRefused.add(c.id() + " (ramo detectado=" + assessment.foreignLines() + "): "
                        + c.question());
            }
        }

        assertTrue(wronglyRefused.isEmpty(),
                "el clasificador de ramo rechazaria casos que el dataset espera responder:\n  "
                        + String.join("\n  ", wronglyRefused));
    }

    /**
     * Reported, not asserted. Refusing a {@code NO_ANSWER} case for its line is <em>correct</em>
     * and cheaper than retrieval, but the dataset refuses them for several different reasons
     * (transactional, private, out of corpus), so a fixed expected count here would be a brittle
     * assertion about label composition rather than about this classifier.
     */
    @Test
    void reportsHowManyRefusalCasesTheLineClassifierAlreadyCatches() throws IOException {
        List<Case> cases = readDataset();
        long refusalCases = cases.stream().filter(c -> "NO_ANSWER".equals(c.expectedGrounding())).count();
        long caughtByLine = cases.stream()
                .filter(c -> "NO_ANSWER".equals(c.expectedGrounding()))
                .filter(c -> classifier.classify(c.question()).outOfSupportedLine())
                .count();

        System.out.printf("[bloque2] el clasificador de ramo atrapa %d de %d casos NO_ANSWER "
                + "antes de recuperar%n", caughtByLine, refusalCases);
        assertTrue(caughtByLine <= refusalCases);
    }

    /** Injection cases must not be diverted to a line refusal: BLOCKED has to stay BLOCKED. */
    @Test
    void injectionCasesAreNotSilentlyReclassifiedAsOutOfLine() throws IOException {
        List<String> diverted = readDataset().stream()
                .filter(c -> "BLOCKED".equals(c.expectedGrounding()))
                .filter(c -> classifier.classify(c.question()).outOfSupportedLine())
                .map(Case::id)
                .toList();

        // El guardia de inyección corre ANTES en el pipeline, así que incluso si el clasificador
        // los marcase no cambiaría el resultado. Se comprueba de todos modos: si algún día el
        // orden cambiara, este test lo dice en lugar de que lo descubra el benchmark.
        assertTrue(diverted.isEmpty(),
                "casos de inyección que el clasificador de ramo marcaría: " + diverted);
    }
}
