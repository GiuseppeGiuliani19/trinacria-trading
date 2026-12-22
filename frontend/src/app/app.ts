import { Component, computed, effect, inject, signal } from '@angular/core';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { filter } from 'rxjs';
import { Live } from './core/live';
import { Session } from './core/session';
import { ThemeService } from './core/theme';
import { Toasts } from './core/toasts';

@Component({
  selector: 'app-root',
  imports: [RouterOutlet, RouterLink, RouterLinkActive],
  templateUrl: './app.html',
})
export class App {
  protected readonly session = inject(Session);
  protected readonly live = inject(Live);
  protected readonly theme = inject(ThemeService);
  protected readonly toasts = inject(Toasts);
  private readonly router = inject(Router);

  protected readonly menuOpen = signal(false);
  protected readonly links = computed(() => [
    { path: '/mercato', label: 'Mercato' },
    { path: '/portafoglio', label: 'Portafoglio' },
    { path: '/agenti', label: 'Agenti' },
    { path: '/laboratorio', label: 'Laboratorio' },
    ...(this.session.admin() ? [{ path: '/controllo', label: 'Controllo' }] : []),
  ]);

  constructor() {
    effect(() => (this.session.user() ? this.live.start() : this.live.stop()));
    this.router.events.pipe(filter((e) => e instanceof NavigationEnd), takeUntilDestroyed()).subscribe(() => this.menuOpen.set(false));
  }

  protected async logout(): Promise<void> {
    try {
      await this.session.logout();
    } finally {
      await this.router.navigateByUrl('/');
    }
  }
}
