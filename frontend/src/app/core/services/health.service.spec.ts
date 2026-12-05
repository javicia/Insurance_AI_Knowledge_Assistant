import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideHttpClient } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';

import { HealthService } from './health.service';
import type { HealthState } from '../models/health.model';

describe('HealthService', () => {
  let service: HealthService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(HealthService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => httpMock.verify());

  const checkAgainst = (
    body: string | Record<string, unknown>,
    headers: Record<string, string>,
  ): HealthState | undefined => {
    let state: HealthState | undefined;
    service.check().subscribe((value) => (state = value));
    httpMock.expectOne('/api/health').flush(body, { headers });
    return state;
  };

  it('queries the gateway-published /api/health, not the actuator path directly', () => {
    service.check().subscribe();
    const req = httpMock.expectOne('/api/health');
    expect(req.request.method).toBe('GET');
    req.flush({ status: 'UP' }, { headers: { 'Content-Type': 'application/json' } });
  });

  it('reports UP for a JSON health body', () => {
    expect(checkAgainst({ status: 'UP' }, { 'Content-Type': 'application/json' })).toBe('UP');
  });

  // The media type the real backend actually sends. Asserting only `application/json` passed the
  // unit test while failing against the deployment.
  it('accepts the actuator own JSON media type', () => {
    const headers = { 'Content-Type': 'application/vnd.spring-boot.actuator.v3+json' };
    expect(checkAgainst({ status: 'UP' }, headers)).toBe('UP');
  });

  it('reports DOWN for a JSON health body reporting DOWN', () => {
    expect(checkAgainst({ status: 'DOWN' }, { 'Content-Type': 'application/json' })).toBe('DOWN');
  });

  // F33-003: the defect itself. A misrouted request reached the Angular bundle and got
  // index.html with HTTP 200; a 200 must not be read as evidence of a healthy backend, and
  // "cannot tell" must not be reported as "backend is down".
  it('reports UNKNOWN when a 200 carries HTML instead of JSON', () => {
    expect(checkAgainst('<!doctype html><html></html>', { 'Content-Type': 'text/html' })).toBe(
      'UNKNOWN',
    );
  });

  it('reports UNKNOWN for JSON without a recognised status', () => {
    expect(checkAgainst({ state: 'fine' }, { 'Content-Type': 'application/json' })).toBe('UNKNOWN');
  });

  it('reports DOWN when the request fails', () => {
    let state: HealthState | undefined;
    service.check().subscribe((value) => (state = value));
    httpMock.expectOne('/api/health').flush(
      { status: 'DOWN' },
      { status: 503, statusText: 'Service Unavailable' },
    );
    expect(state).toBe('DOWN');
  });
});
