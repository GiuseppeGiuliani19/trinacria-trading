import { inject } from '@angular/core';
import { CanActivateFn, CanMatchFn, Router } from '@angular/router';
import { Session } from './session';

// Servono solo a mostrare la pagina giusta: i permessi veri li controlla sempre il server.

export const membersOnly: CanActivateFn = async () => {
  const session = inject(Session), router = inject(Router);
  await session.ready();
  return session.user() ? true : router.createUrlTree(['/accedi']);
};

export const guestsOnly: CanActivateFn = async () => {
  const session = inject(Session), router = inject(Router);
  await session.ready();
  return session.user() ? router.createUrlTree(['/mercato']) : true;
};

export const adminOnly: CanMatchFn = async () => {
  const session = inject(Session);
  await session.ready();
  return session.admin();
};
