import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { SuggestionsComponent, TIER_COLORS } from './suggestions.component';
import { SummaryComponent } from './summary.component';
import { environment } from '../api/environment';
import { SuggestionRow } from '../api/models';

const base = environment.apiBaseUrl;

const row = (over: Partial<SuggestionRow> = {}): SuggestionRow => ({
  suggestionId: 's-1', transactionId: 'tx-1', status: 'NEEDS_REVIEW', confidenceScore: 0.61, matchedIssueId: null,
  reasoning: 'r', suggestedAction: 'check', autoApplied: false, verdict: null, createdAt: null, ...over,
});

describe('SuggestionsComponent', () => {
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('loads suggestions and shows a tier badge colour per tier', () => {
    const fixture = TestBed.createComponent(SuggestionsComponent);
    fixture.detectChanges();
    http.expectOne(r => r.url === `${base}/suggestions`).flush([row(), row({ suggestionId: 's-2', status: 'AUTO_RESOLVED' })]);
    fixture.detectChanges();
    const badges = fixture.nativeElement.querySelectorAll('.tier') as NodeListOf<HTMLElement>;
    expect(badges.length).toBe(2);
    expect(TIER_COLORS['AUTO_RESOLVED']).toBeDefined();
    expect(fixture.componentInstance.color('AUTO_RESOLVED')).toBe(TIER_COLORS['AUTO_RESOLVED']);
    expect(fixture.componentInstance.color('UNKNOWN')).toBe('#616161');
  });

  it('accept posts ACCEPTED and updates the row verdict in place', () => {
    const fixture = TestBed.createComponent(SuggestionsComponent);
    fixture.detectChanges();
    http.expectOne(r => r.url === `${base}/suggestions`).flush([row()]);
    fixture.componentInstance.feedback(row(), 'ACCEPTED');
    http.expectOne(`${base}/suggestions/s-1/feedback`).flush(null, { status: 204, statusText: 'No Content' });
    expect(fixture.componentInstance.items()[0].verdict).toBe('ACCEPTED');
  });
});

describe('SummaryComponent', () => {
  it('computes status shares from the summary response', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(SummaryComponent);
    fixture.detectChanges();
    http.expectOne(`${base}/metrics/summary`).flush({ tenantId: 't1', total: 4, byStatus: { FAILED: 1, MATCHED: 3 } });
    fixture.detectChanges();
    expect(fixture.componentInstance.rows()).toEqual([
      { status: 'FAILED', count: 1, percent: 25 },
      { status: 'MATCHED', count: 3, percent: 75 },
    ]);
    expect(fixture.nativeElement.querySelector('[data-testid="total"]').textContent).toContain('4');
    http.verify();
  });
});
