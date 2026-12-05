/**
 * FASE 34 (F33-005). The one place that says which realm role may reach which screen. The sidebar,
 * the route guard and the post-login landing route all read this list, so they cannot disagree -
 * the audit found all four roles seeing all five menu entries, every route reachable by anyone
 * authenticated, and every role landing on `/assistant` even when it could not use it.
 *
 * <p>The role sets mirror the backend's own rules exactly: `JwtAuthoritiesConverter` maps each
 * realm role to authorities, and `SecurityConfiguration` requires one authority per endpoint
 * family. Expressed here in terms of realm roles because that is what the access token carries.
 *
 * <p><b>This is UX, not authorization.</b> The backend and gateway re-check every request
 * independently; hiding a link removes no capability. The point is that a user is not invited into
 * a screen whose every request will be refused - which is what made the 403s in F33-004 look like
 * empty data.
 */
export interface AppSection {
  readonly path: string;
  readonly label: string;
  readonly icon: string;
  /** Any one of these realm roles grants the screen. */
  readonly roles: readonly string[];
}

export const APP_SECTIONS: readonly AppSection[] = [
  // CHAT_READ
  { path: '/assistant', label: 'AI Assistant', icon: 'forum', roles: ['AI_USER'] },
  // DOCUMENT_UPLOAD
  { path: '/documents', label: 'Documents', icon: 'description', roles: ['AI_USER'] },
  // GOVERNANCE_READ - AI_USER included deliberately: AI Act Article 50 transparency means any
  // user may see what the system is, not just administrators (JwtAuthoritiesConverter says the
  // same thing, and is the rule that actually enforces it).
  {
    path: '/governance',
    label: 'Governance',
    icon: 'verified_user',
    roles: ['AI_USER', 'AI_GOVERNANCE_ADMIN'],
  },
  // AUDIT_READ
  { path: '/audit', label: 'Audit', icon: 'fact_check', roles: ['AI_AUDITOR'] },
  // EVALUATION_READ
  { path: '/evaluation', label: 'Evaluation', icon: 'insights', roles: ['AI_EVALUATION_ADMIN'] },
];

export const NO_ACCESS_PATH = '/no-access';

export function sectionFor(path: string): AppSection | undefined {
  const normalized = path.startsWith('/') ? path : `/${path}`;
  return APP_SECTIONS.find((section) => section.path === normalized);
}
