import { Component, OnInit, inject, signal } from '@angular/core';
import { ManagementApiService } from '../api/management-api.service';
import { SummaryResponse } from '../api/models';

@Component({
  selector: 'rg-summary',
  standalone: true,
  template: `
    <h2>Reconciliation summary</h2>
    @if (error()) { <p style="color:#b00020">{{ error() }}</p> }
    @if (summary(); as s) {
      <p>Tenant <strong>{{ s.tenantId }}</strong> · total <strong data-testid="total">{{ s.total }}</strong></p>
      <table>
        <thead><tr><th>Status</th><th>Count</th><th>Share</th></tr></thead>
        <tbody>
          @for (row of rows(); track row.status) {
            <tr>
              <td>{{ row.status }}</td>
              <td>{{ row.count }}</td>
              <td><div [style.width.%]="row.percent" style="background:#1565c0;height:10px;border-radius:4px;min-width:2px"></div></td>
            </tr>
          }
        </tbody>
      </table>
    }
  `,
})
export class SummaryComponent implements OnInit {
  private readonly api = inject(ManagementApiService);
  readonly summary = signal<SummaryResponse | null>(null);
  readonly error = signal<string | null>(null);

  ngOnInit(): void {
    this.api.summary().subscribe({
      next: s => this.summary.set(s),
      error: e => this.error.set(`Failed to load: ${e.status ?? ''} ${e.statusText ?? ''}`),
    });
  }

  /** Status rows with their share of the total (percent, 0-100). */
  rows(): { status: string; count: number; percent: number }[] {
    const s = this.summary();
    if (!s) return [];
    return Object.entries(s.byStatus).map(([status, count]) => ({
      status,
      count,
      percent: s.total > 0 ? Math.round((count / s.total) * 100) : 0,
    }));
  }
}
