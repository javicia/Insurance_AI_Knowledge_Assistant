package com.rag.springai.insuranceai.adapters.inbound.rest.evaluation;

import com.rag.springai.insuranceai.domain.evaluation.BenchmarkRunSummary;

import java.util.List;
import java.util.Map;

/**
 * REST shape of {@link BenchmarkRunSummary} (FASE 35, bloque 7). A dedicated response record
 * rather than serializing the domain type, for the same reason as every other controller in this
 * project: the wire contract must not move whenever a domain record gains a field.
 *
 * <p>{@code provider} and {@code caveats} are part of the contract, not extras. A quality figure
 * whose provenance the caller cannot see is a figure the caller will misread - and the whole
 * defect this endpoint closes (F33-009) was a screen showing numbers that did not mean what a
 * reader assumed they meant.
 */
record BenchmarkRunSummaryResponse(
        String dataset,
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
        List<String> caveats) {

    static BenchmarkRunSummaryResponse from(BenchmarkRunSummary summary) {
        return new BenchmarkRunSummaryResponse(
                summary.datasetName(),
                summary.capturedAt(),
                summary.gitCommit(),
                summary.provider(),
                summary.topology(),
                summary.totalCases(),
                summary.overallAccuracy(),
                summary.mrr(),
                summary.recallAtK(),
                summary.citationPresenceOnGroundedAnswers(),
                summary.falseGroundingCount(),
                summary.caveats());
    }
}
