import { DestroyRef, Injectable, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { OAuthService } from 'angular-oauth2-oidc';

import { OIDC_CONFIG } from '../config/oidc.config';

/**
 * wraps `OAuthService` (Authorization Code Flow + PKCE, brief: "no implicit flow", "no
 * password grant", "no implementes OAuth2 manual") - this class never parses or validates a JWT
 * signature itself; `angular-oauth2-oidc` does that against Keycloak's real JWKS. Role/authority
 * information read here (`roles`) is exposed purely for UX (hiding nav items a user has no access
 * to) - the backend/gateway always re-checks authorization independently on every request, per the
 * brief's explicit instruction that the frontend must never be trusted for real authorization
 * decisions.
 */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly authenticated = signal(false);
  private readonly claims = signal<Record<string, unknown> | null>(null);
  private readonly initializationFailed = signal(false);
  private requestedUrl: string | null = null;

  readonly isAuthenticated = computed(() => this.authenticated());
  /** (F33-007): true when OIDC discovery could not be reached - see `initialize`. */
  readonly identityProviderUnavailable = this.initializationFailed.asReadonly();
  readonly username = computed(() => (this.claims()?.['preferred_username'] as string | undefined) ?? null);
  readonly roles = computed<ReadonlySet<string>>(() => new Set(this.realmRoles()));

  constructor(private readonly oauthService: OAuthService) {
    this.oauthService.configure(OIDC_CONFIG);
    // `events` is an infinite subject: it emits for every token refresh, silent renew and
    // session change for as long as the library lives. Tying it to this service's lifetime
    // keeps the teardown deterministic instead of relying on the service never being
    // destroyed, which is exactly the assumption that breaks in tests.
    this.oauthService.events
      .pipe(takeUntilDestroyed(inject(DestroyRef)))
      .subscribe(() => this.refreshState());
  }

  /**
   * Loads Keycloak's OIDC discovery document and completes an in-flight Authorization Code
   * callback if the browser just returned from Keycloak's login page - called once from an
   * `APP_INITIALIZER` (see `app.config.ts`) so routing/guards never race a not-yet-configured
   * `OAuthService`.
   */
  async initialize(): Promise<void> {
    try {
      await this.oauthService.loadDiscoveryDocumentAndTryLogin();
    }
    catch (error) {
      // this used to propagate. It runs inside `provideAppInitializer`, so the
      // rejection aborted the bootstrap and the browser showed a completely blank page whose only
      // trace was "error loading discovery document" in the console. A browser that cannot reach
      // Keycloak is an ordinary condition - the identity service is down, or on a network the
      // browser cannot route to - and must produce a readable screen, not nothing at all. `App`
      // renders it from the signal below.
      console.error('OIDC discovery failed - the identity service could not be reached', error);
      this.initializationFailed.set(true);
      return;
    }
    if (this.oauthService.hasValidAccessToken()) {
      this.oauthService.setupAutomaticSilentRefresh();
    }
    this.captureRequestedUrl();
    this.removeCallbackQueryParameters();
    this.refreshState();
  }

  /**
   * `targetUrl` is round-tripped through the authorization request's `state`
   * parameter, so a user who deep-linked to `/audit` and had to sign in arrives back at `/audit`.
   * Previously every login landed on `/assistant` regardless of what had been asked for, because
   * `redirectUri` is the application root and nothing remembered the original destination.
   */
  login(targetUrl?: string): void {
    this.oauthService.initCodeFlow(targetUrl ? encodeURIComponent(targetUrl) : undefined);
  }

  /**
   * The route this session asked for before being sent to sign in, if any. Consumed once - a
   * stored destination that survived its own navigation would hijack later ones.
   */
  consumeRequestedUrl(): string | null {
    const target = this.requestedUrl;
    this.requestedUrl = null;
    return target;
  }

  logout(): void {
    this.oauthService.logOut();
  }

  getAccessToken(): string | null {
    return this.oauthService.hasValidAccessToken() ? this.oauthService.getAccessToken() : null;
  }

  hasAnyRole(...roles: string[]): boolean {
    const granted = this.roles();
    return roles.some((role) => granted.has(role));
  }

  private captureRequestedUrl(): void {
    const state = this.oauthService.state;
    if (!state) {
      return;
    }
    const decoded = decodeURIComponent(state);
    // Only an in-application path is ever honoured. `state` comes back through the browser's
    // address bar, so treating it as a navigation target without this check would turn it into an
    // open-redirect primitive.
    this.requestedUrl = decoded.startsWith('/') && !decoded.startsWith('//') ? decoded : null;
  }

  /**
   * Keycloak appends `iss` (and `session_state`) alongside the `code`/`state`
   * it hands back. The library consumes its own two but leaves the rest, so the address bar kept
   * reading `/?iss=http%3A%2F%2Flocalhost%3A8180%2Frealms%2Finsurance-ai` for the whole session -
   * an unshareable URL exposing internal topology for no reason. Replaced rather than pushed: the
   * callback URL must not become a history entry a Back button can return to.
   */
  private removeCallbackQueryParameters(): void {
    if (typeof window === 'undefined' || !window.location.search) {
      return;
    }
    const params = new URLSearchParams(window.location.search);
    for (const name of ['code', 'state', 'session_state', 'iss']) {
      params.delete(name);
    }
    const query = params.toString();
    window.history.replaceState(
      null,
      '',
      window.location.pathname + (query ? `?${query}` : '') + window.location.hash,
    );
  }

  private refreshState(): void {
    const valid = this.oauthService.hasValidAccessToken();
    this.authenticated.set(valid);
    this.claims.set(valid ? this.decodeAccessTokenClaims() : null);
  }

  /**
   * Decodes the access token's payload for UX purposes only (see class Javadoc-equivalent
   * comment above) - not signature verification, which `angular-oauth2-oidc` already performed
   * against Keycloak's real JWKS before this token was ever accepted as valid.
   */
  private decodeAccessTokenClaims(): Record<string, unknown> | null {
    const token = this.oauthService.getAccessToken();
    if (!token) {
      return null;
    }
    const payload = token.split('.')[1];
    if (!payload) {
      return null;
    }
    try {
      const normalized = payload.replace(/-/g, '+').replace(/_/g, '/');
      return JSON.parse(atob(normalized)) as Record<string, unknown>;
    } catch {
      return null;
    }
  }

  private realmRoles(): string[] {
    const realmAccess = this.claims()?.['realm_access'] as { roles?: string[] } | undefined;
    return realmAccess?.roles ?? [];
  }
}
