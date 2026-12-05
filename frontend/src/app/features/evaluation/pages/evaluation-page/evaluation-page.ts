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
import type { EvaluationRunResponse } from '../../../../core/models/evaluation.model';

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

  constructor() {
    this.load();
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
