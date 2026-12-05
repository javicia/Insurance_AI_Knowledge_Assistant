import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';

import { AuthService } from './core/auth/auth.service';
import { AppShell } from './layout/shell/app-shell';
import { EmptyState } from './shared/components/empty-state/empty-state';

/**
 * FASE 34 (F33-007): the identity-service branch exists because a browser that could not reach
 * Keycloak used to get a blank page - `AuthService.initialize()` rejected inside
 * `provideAppInitializer`, so Angular never created the application. It now always renders; when
 * discovery failed it says so and offers a retry, since the only recovery is to run the whole
 * bootstrap again once the identity service answers.
 */
@Component({
  selector: 'app-root',
  imports: [AppShell, EmptyState, MatButtonModule],
  template: `
    @if (authService.identityProviderUnavailable()) {
      <app-empty-state
        icon="cloud_off"
        title="The identity service is not available"
        description="Signing in requires the identity provider, which could not be reached. The application cannot start until it responds."
      >
        <button type="button" mat-flat-button (click)="retry()">Try again</button>
      </app-empty-state>
    } @else {
      <app-shell />
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class App {
  protected readonly authService = inject(AuthService);

  protected retry(): void {
    window.location.reload();
  }
}
