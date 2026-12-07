package com.rag.springai.insuranceai.adapters.outbound.evaluation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rag.springai.insuranceai.domain.evaluation.BenchmarkRunSummary;
import com.rag.springai.insuranceai.ports.outbound.BenchmarkResultsPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Reads the newest {@code *-quality.json} written by {@code benchmarks/run_quality.py}
 * (FASE 35, bloque 7).
 *
 * <p>The directory is mounted <b>read-only</b> into the container
 * ({@code ./benchmarks/results:/app/benchmark-results:ro}). The application cannot write there,
 * which is the point - see {@link BenchmarkResultsPort} for why a write path would be a defect
 * rather than a feature.
 *
 * <p><b>Newest by filename, not by file timestamp.</b> The harness names every result
 * {@code <UTC timestamp>-quality.json}, so lexicographic order on the name <em>is</em>
 * chronological order and it survives a file copy, a volume mount or a restore, any of which
 * rewrites modification times. Sorting by {@code lastModifiedTime} would have silently promoted
 * whichever file was touched last.
 *
 * <p>Anything unreadable or malformed yields {@link Optional#empty()} and a warning, never an
 * exception: a corrupt artifact in a results directory must not be able to break the Evaluation
 * screen, let alone the application.
 */
@Component
public class FileSystemBenchmarkResultsAdapter implements BenchmarkResultsPort {

    private static final Logger log = LoggerFactory.getLogger(FileSystemBenchmarkResultsAdapter.class);
    private static final String SUFFIX = "-quality.json";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Path directory;

    public FileSystemBenchmarkResultsAdapter(
            @Value("${insurance-ai.evaluation.benchmark-results-dir:/app/benchmark-results}")
            String directory) {
        this.directory = Path.of(directory);
    }

    @Override
    public Optional<BenchmarkRunSummary> latest() {
        if (!Files.isDirectory(directory)) {
            // Normal en un despliegue que no monta el directorio, p. ej. un backend arrancado a
            // mano para desarrollo. No es un error.
            return Optional.empty();
        }
        try (Stream<Path> files = Files.list(directory)) {
            Optional<Path> newest = files
                    .filter(path -> path.getFileName().toString().endsWith(SUFFIX))
                    .max(Comparator.comparing(path -> path.getFileName().toString()));
            if (newest.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(parse(newest.get()));
        }
        catch (IOException | RuntimeException e) {
            log.warn("Could not read benchmark results from {}: {}", directory, e.toString());
            return Optional.empty();
        }
    }

    private BenchmarkRunSummary parse(Path file) throws IOException {
        JsonNode root = objectMapper.readTree(Files.readString(file));
        JsonNode environment = root.path("environment");
        JsonNode summary = root.path("summary");
        JsonNode retrieval = summary.path("retrieval");

        Map<Integer, Double> recall = new LinkedHashMap<>();
        for (int k : new int[] {1, 3, 5, 8}) {
            JsonNode value = retrieval.path("recall_at_" + k);
            if (value.isNumber()) {
                recall.put(k, value.asDouble());
            }
        }

        List<String> caveats = new ArrayList<>();
        root.path("measurement_caveats").forEach(node -> caveats.add(node.asText()));

        // El recuento de casos se deriva de los cubos por comportamiento esperado, que es lo que
        // el arnes publica; sumarlos da el total realmente medido, no el tamano del dataset en
        // disco. La diferencia importa: una ejecucion interrumpida tiene menos casos.
        int total = 0;
        for (JsonNode bucket : summary.path("by_expected_behaviour")) {
            total += bucket.path("cases").asInt();
        }

        return new BenchmarkRunSummary(
                root.path("dataset").asText(file.getFileName().toString()),
                environment.path("captured_at").asText(""),
                environment.path("git_commit").asText(""),
                environment.path("llm_provider").asText(""),
                root.path("topology").asText(""),
                total,
                numberOrNull(summary, "overall_accuracy"),
                numberOrNull(retrieval, "mrr"),
                recall,
                numberOrNull(summary, "citation_presence_on_grounded_answers"),
                summary.path("grounding").path("false_grounding_on_no_answer_cases").isNumber()
                        ? summary.path("grounding").path("false_grounding_on_no_answer_cases").asInt()
                        : null,
                caveats);
    }

    private static Double numberOrNull(JsonNode parent, String field) {
        JsonNode value = parent.path(field);
        return value.isNumber() ? value.asDouble() : null;
    }
}
