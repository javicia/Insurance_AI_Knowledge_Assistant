import { ChangeDetectionStrategy, Component, effect, inject, input, signal } from '@angular/core';

import { DocumentUpload } from '../../components/document-upload/document-upload';
import { DocumentTrackerService } from '../../services/document-tracker.service';
import { documentStatusVariant } from '../../utils/document-status.util';
import { DocumentService } from '../../../../core/services/document.service';
import { EmptyState } from '../../../../shared/components/empty-state/empty-state';
import { StatusBadge } from '../../../../shared/components/status-badge/status-badge';
import type { ApiError } from '../../../../core/models/api-error.model';
import type { DocumentResponse, DocumentStatus, UploadDocumentRequest } from '../../../../core/models/document.model';

@Component({
  selector: 'app-documents-page',
  imports: [DocumentUpload, StatusBadge, EmptyState],
  templateUrl: './documents-page.html',
  styleUrl: './documents-page.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DocumentsPage {
  private readonly documentService = inject(DocumentService);

  protected readonly tracker = inject(DocumentTrackerService);
  protected readonly documentStatusVariant = documentStatusVariant;

  /**
   * FASE 34 (F33-018): the id of a cited document, arriving as `?document=<id>` from a citation
   * card (bound by `withComponentInputBinding`). This screen otherwise lists only what the current
   * browser session uploaded - there is no list-all endpoint - so a cited document is fetched on
   * its own through `GET /api/documents/{id}` rather than looked for in a list that will not
   * contain it.
   *
   * <p>Aliased: the query parameter stays `document`, but the member is not called that, because a
   * template member named `document` shadows the global `document` for every expression in the
   * template.
   */
  readonly citedDocumentId = input<string | undefined>(undefined, { alias: 'document' });

  protected readonly citedDocument = signal<DocumentResponse | null>(null);
  protected readonly citedDocumentError = signal<ApiError | null>(null);

  constructor() {
    effect(() => {
      const id = this.citedDocumentId();
      this.citedDocument.set(null);
      this.citedDocumentError.set(null);
      if (!id) {
        return;
      }
      this.documentService.getById(id).subscribe({
        next: (document) => this.citedDocument.set(document),
        error: (error: ApiError) => this.citedDocumentError.set(error),
      });
    });
  }

  protected onUploadRequested(request: UploadDocumentRequest): void {
    this.tracker.upload(request);
  }

  protected latestStatus(document: DocumentResponse): DocumentStatus {
    return this.latestVersionNumber(document) !== '—'
      ? document.versions[document.versions.length - 1].status
      : 'UPLOADED';
  }

  protected latestVersionNumber(document: DocumentResponse): string {
    const versions = document.versions;
    return versions.length > 0 ? versions[versions.length - 1].versionNumber : '—';
  }

  protected trackById(_index: number, document: DocumentResponse): string {
    return document.id;
  }
}
