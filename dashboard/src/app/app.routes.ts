import { Routes } from '@angular/router';

export const routes: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'reconciliations' },
  {
    path: 'reconciliations',
    loadComponent: () => import('./pages/reconciliations.component').then(m => m.ReconciliationsComponent),
  },
  {
    path: 'anomalies',
    loadComponent: () => import('./pages/anomalies.component').then(m => m.AnomaliesComponent),
  },
  {
    path: 'failure-patterns',
    loadComponent: () => import('./pages/failure-patterns.component').then(m => m.FailurePatternsComponent),
  },
];
