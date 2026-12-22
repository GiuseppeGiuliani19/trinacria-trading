import { Routes } from '@angular/router';
import { adminOnly, guestsOnly, membersOnly } from './core/guards';

export const routes: Routes = [
  { path: '', pathMatch: 'full', canActivate: [guestsOnly], loadComponent: () => import('./pages/landing').then((m) => m.Landing) },
  { path: 'accedi', title: 'Accedi', canActivate: [guestsOnly], data: { mode: 'login' }, loadComponent: () => import('./pages/auth').then((m) => m.Auth) },
  { path: 'registrati', title: 'Crea un account', canActivate: [guestsOnly], data: { mode: 'register' }, loadComponent: () => import('./pages/auth').then((m) => m.Auth) },
  { path: 'mercato', pathMatch: 'full', redirectTo: 'mercato/BTC-EUR' },
  { path: 'mercato/:symbol', title: 'Mercato', canActivate: [membersOnly], loadComponent: () => import('./pages/terminal').then((m) => m.Terminal) },
  { path: 'portafoglio', title: 'Portafoglio', canActivate: [membersOnly], loadComponent: () => import('./pages/portfolio').then((m) => m.PortfolioPage) },
  { path: 'agenti', title: 'Agenti', canActivate: [membersOnly], loadComponent: () => import('./pages/agents').then((m) => m.Agents) },
  { path: 'laboratorio', title: 'Laboratorio', canActivate: [membersOnly], loadComponent: () => import('./pages/lab').then((m) => m.LabPage) },
  { path: 'account', title: 'Account', canActivate: [membersOnly], loadComponent: () => import('./pages/account').then((m) => m.Account) },
  // Chi non è amministratore non scopre nemmeno che questa pagina esiste
  { path: 'controllo', title: 'Controllo', canMatch: [adminOnly], loadComponent: () => import('./pages/control').then((m) => m.Control) },
  { path: '**', title: 'Pagina non trovata', loadComponent: () => import('./pages/not-found').then((m) => m.NotFound) },
];
