import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { AuthService } from '../auth/auth.service';

@Component({
  selector: 'rg-login',
  standalone: true,
  imports: [FormsModule],
  template: `
    <h2>Sign in</h2>
    <form (ngSubmit)="submit()" style="display:flex;flex-direction:column;gap:8px;max-width:320px">
      <label>Username <input name="username" [(ngModel)]="username" required autocomplete="username"></label>
      <label>Password <input name="password" type="password" [(ngModel)]="password" required autocomplete="current-password"></label>
      <button type="submit" [disabled]="busy()">Sign in</button>
    </form>
    @if (error()) { <p style="color:#b00020">{{ error() }}</p> }
  `,
})
export class LoginComponent {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  username = '';
  password = '';
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);

  submit(): void {
    this.busy.set(true);
    this.error.set(null);
    this.auth.login(this.username, this.password).subscribe({
      next: () => { this.busy.set(false); this.router.navigateByUrl('/reconciliations'); },
      error: e => {
        this.busy.set(false);
        this.error.set(`Login failed: ${e.status ?? ''} ${e.statusText ?? ''}`);
      },
    });
  }
}
