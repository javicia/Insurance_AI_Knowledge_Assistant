import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';

import { EvaluationService } from '../../../../core/services/evaluation.service';
import { EmptyState } from '../../../../shared/components/empty-state/empty-state';
import { StatusBadge } from '../../../../shared/components/status-badge/status-badge';
import { EvaluationMetrics } from '../../components/evaluation-metrics/evaluation-metrics';
import { evaluationRunVariant } from '../../utils/evaluation-status.util';
import type { ApiError } from '../../../../core/models/api-error.model';
import type {
  BenchmarkRunSummaryResponse,
  EvaluationRunResponse,
} from '../../../../core/models/evaluation.model';

@Component({
  selector: 'app-evaluation-page',
  imports: [DatePipe, MatButtonModule, MatIconModule, StatusBadge, EmptyState, EvaluationMetrics],
  templateUrl: './evaluation-page.html',
  styleUrl: './evaluation-page.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class EvaluationPage {
  private readonly evaluationService = inject(EvaluationService);

  protected readonly loading = signal(true);
  protected readonly running = signal(false);
  protected readonly runs = signal<readonly EvaluationRunResponse[]>([]);

  /** FASE 34 (F33-004): see AuditPage#loadError - a 403 was rendered as "No evaluation runs yet". */
  protected readonly loadError = signal<ApiError | null>(null);

  /**
   * FASE 34 (F33-004): pressing "Run evaluation" only did `this.running.set(false)` on failure, so
   * a refused or failed run looked exactly like one that completed and produced nothing.
   */
  protected readonly runError = signal<ApiError | null>(null);

  protected readonly evaluationRunVariant = evaluationRunVariant;

  /**
   * FASE 35 (bloque 7). F33-009 was only half fixed: the screen stopped claiming the built-in
   * 106-case regression set was the system's quality, but it still had no way to show what the
   * quality actually IS. This is that measurement - the full 255-case dataset, run by the
   * benchmark harness against this deployment through the WAF.
   *
   * `null` means never measured. That is NOT the same as zero and is rendered differently: zeros
   * would read as "measured 0 %", which is the kind of misreading this whole defect was about.
   */
  protected readonly benchmark = signal<BenchmarkRunSummaryResponse | null>(null);
  protected readonly benchmarkLoaded = signal(false);

  constructor() {
    this.load();
    this.loadBenchmark();
  }

  private loadBenchmark(): void {
    this.evaluationService.latestBenchmarkRun().subscribe({
      next: (summary) => {
        this.benchmark.set(summary);
        this.benchmarkLoaded.set(true);
      },
      // Deliberately silent: the built-in regression list is the page's primary content and must
      // still render if this secondary read fails. `benchmarkLoaded` stays false, so the template
      // shows nothing rather than an empty or zeroed panel.
      error: () => this.benchmarkLoaded.set(false),
    });
  }

  /** Formats a 0-1 rate as a percentage, or `—` when the figure was never measured. */
  protected asPercent(value: number | null | undefined): string {
    return value === null || value === undefined ? '—' : `${(value * 100).toFixed(1)} %`;
  }

  protected asNumber(value: number | null | undefined): string {
    return value === null || value === undefined ? '—' : value.toFixed(4);
  }

  protected recallEntries(summary: BenchmarkRunSummaryResponse): readonly { k: string; value: number }[] {
    return Object.entries(summary.recallAtK ?? {})
      .map(([k, value]) => ({ k, value }))
      .sort((a, b) => Number(a.k) - Number(b.k));
  }

  protected load(): void {
    this.loading.set(true);
    this.loadError.set(null);
    this.evaluationService.listRecent(10).subscribe({
      next: (runs) => {
        this.runs.set(runs);
        this.loading.set(false);
      },
      error: (error: ApiError) => {
        this.loadError.set(error);
        this.loading.set(false);
      },
    });
  }

  protected runBuiltInDataset(): void {
    this.running.set(true);
    this.runError.set(null);
    this.evaluationService.runBuiltInDataset().subscribe({
      next: () => {
        this.running.set(false);
        this.load();
      },
      error: (error: ApiError) => {
        this.running.set(false);
        this.runError.set(error);
      },
    });
  }

  protected trackById(_index: number, run: EvaluationRunResponse): string {
    return run.id;
  }
}
