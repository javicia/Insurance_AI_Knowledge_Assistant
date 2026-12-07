import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import { API_BASE_URL } from '../config/api.config';
import type { BenchmarkRunSummaryResponse, EvaluationRunResponse } from '../models/evaluation.model';

/** Consumes exactly the endpoints of EvaluationController (`/api/evaluation/**`). */
@Injectable({ providedIn: 'root' })
export class EvaluationService {
  private readonly http = inject(HttpClient);

  runBuiltInDataset(): Observable<EvaluationRunResponse> {
    return this.http.post<EvaluationRunResponse>(`${API_BASE_URL}/evaluation/runs`, null);
  }

  getById(id: string): Observable<EvaluationRunResponse> {
    return this.http.get<EvaluationRunResponse>(`${API_BASE_URL}/evaluation/runs/${encodeURIComponent(id)}`);
  }

  /**
   * FASE 35 (bloque 7): the full-dataset measurement. Answers 204 with an empty body when no
   * benchmark has ever been recorded, which RxJS surfaces as `null` - that is "not measured",
   * and the screen must say so rather than render zeros.
   */
  latestBenchmarkRun(): Observable<BenchmarkRunSummaryResponse | null> {
    return this.http.get<BenchmarkRunSummaryResponse | null>(
      `${API_BASE_URL}/evaluation/benchmark/latest`,
    );
  }

  listRecent(limit = 20): Observable<EvaluationRunResponse[]> {
    const params = new HttpParams().set('limit', limit);
    return this.http.get<EvaluationRunResponse[]>(`${API_BASE_URL}/evaluation/runs/recent`, { params });
  }
}
