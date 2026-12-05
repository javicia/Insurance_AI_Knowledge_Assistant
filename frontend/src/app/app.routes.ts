import { Routes } from '@angular/router';

import { authGuard, landingGuard, sectionAccessGuard } from './core/auth/auth.guard';

/**
 * FASE 34 (F33-005): every screen also passes `sectionAccessGuard`, and `/` resolves per role
 * instead of sending everyone to the assistant. The role-to-screen map lives in
 * `core/auth/app-sections.ts`, shared with the sidebar - see that file for why this is UX only.
 */
export const routes: Routes = [
  { path: '', pathMatch: 'full', canActivate: [authGuard, landingGuard], children: [] },
  {
    path: 'assistant',
    canActivate: [authGuard, sectionAccessGuard],
    loadComponent: () => import('./features/assistant/pages/assistant-page/assistant-page').then((m) => m.AssistantPage),
    title: 'AI Assistant · Insurance AI Assistant',
  },
  {
    path: 'documents',
    canActivate: [authGuard, sectionAccessGuard],
    loadComponent: () => import('./features/documents/pages/documents-page/documents-page').then((m) => m.DocumentsPage),
    title: 'Documents · Insurance AI Assistant',
  },
  {
    path: 'governance',
    canActivate: [authGuard, sectionAccessGuard],
    loadComponent: () => import('./features/governance/pages/governance-page/governance-page').then((m) => m.GovernancePage),
    title: 'Governance · Insurance AI Assistant',
  },
  {
    path: 'audit',
    canActivate: [authGuard, sectionAccessGuard],
    loadComponent: () => import('./features/audit/pages/audit-page/audit-page').then((m) => m.AuditPage),
    title: 'Audit · Insurance AI Assistant',
  },
  {
    path: 'evaluation',
    canActivate: [authGuard, sectionAccessGuard],
    loadComponent: () => import('./features/evaluation/pages/evaluation-page/evaluation-page').then((m) => m.EvaluationPage),
    title: 'Evaluation · Insurance AI Assistant',
  },
  {
    path: 'no-access',
    canActivate: [authGuard],
    loadComponent: () => import('./features/access/no-access-page/no-access-page').then((m) => m.NoAccessPage),
    title: 'No access · Insurance AI Assistant',
  },
  // An unknown path resolves through the landing rule rather than hard-coding `/assistant`,
  // which three of the four roles cannot use.
  { path: '**', redirectTo: '' },
];
