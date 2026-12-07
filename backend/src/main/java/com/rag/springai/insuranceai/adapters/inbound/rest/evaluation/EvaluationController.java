package com.rag.springai.insuranceai.adapters.inbound.rest.evaluation;

import com.rag.springai.insuranceai.application.evaluation.EvaluationRunNotFoundException;
import com.rag.springai.insuranceai.application.evaluation.EvaluationRunnerService;
import com.rag.springai.insuranceai.domain.evaluation.EvaluationRunId;
import com.rag.springai.insuranceai.ports.outbound.BenchmarkResultsPort;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * AI Evaluation REST API (brief FASE 10 section 10). {@code POST /runs} runs {@code
 * InsuranceEvaluationDataset}'s built-in dataset through the real RAG pipeline synchronously and
 * returns the completed run - deliberately not async/queued (brief section 61: no overengineering)
 * for a dataset of ~100 cases against a local Postgres and a fake-or-real LLM, which completes well
 * inside a request timeout. A dataset an order of magnitude larger, or one calling a real
 * rate-limited LLM provider per case, would need a queued/async run instead - that threshold is not
 * reached here.
 */
@RestController
@RequestMapping("/api/evaluation")
@Tag(name = "AI Evaluation", description = "Runs the built-in regression dataset through the real RAG pipeline "
        + "and reports Recall@K/MRR/grounding-rate/no-answer-accuracy/citation-coverage metrics.")
class EvaluationController {

    private final EvaluationRunnerService evaluationRunnerService;
    private final BenchmarkResultsPort benchmarkResultsPort;

    EvaluationController(EvaluationRunnerService evaluationRunnerService,
            BenchmarkResultsPort benchmarkResultsPort) {
        this.evaluationRunnerService = evaluationRunnerService;
        this.benchmarkResultsPort = benchmarkResultsPort;
    }

    @PostMapping("/runs")
    @Operation(summary = "Run the built-in evaluation dataset",
            description = "Synchronous - requires the dataset's matching documents (see "
                    + "docs/evaluation/AI_EVALUATION.md) to already be ingested for a meaningful (non-zero "
                    + "recall) result.")
    ResponseEntity<EvaluationRunResponse> runBuiltInDataset() {
        var run = evaluationRunnerService.runBuiltInDataset();
        return ResponseEntity.status(HttpStatus.CREATED).body(EvaluationRunResponse.from(run));
    }

    @GetMapping("/runs/{id}")
    @Operation(summary = "Get one evaluation run, including every per-case result")
    EvaluationRunResponse getRun(@PathVariable String id) {
        return evaluationRunnerService.findById(EvaluationRunId.of(id))
                .map(EvaluationRunResponse::from)
                .orElseThrow(() -> new EvaluationRunNotFoundException(EvaluationRunId.of(id)));
    }

    /**
     * FASE 35 (bloque 7). The authoritative measurement over the full 255-case Spanish dataset,
     * read from what {@code benchmarks/run_quality.py} produced against this deployment.
     *
     * <p>This exists because F33-009 was only partly fixed: the screen stopped claiming the
     * built-in 106-case regression set was the system's quality, but it still had no way to show
     * what the quality actually is. Returning 204 when nothing has been measured is deliberate -
     * an empty body reads as "not measured", whereas zeros would read as "measured zero".
     */
    @GetMapping("/benchmark/latest")
    @Operation(summary = "The newest full-dataset benchmark run, or 204 if none was ever recorded",
            description = "Read-only. These figures are produced by the benchmark harness driving "
                    + "the deployed stack through the WAF; the application never writes them, so "
                    + "no caller can publish fabricated quality metrics through this API.")
    ResponseEntity<BenchmarkRunSummaryResponse> latestBenchmarkRun() {
        return benchmarkResultsPort.latest()
                .map(BenchmarkRunSummaryResponse::from)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping("/runs/recent")
    @Operation(summary = "List the most recent evaluation runs, newest first")
    List<EvaluationRunResponse> recent(@RequestParam(defaultValue = "20") int limit) {
        return evaluationRunnerService.findRecent(limit).stream().map(EvaluationRunResponse::from).toList();
    }
}
