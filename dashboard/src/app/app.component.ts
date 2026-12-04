import { Component } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';

@Component({
  selector: 'rg-root',
  standalone: true,
  imports: [RouterOutlet, RouterLink, RouterLinkActive],
  template: `
    <header style="padding:10px 16px;background:#14213d;color:#fff">
      <strong>ReconGuard</strong>
      <nav style="display:inline-flex;gap:16px;margin-left:24px">
        <a routerLink="/reconciliations" routerLinkActive="active" style="color:#fff">Reconciliations</a>
        <a routerLink="/anomalies" routerLinkActive="active" style="color:#fff">Anomalies</a>
        <a routerLink="/failure-patterns" routerLinkActive="active" style="color:#fff">Failure patterns</a>
      </nav>
    </header>
    <main style="padding:16px"><router-outlet /></main>
  `,
})
export class AppComponent {}
