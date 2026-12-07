package com.rag.springai.insuranceai.domain.evaluation;

import java.util.Map;
import java.util.Objects;

/**
 * The summary of an authoritative benchmark run over the full Spanish evaluation dataset
 * (FASE 35, bloque 7).
 *
 * <p><b>Why this is a different type from {@link EvaluationRun}.</b> An {@code EvaluationRun} is
 * something this application <em>executed</em>: it owns the per-case results and the metrics it
 * computed itself. This is something it only <em>reports</em> - the numbers were produced outside,
 * by {@code benchmarks/run_quality.py} driving the deployed stack through the WAF. Modelling them
 * as the same type would make a read-only observation indistinguishable from a run the
 * application can reproduce on demand, and the Evaluation screen's whole problem (F33-009) was
 * exactly that kind of confusion.
 *
 * <p><b>Why the full dataset is not simply wired into {@link EvaluationRunnerService}.</b> Two
 * reasons, both measured rather than assumed. First, {@code EvaluationCase} models only
 * {@link ExpectedOutcome#GROUNDED} and {@link ExpectedOutcome#NO_ANSWER}, while the real dataset
 * also labels 30 {@code DEPENDS} and 14 {@code BLOCKED} cases - collapsing those into the two
 * existing outcomes would silently change what is being measured. Second, the evaluation endpoint
 * is synchronous, and 255 cases against a local CPU model take hours (25-45 s each, measured):
 * a button that blocks an HTTP request for three hours is not a usable feature, it is an outage.
 *
 * <p>So the honest design is the one F33-009 recorded as not done: let the screen display the
 * authoritative 255-case numbers instead of pretending the built-in 106-case regression set is
 * the system's quality.
 *
 * <p><b>{@code provider} is not decoration.</b> A run served by the stub adapter and a run served
 * by bge-m3 cannot be compared, and a figure whose provenance is unknown must not be shown as if
 * it were. It travels with the metrics for that reason.
 */
public record BenchmarkRunSummary(
        String datasetName,
        String capturedAt,
        String gitCommit,
        String provider,
        String topology,
        int totalCases,
        Double overallAccuracy,
        Double mrr,
        Map<Integer, Double> recallAtK,
        Double citationPresenceOnGroundedAnswers,
        Integer falseGroundingCount,
        java.util.List<String> caveats) {

    public BenchmarkRunSummary {
        Objects.requireNonNull(datasetName, "datasetName must not be null");
        Objects.requireNonNull(capturedAt, "capturedAt must not be null");
        recallAtK = recallAtK == null ? Map.of() : Map.copyOf(recallAtK);
        caveats = caveats == null ? java.util.List.of() : java.util.List.copyOf(caveats);
    }
}
