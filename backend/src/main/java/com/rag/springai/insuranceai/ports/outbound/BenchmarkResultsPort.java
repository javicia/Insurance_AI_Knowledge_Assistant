package com.rag.springai.insuranceai.ports.outbound;

import com.rag.springai.insuranceai.domain.evaluation.BenchmarkRunSummary;

import java.util.Optional;

/**
 * Outbound port for reading the authoritative benchmark results produced outside the application
 * (FASE 35, bloque 7).
 *
 * <p><b>Read-only by design, and that is a security decision rather than a simplification.</b> The
 * obvious alternative - an endpoint that accepts a posted summary - would let any caller with a
 * token publish arbitrary quality figures into the product's own Evaluation screen. Fabricated
 * metrics presented by the application as its measured quality is a worse defect than having no
 * screen at all, and this phase is explicitly forbidden from manufacturing results. So the
 * application only ever reads files that {@code benchmarks/run_quality.py} wrote; there is no
 * write path into this data.
 *
 * <p>{@link Optional#empty()} is a normal answer, not an error: a deployment that has never had a
 * benchmark run has nothing to report, and the screen must say so instead of showing zeros that
 * would read as "measured 0 %".
 */
public interface BenchmarkResultsPort {

    /** The most recent benchmark run available, or empty when none has been recorded. */
    Optional<BenchmarkRunSummary> latest();
}
