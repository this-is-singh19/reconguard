import { Component, OnInit, inject, signal } from '@angular/core';
import { ManagementApiService } from '../api/management-api.service';
import { PageResponse, ReconciliationView } from '../api/models';

@Component({
  selector: 'rg-reconciliations',
  standalone: true,
  template: `
    <h2>Reconciliations (failures first)</h2>
    @if (error()) { <p style="color:#b00020">{{ error() }}</p> }
    <table>
      <thead><tr><th>Order</th><th>Type</th><th>Status</th><th>Amount</th><th>Event time</th></tr></thead>
      <tbody>
        @for (r of page()?.content ?? []; track r.id) {
          <tr><td>{{ r.orderId }}</td><td>{{ r.type }}</td><td>{{ r.status }}</td>
              <td>{{ r.amount }} {{ r.currency }}</td><td>{{ r.eventTimestamp }}</td></tr>
        }
      </tbody>
    </table>
  `,
})
export class ReconciliationsComponent implements OnInit {
  private readonly api = inject(ManagementApiService);
  readonly page = signal<PageResponse<ReconciliationView> | null>(null);
  readonly error = signal<string | null>(null);

  ngOnInit(): void {
    this.api.listReconciliations({ status: 'FAILED', size: 50 }).subscribe({
      next: p => this.page.set(p),
      error: e => this.error.set(`Failed to load: ${e.status ?? ''} ${e.statusText ?? ''}`),
    });
  }
}
