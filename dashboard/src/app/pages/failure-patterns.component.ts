import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ManagementApiService } from '../api/management-api.service';
import { ApproveRequest, FailurePatternProposal } from '../api/models';

@Component({
  selector: 'rg-failure-patterns',
  standalone: true,
  imports: [FormsModule],
  template: `
    <h2>Failure patterns</h2>
    @if (error()) { <p style="color:#b00020">{{ error() }}</p> }
    <table>
      <thead><tr><th>Pattern</th><th>Status</th><th>Cluster size</th><th>Description</th><th></th></tr></thead>
      <tbody>
        @for (p of items(); track p.id) {
          <tr><td>{{ p.patternName }}</td><td>{{ p.status }}</td><td>{{ p.clusterSize }}</td>
              <td>{{ p.description }}</td>
              <td>@if (p.status === 'PENDING') {
                    <button (click)="startApprove(p)">Approve</button>
                    <button (click)="reject(p)">Reject</button>
                  }</td></tr>
          @if (editing()?.id === p.id) {
            <tr><td colspan="5">
              <form (ngSubmit)="submitApprove(p)" style="display:flex;flex-direction:column;gap:8px;max-width:520px">
                <label>Pattern name <input name="patternName" [(ngModel)]="form.patternName" required></label>
                <label>Description <input name="description" [(ngModel)]="form.description" required></label>
                <label>Category <input name="category" [(ngModel)]="form.category" required maxlength="64"></label>
                <label>Recommended action <input name="recommendedAction" [(ngModel)]="form.recommendedAction" required></label>
                <div>
                  <button type="submit" [disabled]="busy()">Confirm approve</button>
                  <button type="button" (click)="cancelApprove()">Cancel</button>
                </div>
              </form>
            </td></tr>
          }
        }
      </tbody>
    </table>
  `,
})
export class FailurePatternsComponent implements OnInit {
  private readonly api = inject(ManagementApiService);
  readonly items = signal<FailurePatternProposal[]>([]);
  readonly error = signal<string | null>(null);
  readonly editing = signal<FailurePatternProposal | null>(null);
  readonly busy = signal(false);
  form: ApproveRequest = this.emptyForm();

  ngOnInit(): void { this.load(); }

  startApprove(p: FailurePatternProposal): void {
    this.form = { patternName: p.patternName, description: p.description, category: '', recommendedAction: '' };
    this.editing.set(p);
  }

  cancelApprove(): void {
    this.editing.set(null);
  }

  submitApprove(p: FailurePatternProposal): void {
    this.busy.set(true);
    this.api.approveFailurePattern(p.id, { ...this.form }).subscribe({
      next: () => { this.busy.set(false); this.editing.set(null); this.load(); },
      error: e => { this.busy.set(false); this.fail(e); },
    });
  }

  reject(p: FailurePatternProposal): void {
    this.api.rejectFailurePattern(p.id).subscribe({ next: () => this.load(), error: e => this.fail(e) });
  }

  private load(): void {
    this.api.listFailurePatterns().subscribe({ next: i => this.items.set(i), error: e => this.fail(e) });
  }

  private emptyForm(): ApproveRequest {
    return { patternName: '', description: '', category: '', recommendedAction: '' };
  }

  private fail(e: { status?: number; statusText?: string }): void {
    this.error.set(`Request failed: ${e.status ?? ''} ${e.statusText ?? ''}`);
  }
}
