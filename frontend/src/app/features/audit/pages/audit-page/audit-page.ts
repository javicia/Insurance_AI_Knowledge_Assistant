import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatSidenavModule } from '@angular/material/sidenav';
import { MatTooltipModule } from '@angular/material/tooltip';

import { AuditService } from '../../../../core/services/audit.service';
import { EmptyState } from '../../../../shared/components/empty-state/empty-state';
import { StatusBadge } from '../../../../shared/components/status-badge/status-badge';
import { AuditDetailPanel } from '../../components/audit-detail-panel/audit-detail-panel';
import { auditOutcomeVariant } from '../../utils/audit-status.util';
import type { ApiError } from '../../../../core/models/api-error.model';
import type { AuditRecordResponse } from '../../../../core/models/audit.model';

@Component({
  selector: 'app-audit-page',
  imports: [
    DatePipe,
    MatButtonModule,
    MatIconModule,
    MatSidenavModule,
    MatTooltipModule,
    StatusBadge,
    EmptyState,
    AuditDetailPanel,
  ],
  templateUrl: './audit-page.html',
  styleUrl: './audit-page.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AuditPage {
  private readonly auditService = inject(AuditService);

  protected readonly loading = signal(true);
  protected readonly records = signal<readonly AuditRecordResponse[]>([]);
  protected readonly selected = signal<AuditRecordResponse | null>(null);

  /**
   * FASE 34 (F33-004): the load used to end in `catchError(() => of([]))`, so a 403 rendered as
   * "No audit records yet" - the screen asserted the log was empty when it had never been allowed
   * to read it. An immutable audit log claiming to be empty is the most misleading thing this
   * application could say, so the failure is now kept and shown as what it is.
   */
  protected readonly loadError = signal<ApiError | null>(null);

  protected readonly auditOutcomeVariant = auditOutcomeVariant;

  constructor() {
    this.load();
  }

  protected load(): void {
    this.loading.set(true);
    this.loadError.set(null);
    this.auditService.listRecent(50).subscribe({
      next: (records) => {
        this.records.set(records);
        this.loading.set(false);
      },
      error: (error: ApiError) => {
        this.loadError.set(error);
        this.loading.set(false);
      },
    });
  }

  protected select(record: AuditRecordResponse): void {
    this.selected.set(record);
  }

  protected trackById(_index: number, record: AuditRecordResponse): string {
    return record.id;
  }
}
