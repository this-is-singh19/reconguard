import { TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ManagementApiService } from './management-api.service';
import { authInterceptor } from './auth.interceptor';
import { environment } from './environment';

describe('ManagementApiService', () => {
  let api: ManagementApiService;
  let http: HttpTestingController;
  const base = environment.apiBaseUrl;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withInterceptors([authInterceptor])), provideHttpClientTesting()],
    });
    api = TestBed.inject(ManagementApiService);
    http = TestBed.inject(HttpTestingController);
    sessionStorage.clear();
  });

  afterEach(() => http.verify());

  it('lists suggestions with status and size query params', () => {
    api.listSuggestions({ status: 'NEEDS_REVIEW', size: 20 }).subscribe();
    const req = http.expectOne(r => r.url === `${base}/suggestions`);
    expect(req.request.method).toBe('GET');
    expect(req.request.params.get('status')).toBe('NEEDS_REVIEW');
    expect(req.request.params.get('size')).toBe('20');
    req.flush([]);
  });

  it('omits empty suggestion filters', () => {
    api.listSuggestions().subscribe();
    const req = http.expectOne(r => r.url === `${base}/suggestions`);
    expect(req.request.params.keys()).toEqual([]);
    req.flush([]);
  });

  it('posts accept/reject feedback for a suggestion id', () => {
    api.submitSuggestionFeedback('sug-1', { verdict: 'ACCEPTED' }).subscribe();
    const req = http.expectOne(`${base}/suggestions/sug-1/feedback`);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ verdict: 'ACCEPTED' });
    req.flush(null, { status: 204, statusText: 'No Content' });
  });

  it('approves a failure pattern with category and recommended action', () => {
    const body = { patternName: 'p', description: 'd', category: 'TIMING', recommendedAction: 'retry' };
    api.approveFailurePattern(7, body).subscribe();
    const req = http.expectOne(`${base}/failure-patterns/7/approve`);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(body);
    req.flush({});
  });

  it('filters failure patterns by status', () => {
    api.listFailurePatterns('PENDING').subscribe();
    const req = http.expectOne(r => r.url === `${base}/failure-patterns`);
    expect(req.request.params.get('status')).toBe('PENDING');
    req.flush([]);
  });

  it('reads the reconciliation summary', () => {
    api.summary().subscribe(s => expect(s.total).toBe(3));
    http.expectOne(`${base}/metrics/summary`).flush({ tenantId: 't1', total: 3, byStatus: { FAILED: 1 } });
  });

  it('attaches the bearer token from sessionStorage', () => {
    sessionStorage.setItem('rg.token', 'abc');
    api.summary().subscribe();
    const req = http.expectOne(`${base}/metrics/summary`);
    expect(req.request.headers.get('Authorization')).toBe('Bearer abc');
    req.flush({ tenantId: 't1', total: 0, byStatus: {} });
  });
});
