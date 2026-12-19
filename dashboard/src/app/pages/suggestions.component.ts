import { Component, OnInit, inject, signal } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ManagementApiService } from '../api/management-api.service';
import { SuggestionRow } from '../api/models';

/** Tier label -> badge colour. Tiers come from resolution_suggestions.status. */
export const TIER_COLORS: Record<string, string> = {
  AUTO_RESOLVED: '#2e7d32',
  AUTO_CLASSIFIED: '#1565c0',
  NEEDS_REVIEW: '#ef6c00',
};

@Component({
  selector: 'rg-suggestions',
  standalone: true,
  imports: [FormsModule, DecimalPipe],
  template: `
    <h2>AI suggestions</h2>
    <label>Tier
      <select name="status" [(ngModel)]="status" (ngModelChange)="load()">
        <option value="">All</option>
        <option value="AUTO_RESOLVED">AUTO_RESOLVED</option>
        <option value="AUTO_CLASSIFIED">AUTO_CLASSIFIED</option>
        <option value="NEEDS_REVIEW">NEEDS_REVIEW</option>
      </select>
    </label>
    @if (error()) { <p style="color:#b00020">{{ error() }}</p> }
    <table>
      <thead><tr><th>Transaction</th><th>Tier</th><th>Confidence</th><th>Matched issue</th><th>Suggested action</th><th>Verdict</th><th></th></tr></thead>
      <tbody>
        @for (s of items(); track s.suggestionId) {
          <tr data-testid="suggestion-row">
            <td>{{ s.transactionId }}</td>
            <td><span class="tier" [style.background]="color(s.status)"
                      style="color:#fff;border-radius:4px;padding:2px 8px;font-size:12px">{{ s.status }}</span></td>
            <td>{{ s.confidenceScore | number:'1.2-2' }}</td>
            <td>{{ s.matchedIssueId ?? '-' }}</td>
            <td>{{ s.suggestedAction }}</td>
            <td>{{ s.verdict ?? '-' }}</td>
            <td>
              <button type="button" (click)="feedback(s, 'ACCEPTED')" [disabled]="busyId() === s.suggestionId">Accept</button>
              <button type="button" (click)="feedback(s, 'REJECTED')" [disabled]="busyId() === s.suggestionId">Reject</button>
            </td>
          </tr>
        }
      </tbody>
    </table>
  `,
})
export class SuggestionsComponent implements OnInit {
  private readonly api = inject(ManagementApiService);
  status = '';
  readonly items = signal<SuggestionRow[]>([]);
  readonly error = signal<string | null>(null);
  readonly busyId = signal<string | null>(null);

  ngOnInit(): void { this.load(); }

  color(status: string): string {
    return TIER_COLORS[status] ?? '#616161';
  }

  load(): void {
    this.api.listSuggestions({ status: this.status || undefined, size: 50 }).subscribe({
      next: rows => this.items.set(rows),
      error: e => this.fail(e),
    });
  }

  feedback(s: SuggestionRow, verdict: 'ACCEPTED' | 'REJECTED'): void {
    this.busyId.set(s.suggestionId);
    this.api.submitSuggestionFeedback(s.suggestionId, { verdict }).subscribe({
      next: () => {
        this.busyId.set(null);
        this.items.update(rows => rows.map(r => r.suggestionId === s.suggestionId ? { ...r, verdict } : r));
      },
      error: e => { this.busyId.set(null); this.fail(e); },
    });
  }

  private fail(e: { status?: number; statusText?: string }): void {
    this.error.set(`Request failed: ${e.status ?? ''} ${e.statusText ?? ''}`);
  }
}
