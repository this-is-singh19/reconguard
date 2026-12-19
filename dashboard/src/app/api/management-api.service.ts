import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from './environment';
import {
  AnomalyPage, ApproveRequest, FailurePatternProposal, PageResponse, ReconciliationQuery,
  ReconciliationView, SuggestionFeedbackRequest, SuggestionQuery, SuggestionRow, SummaryResponse,
} from './models';

@Injectable({ providedIn: 'root' })
export class ManagementApiService {
  private readonly http = inject(HttpClient);
  private readonly base = environment.apiBaseUrl;

  listReconciliations(q: ReconciliationQuery = {}): Observable<PageResponse<ReconciliationView>> {
    let params = new HttpParams();
    for (const [k, v] of Object.entries(q)) {
      if (v !== undefined && v !== null && v !== '') params = params.set(k, String(v));
    }
    return this.http.get<PageResponse<ReconciliationView>>(`${this.base}/reconciliations`, { params });
  }

  getReconciliation(id: string): Observable<ReconciliationView> {
    return this.http.get<ReconciliationView>(`${this.base}/reconciliations/${encodeURIComponent(id)}`);
  }

  resolveReconciliation(id: string): Observable<ReconciliationView> {
    return this.http.post<ReconciliationView>(`${this.base}/reconciliations/${encodeURIComponent(id)}/resolve`, {});
  }

  summary(): Observable<SummaryResponse> {
    return this.http.get<SummaryResponse>(`${this.base}/metrics/summary`);
  }

  listAnomalies(page = 0, size = 50): Observable<AnomalyPage> {
    return this.http.get<AnomalyPage>(`${this.base}/anomalies`, { params: { page, size } });
  }

  listFailurePatterns(status?: string): Observable<FailurePatternProposal[]> {
    const params = status ? new HttpParams().set('status', status) : new HttpParams();
    return this.http.get<FailurePatternProposal[]>(`${this.base}/failure-patterns`, { params });
  }

  approveFailurePattern(id: number, body: ApproveRequest): Observable<FailurePatternProposal> {
    return this.http.post<FailurePatternProposal>(`${this.base}/failure-patterns/${id}/approve`, body);
  }

  rejectFailurePattern(id: number): Observable<FailurePatternProposal> {
    return this.http.post<FailurePatternProposal>(`${this.base}/failure-patterns/${id}/reject`, {});
  }

  listSuggestions(q: SuggestionQuery = {}): Observable<SuggestionRow[]> {
    let params = new HttpParams();
    if (q.status) params = params.set('status', q.status);
    if (q.size !== undefined) params = params.set('size', q.size);
    return this.http.get<SuggestionRow[]>(`${this.base}/suggestions`, { params });
  }

  submitSuggestionFeedback(suggestionId: string, body: SuggestionFeedbackRequest): Observable<void> {
    return this.http.post<void>(`${this.base}/suggestions/${encodeURIComponent(suggestionId)}/feedback`, body);
  }
}
