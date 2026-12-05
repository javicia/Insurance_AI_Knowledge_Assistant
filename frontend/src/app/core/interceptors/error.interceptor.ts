import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, throwError } from 'rxjs';

import { AuthService } from '../auth/auth.service';
import { TRACE_ID_HEADER } from '../config/api.config';
import type { ApiError, ErrorResponse } from '../models/api-error.model';
import { TraceContextService } from '../services/trace-context.service';

function isErrorResponseShape(body: unknown): body is ErrorResponse {
  if (typeof body !== 'object' || body === null) {
    return false;
  }
  const candidate = body as Record<string, unknown>;
  return typeof candidate['code'] === 'string' && typeof candidate['message'] === 'string';
}

/**
 * User-facing fallback messages for HTTP statuses whose body did not match {@link ErrorResponse}
 * - covers both genuine transport failures (status 0, a proxy/network
 * error with no JSON body at all) and any endpoint whose failure bypasses GlobalExceptionHandler
 * (e.g. a malformed query parameter rejected by Spring's own default error handling, which
 * returns a differently-shaped body). GlobalExceptionHandler-produced errors (422/502/503/500)
 * always carry a real `message` and take the {@link isErrorResponseShape} branch instead - these
 * are only ever seen for the cases the backend's own error contract does not cover.
 */
const FALLBACK_MESSAGES: Readonly<Record<number, string>> = {
  0: 'Unable to reach the server. Check your connection and try again.',
  400: 'The request could not be understood by the server.',
  401: 'Authentication is required for this action.',
  403: 'You do not have permission to perform this action.',
  404: 'The requested resource was not found.',
  408: 'The request timed out. Please try again.',
  409: 'The request could not be completed due to a conflict.',
  422: 'The request could not be processed.',
  429: 'Too many requests. Please wait a moment and try again.',
  500: 'Something went wrong on our end.',
  502: 'The upstream AI provider rejected the request.',
  503: 'The service is temporarily unavailable. Please try again shortly.',
  504: 'The upstream service took too long to respond.',
};

/**
 * FASE 34 (F33-012). Two very different 403s were indistinguishable to a user. The backend's own
 * body carries an accurate but developer-facing sentence ("authenticated principal does not have
 * the required authority..."), which was shown verbatim; a request stopped by ModSecurity at the
 * edge never reaches the backend and so has no JSON body at all, fell to the generic fallback, and
 * read "You do not have permission to perform this action" - blaming the user's role for what was
 * a rejected payload. The presence of the backend's own error contract is what distinguishes them.
 */
function forbiddenError(body: unknown, headerTraceId: string | null): ApiError {
  if (isErrorResponseShape(body)) {
    return {
      status: 403,
      code: body.code,
      message: 'Your role does not grant access to this. Nothing was changed.',
      traceId: body.traceId,
    };
  }
  return {
    status: 403,
    code: 'EDGE_REQUEST_BLOCKED',
    message:
      'The request was blocked by the security filter before reaching the application. This is '
      + 'about the content of the request, not about your permissions.',
    traceId: headerTraceId,
  };
}

/**
 * Normalizes every failed HTTP call into an {@link ApiError} - never
 * a raw stack trace, Java exception name, or SQL error reaches a component, whether the failure
 * came from GlobalExceptionHandler's real {@link ErrorResponse} contract or a transport-level
 * failure that never reached the backend at all.
 */
export const errorInterceptor: HttpInterceptorFn = (req, next) => {
  const traceContext = inject(TraceContextService);
  const authService = inject(AuthService);

  return next(req).pipe(
    catchError((error: unknown) => {
      if (!(error instanceof HttpErrorResponse)) {
        return throwError(() => error);
      }

      if (error.status === 401 && authService.isAuthenticated()) {
        // A previously-valid session's access token was rejected mid-use (expired, revoked, or
        // Keycloak restarted) - re-authenticating is the only correct recovery, not silently
        // retrying the same request with the same now-invalid token.
        authService.login();
      }

      const headerTraceId = error.headers.get(TRACE_ID_HEADER);
      const body: unknown = error.error;

      const apiError: ApiError = error.status === 403 ? forbiddenError(body, headerTraceId) : {
        ...(isErrorResponseShape(body)
            ? { code: body.code, message: body.message, traceId: body.traceId }
            : {
                code: error.status === 0 ? 'NETWORK_ERROR' : `HTTP_${error.status}`,
                message: FALLBACK_MESSAGES[error.status] ?? 'Something went wrong.',
                traceId: headerTraceId,
              }),
        status: error.status,
      };

      traceContext.record(apiError.traceId);
      return throwError(() => apiError);
    }),
  );
};
