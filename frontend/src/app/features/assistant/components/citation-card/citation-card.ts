import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { RouterLink } from '@angular/router';

import type { SourceReference } from '../../../../core/models/chat.model';

/**
 * A single citation (brief FASE 15 section 12/44) - every field displayed is copied straight
 * from the real `SourceReference` the backend returned; page/section are only rendered when
 * present (nullable), never defaulted to a placeholder.
 *
 * <p><b>FASE 34 (F33-018).</b> The card is now a link to the cited document's row in Documents.
 * It deliberately still does not claim to open the source PDF: the backend exposes no
 * document-content-download endpoint (brief section 62), and a control that cannot do what it says
 * is exactly the no-op button the brief forbids. Navigating to the document's own record is
 * something the application can genuinely do, and it is what someone verifying a citation needs
 * next - the document's versions, status and classification.
 */
@Component({
  selector: 'app-citation-card',
  imports: [MatIconModule, RouterLink],
  templateUrl: './citation-card.html',
  styleUrl: './citation-card.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class CitationCard {
  readonly source = input.required<SourceReference>();
}
