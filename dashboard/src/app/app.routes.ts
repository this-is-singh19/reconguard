import { Routes } from '@angular/router';
import { authGuard } from './auth/auth.guard';

export const routes: Routes = [
  {
    path: 'login',
    loadComponent: () => import('./pages/login.component').then(m => m.LoginComponent),
  },
  { path: '', pathMatch: 'full', redirectTo: 'reconciliations' },
  {
    path: 'reconciliations',
    canActivate: [authGuard],
    loadComponent: () => import('./pages/reconciliations.component').then(m => m.ReconciliationsComponent),
  },
  {
    path: 'anomalies',
    canActivate: [authGuard],
    loadComponent: () => import('./pages/anomalies.component').then(m => m.AnomaliesComponent),
  },
  {
    path: 'failure-patterns',
    canActivate: [authGuard],
    loadComponent: () => import('./pages/failure-patterns.component').then(m => m.FailurePatternsComponent),
  },
  {
    path: 'suggestions',
    canActivate: [authGuard],
    loadComponent: () => import('./pages/suggestions.component').then(m => m.SuggestionsComponent),
  },
  {
    path: 'summary',
    canActivate: [authGuard],
    loadComponent: () => import('./pages/summary.component').then(m => m.SummaryComponent),
  },
  { path: '**', redirectTo: 'reconciliations' },
];
