import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';

import { APP_SECTIONS } from '../../../core/auth/app-sections';
import { AuthService } from '../../../core/auth/auth.service';
import { EmptyState } from '../../../shared/components/empty-state/empty-state';

/**
 * FASE 34 (F33-005). Where `sectionAccessGuard` sends a user who reached a screen their role does
 * not grant, and where `landingGuard` sends a user whose token carries none of the four realm
 * roles at all.
 *
 * <p>States plainly that this is an access decision - the audit's complaint was that the UI
 * silently behaved as if nothing existed (F33-004) or let the user act and then fail. It also
 * lists what the account *can* reach, so the next click is obvious rather than a dead end.
 */
@Component({
  selector: 'app-no-access-page',
  imports: [EmptyState, RouterLink],
  templateUrl: './no-access-page.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class NoAccessPage {
  private readonly authService = inject(AuthService);

  protected readonly username = this.authService.username;
  protected readonly available = computed(() =>
    APP_SECTIONS.filter((section) => this.authService.hasAnyRole(...section.roles)),
  );
}
