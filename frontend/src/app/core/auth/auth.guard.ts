import { inject } from '@angular/core';
import { CanActivateFn, Router, UrlTree } from '@angular/router';

import { APP_SECTIONS, NO_ACCESS_PATH, sectionFor } from './app-sections';
import { AuthService } from './auth.service';

/**
 * FASE 18: UX-only gate - redirects an unauthenticated browser straight to Keycloak's login page
 * instead of rendering a route that would immediately fail every API call with 401. The backend/
 * gateway remain the real authorization boundary (brief: "El frontend solamente adapta UX");
 * removing this guard entirely would not open any capability the backend doesn't already protect.
 */
export const authGuard: CanActivateFn = (_route, state) => {
  const authService = inject(AuthService);

  if (authService.isAuthenticated()) {
    return true;
  }

  // FASE 34 (F33-011): hand the requested URL to the authorization request so the user comes back
  // to what they asked for instead of always landing on the assistant.
  authService.login(state.url);
  return false;
};

/**
 * FASE 34 (F33-005): the same UX reasoning applied one step further. {@link authGuard} let any
 * authenticated browser into any screen, so an auditor landed on the assistant, typed a question
 * and got an error - the UI invited them into something the backend was always going to refuse.
 * Sends them to the no-access screen instead, which names the role the screen needs.
 *
 * <p>Still not an authorization boundary: see {@link APP_SECTIONS}.
 */
export const sectionAccessGuard: CanActivateFn = (route) => {
  const authService = inject(AuthService);
  const router = inject(Router);

  const section = sectionFor(route.routeConfig?.path ?? '');
  if (!section || authService.hasAnyRole(...section.roles)) {
    return true;
  }
  return router.parseUrl(NO_ACCESS_PATH);
};

/**
 * FASE 34 (F33-005): where `/` goes. Previously a static redirect to `/assistant`, which three of
 * the four roles cannot use. Resolves to the first screen this user's roles actually grant, in the
 * sidebar's own order, so each role lands somewhere it can work.
 */
export const landingGuard: CanActivateFn = (): UrlTree => {
  const authService = inject(AuthService);
  const router = inject(Router);

  // A destination remembered across the sign-in round trip wins (F33-011). It is still subject to
  // `sectionAccessGuard` once routed there.
  const requested = authService.consumeRequestedUrl();
  if (requested && requested !== '/') {
    return router.parseUrl(requested);
  }

  const first = APP_SECTIONS.find((section) => authService.hasAnyRole(...section.roles));
  return router.parseUrl(first ? first.path : NO_ACCESS_PATH);
};
