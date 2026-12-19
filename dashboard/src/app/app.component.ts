import { Component, inject } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { AuthService } from './auth/auth.service';

@Component({
  selector: 'rg-root',
  standalone: true,
  imports: [RouterOutlet, RouterLink, RouterLinkActive],
  template: `
    <header style="padding:10px 16px;background:#14213d;color:#fff">
      <strong>ReconGuard</strong>
      @if (auth.isLoggedIn()) {
        <nav style="display:inline-flex;gap:16px;margin-left:24px">
          <a routerLink="/summary" routerLinkActive="active" style="color:#fff">Summary</a>
          <a routerLink="/reconciliations" routerLinkActive="active" style="color:#fff">Reconciliations</a>
          <a routerLink="/anomalies" routerLinkActive="active" style="color:#fff">Anomalies</a>
          <a routerLink="/failure-patterns" routerLinkActive="active" style="color:#fff">Failure patterns</a>
          <a routerLink="/suggestions" routerLinkActive="active" style="color:#fff">AI suggestions</a>
        </nav>
        <button type="button" (click)="logout()" style="float:right">Logout</button>
      } @else {
        <a routerLink="/login" style="color:#fff;margin-left:24px">Login</a>
      }
    </header>
    <main style="padding:16px"><router-outlet /></main>
  `,
})
export class AppComponent {
  readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  logout(): void {
    this.auth.logout();
    this.router.navigateByUrl('/login');
  }
}
