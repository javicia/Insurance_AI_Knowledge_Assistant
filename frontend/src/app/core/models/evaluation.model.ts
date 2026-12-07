/**
 * Mirrors adapters.inbound.rest.evaluation.{EvaluationRunResponse,EvaluationMetricsResponse,
 * EvaluationCaseResultResponse} exactly.
 */

export type EvaluationRunStatus = 'PASSED' | 'FAILED';
export type ExpectedOutcome = 'GROUNDED' | 'NO_ANSWER';

export interface EvaluationMetricsResponse {
  readonly totalCases: number;
  readonly outcomeAccuracy: number;
  readonly groundingRate: number;
  readonly noAnswerAccuracy: number;
  readonly recallAtK: number;
  readonly mrr: number;
  readonly citationCoverage: number;
}

export interface EvaluationCaseResultResponse {
  readonly caseId: string;
  readonly category: string;
  readonly expectedOutcome: ExpectedOutcome;
  readonly actualOutcome: ExpectedOutcome;
  readonly outcomeMatch: boolean;
  readonly sourceHit: boolean | null;
  readonly reciprocalRank: number | null;
  readonly citationCount: number;
  readonly traceId: string;
}

export interface EvaluationRunResponse {
  readonly id: string;
  readonly datasetName: string;
  readonly startedAt: string;
  readonly completedAt: string;
  readonly status: EvaluationRunStatus;
  readonly metrics: EvaluationMetricsResponse;
  readonly results: readonly EvaluationCaseResultResponse[];
}

/**
 * FASE 35 (bloque 7). The authoritative measurement over the full 255-case Spanish dataset,
 * served read-only by `GET /api/evaluation/benchmark/latest`.
 *
 * Separate from `EvaluationRunResponse` on purpose: that one is a run this application executed
 * and can repeat, this one is a figure it only reports. F33-009 was precisely a screen where
 * those two readings were indistinguishable.
 *
 * `provider` and `caveats` are not decoration - a number measured with the stub adapter and one
 * measured with bge-m3 are not comparable, and the screen must not present them as if they were.
 */
export interface BenchmarkRunSummaryResponse {
  readonly dataset: string;
  readonly capturedAt: string;
  readonly gitCommit: string;
  readonly provider: string;
  readonly topology: string;
  readonly totalCases: number;
  readonly overallAccuracy: number | null;
  readonly mrr: number | null;
  readonly recallAtK: Readonly<Record<string, number>>;
  readonly citationPresenceOnGroundedAnswers: number | null;
  readonly falseGroundingCount: number | null;
  readonly caveats: readonly string[];
}
