import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, catchError, map, of } from 'rxjs';

import { API_BASE_URL } from '../config/api.config';
import type { HealthResponse, HealthState } from '../models/health.model';

const KNOWN_STATES: readonly HealthState[] = ['UP', 'DOWN'];

/**
 * Consumes `GET /api/health`, the single health endpoint the gateway publishes (it rewrites onto
 * the backend's own `/actuator/health`). The header status indicator reflects this real check,
 * never an assumed/hardcoded "operational" claim (brief section 63).
 *
 * <p>FASE 34 (F33-003): this used to call `/actuator/health` directly, which no edge route
 * matched - the WAF handed the path to `location /`, the Angular app, so the browser received
 * `index.html` with HTTP 200 and the badge read "AI System Unavailable" permanently even against
 * a perfectly healthy backend. Hence the two changes below: the path, and not trusting a 200.
 */
@Injectable({ providedIn: 'root' })
export class HealthService {
  private readonly http = inject(HttpClient);

  check(): Observable<HealthState> {
    return this.http.get<HealthResponse>(`${API_BASE_URL}/health`, { observe: 'response' }).pipe(
      map((response) => {
        // A 200 is not evidence of health on its own: whatever served this may not be the backend
        // at all. Only a JSON body carrying a status we recognise counts, so a misrouted HTML page
        // reports UNKNOWN (indicator unavailable) rather than DOWN (backend down) - different
        // faults that an operator must be able to tell apart.
        // Any JSON media type, not the literal `application/json`: the backend's actuator answers
        // `application/vnd.spring-boot.actuator.v3+json`. Checking for the exact type was wrong and
        // only showed up when the fixed route was exercised end to end through the WAF.
        const contentType = response.headers.get('Content-Type') ?? '';
        if (!/\bjson\b/i.test(contentType)) {
          return 'UNKNOWN';
        }
        const status = response.body?.status;
        return status && KNOWN_STATES.includes(status) ? status : 'UNKNOWN';
      }),
      catchError(() => of<HealthState>('DOWN')),
    );
  }
}
