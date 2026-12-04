import { Component, OnInit, inject, signal } from '@angular/core';
import { ManagementApiService } from '../api/management-api.service';
import { FailurePatternProposal } from '../api/models';

@Component({
  selector: 'rg-failure-patterns',
  standalone: true,
  template: `
    <h2>Failure patterns</h2>
    @if (error()) { <p style="color:#b00020">{{ error() }}</p> }
    <table>
      <thead><tr><th>Pattern</th><th>Status</th><th>Cluster size</th><th>Description</th><th></th></tr></thead>
      <tbody>
        @for (p of items(); track p.id) {
          <tr><td>{{ p.patternName }}</td><td>{{ p.status }}</td><td>{{ p.clusterSize }}</td>
              <td>{{ p.description }}</td>
              <td>@if (p.status === 'PENDING') { <button (click)="reject(p)">Reject</button> }</td></tr>
        }
      </tbody>
    </table>
  `,
})
export class FailurePatternsComponent implements OnInit {
  private readonly api = inject(ManagementApiService);
  readonly items = signal<FailurePatternProposal[]>([]);
  readonly error = signal<string | null>(null);

  ngOnInit(): void { this.load(); }

  reject(p: FailurePatternProposal): void {
    this.api.rejectFailurePattern(p.id).subscribe({ next: () => this.load(), error: e => this.fail(e) });
  }

  private load(): void {
    this.api.listFailurePatterns().subscribe({ next: i => this.items.set(i), error: e => this.fail(e) });
  }

  private fail(e: { status?: number; statusText?: string }): void {
    this.error.set(`Request failed: ${e.status ?? ''} ${e.statusText ?? ''}`);
  }
}
