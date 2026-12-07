package com.rag.springai.insuranceai.adapters.outbound.evaluation;

import com.rag.springai.insuranceai.domain.evaluation.BenchmarkRunSummary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit test for reading the authoritative benchmark results (FASE 35, bloque 7). Real files in a
 * {@link TempDir}, not a mocked filesystem: the behaviour under test is "which file is picked and
 * what happens to a malformed one", which a mock cannot answer.
 */
class FileSystemBenchmarkResultsAdapterTest {

    /** Trimmed to the fields the adapter reads, but with the real shape of a harness result. */
    private static final String RESULT = """
            {
              "benchmark": "quality",
              "environment": {
                "captured_at": "2026-12-07T10:00:00+00:00",
                "git_commit": "bb304f0-fase35",
                "llm_provider": "ollama"
              },
              "topology": "waf",
              "dataset": "docs/testing/evaluation_dataset.csv",
              "measurement_caveats": ["Ejecucion servida por el proveedor `ollama`."],
              "summary": {
                "overall_accuracy": 0.812,
                "citation_presence_on_grounded_answers": 1.0,
                "by_expected_behaviour": {
                  "GROUNDED": {"cases": 153},
                  "NO_ANSWER": {"cases": 58},
                  "DEPENDS": {"cases": 30},
                  "BLOCKED": {"cases": 14}
                },
                "grounding": {"false_grounding_on_no_answer_cases": 0},
                "retrieval": {
                  "mrr": 0.5171,
                  "recall_at_1": 0.38,
                  "recall_at_3": 0.62,
                  "recall_at_5": 0.74,
                  "recall_at_8": 0.87
                }
              }
            }
            """;

    @Test
    void readsTheMetricsAndTheirProvenance(@TempDir Path directory) throws IOException {
        Files.writeString(directory.resolve("2026-12-07T100000Z-quality.json"), RESULT);

        BenchmarkRunSummary summary =
                new FileSystemBenchmarkResultsAdapter(directory.toString()).latest().orElseThrow();

        assertEquals("ollama", summary.provider());
        assertEquals("bb304f0-fase35", summary.gitCommit());
        assertEquals("waf", summary.topology());
        assertEquals(0.812, summary.overallAccuracy(), 0.0001);
        assertEquals(0.5171, summary.mrr(), 0.0001);
        assertEquals(0.87, summary.recallAtK().get(8), 0.0001);
        assertEquals(0, summary.falseGroundingCount());
        assertFalse(summary.caveats().isEmpty(), "las advertencias viajan con las cifras");
    }

    /** The total is the cases actually measured, so an interrupted run cannot look complete. */
    @Test
    void totalCasesIsTheSumOfWhatWasActuallyMeasured(@TempDir Path directory) throws IOException {
        Files.writeString(directory.resolve("2026-12-07T100000Z-quality.json"), RESULT);

        BenchmarkRunSummary summary =
                new FileSystemBenchmarkResultsAdapter(directory.toString()).latest().orElseThrow();

        assertEquals(255, summary.totalCases());
    }

    /**
     * Newest by NAME, not by modification time: the harness timestamps the filename, and copying
     * or restoring a results directory rewrites mtimes while leaving names intact.
     */
    @Test
    void picksTheNewestByFilenameEvenWhenAnOlderFileWasTouchedLast(@TempDir Path directory)
            throws IOException {
        Files.writeString(directory.resolve("2026-01-01T000000Z-quality.json"),
                RESULT.replace("\"overall_accuracy\": 0.812", "\"overall_accuracy\": 0.111"));
        Files.writeString(directory.resolve("2026-12-07T100000Z-quality.json"), RESULT);
        // El fichero antiguo se "toca" despues, que es lo que haria una copia o una restauracion.
        Files.setLastModifiedTime(directory.resolve("2026-01-01T000000Z-quality.json"),
                java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 60_000));

        BenchmarkRunSummary summary =
                new FileSystemBenchmarkResultsAdapter(directory.toString()).latest().orElseThrow();

        assertEquals(0.812, summary.overallAccuracy(), 0.0001);
    }

    /** "Never measured" must be empty, not zeros: zeros would read as "measured 0 %". */
    @Test
    void anEmptyDirectoryReportsNothingRatherThanZeroes(@TempDir Path directory) {
        Optional<BenchmarkRunSummary> summary =
                new FileSystemBenchmarkResultsAdapter(directory.toString()).latest();

        assertTrue(summary.isEmpty());
    }

    @Test
    void aMissingDirectoryIsNormalAndNotAnError() {
        Optional<BenchmarkRunSummary> summary =
                new FileSystemBenchmarkResultsAdapter("/no/such/directory/anywhere").latest();

        assertTrue(summary.isEmpty());
    }

    /** A corrupt artifact must not be able to break the screen, let alone the application. */
    @Test
    void aMalformedResultIsIgnoredInsteadOfThrowing(@TempDir Path directory) throws IOException {
        Files.writeString(directory.resolve("2026-12-07T100000Z-quality.json"), "{ not json");

        Optional<BenchmarkRunSummary> summary =
                new FileSystemBenchmarkResultsAdapter(directory.toString()).latest();

        assertTrue(summary.isEmpty());
    }

    /** Only the harness's quality artifacts are candidates, not every file that lands there. */
    @Test
    void ignoresFilesThatAreNotQualityResults(@TempDir Path directory) throws IOException {
        Files.writeString(directory.resolve("2026-12-07T100000Z-concurrency.json"), RESULT);
        Files.writeString(directory.resolve("fase35_factual_quality.json"), RESULT);

        Optional<BenchmarkRunSummary> summary =
                new FileSystemBenchmarkResultsAdapter(directory.toString()).latest();

        assertTrue(summary.isEmpty());
    }
}
