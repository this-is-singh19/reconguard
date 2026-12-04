import { Component, OnInit, inject, signal } from '@angular/core';
import { ManagementApiService } from '../api/management-api.service';
import { AnomalyPage } from '../api/models';

@Component({
  selector: 'rg-anomalies',
  standalone: true,
  template: `
    <h2>Anomalies</h2>
    @if (error()) { <p style="color:#b00020">{{ error() }}</p> }
    <table>
      <thead><tr><th>Detected</th><th>Kind</th><th>Severity</th><th>Score</th><th>Details</th></tr></thead>
      <tbody>
        @for (a of page()?.items ?? []; track a.id) {
          <tr><td>{{ a.detectedAt }}</td><td>{{ a.kind }}</td><td>{{ a.severity }}</td>
              <td>{{ a.score }}</td><td>{{ a.details }}</td></tr>
        }
      </tbody>
    </table>
  `,
})
export class AnomaliesComponent implements OnInit {
  private readonly api = inject(ManagementApiService);
  readonly page = signal<AnomalyPage | null>(null);
  readonly error = signal<string | null>(null);

  ngOnInit(): void {
    this.api.listAnomalies().subscribe({
      next: p => this.page.set(p),
      error: e => this.error.set(`Failed to load: ${e.status ?? ''} ${e.statusText ?? ''}`),
    });
  }
}
