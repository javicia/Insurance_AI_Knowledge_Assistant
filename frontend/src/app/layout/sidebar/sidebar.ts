import { ChangeDetectionStrategy, Component, computed, inject, output } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { MatListModule } from '@angular/material/list';
import { RouterLink, RouterLinkActive } from '@angular/router';

import { APP_SECTIONS } from '../../core/auth/app-sections';
import { AuthService } from '../../core/auth/auth.service';
import { SystemStatusService } from '../../core/services/system-status.service';

@Component({
  selector: 'app-sidebar',
  imports: [RouterLink, RouterLinkActive, MatIconModule, MatListModule],
  templateUrl: './sidebar.html',
  styleUrl: './sidebar.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Sidebar {
  private readonly authService = inject(AuthService);

  protected readonly systemStatus = inject(SystemStatusService);

  /**
   * FASE 34 (F33-005): only the screens this account's roles grant. All four roles previously saw
   * all five entries, so an auditor was invited into the assistant and a governance admin into
   * audit, where every request is refused. Shares its source of truth with the route guard
   * (`APP_SECTIONS`) so the menu and the routing can never disagree.
   */
  protected readonly navItems = computed(() =>
    APP_SECTIONS.filter((section) => this.authService.hasAnyRole(...section.roles)),
  );

  readonly navigated = output<void>();
}
