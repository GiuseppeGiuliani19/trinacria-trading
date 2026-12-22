import { Component, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { startWith, interval } from 'rxjs';
import { Api, errorMessage } from '../core/api';
import { EuroPipe, NumPipe, WhenPipe } from '../core/format';
import { Overview, SecurityInfo, Ticker, UserRow } from '../core/models';
import { Session } from '../core/session';
import { Toasts } from '../core/toasts';
import { Change } from '../shared/change';

@Component({
  imports: [Change, EuroPipe, NumPipe, WhenPipe],
  templateUrl: './control.html',
})
export class Control {
  private readonly api = inject(Api);
  private readonly toasts = inject(Toasts);
  protected readonly session = inject(Session);
  protected readonly overview = signal<Overview | null>(null);
  protected readonly users = signal<UserRow[]>([]);
  protected readonly security = signal<SecurityInfo | null>(null);
  protected readonly busy = signal(false);

  constructor() {
    interval(10_000).pipe(startWith(0), takeUntilDestroyed()).subscribe(() => void this.load());
  }

  private async load(): Promise<void> {
    try {
      const [overview, users, security] = await Promise.all([this.api.overview(), this.api.users(), this.api.security()]);
      this.overview.set(overview);
      this.users.set(users);
      this.security.set(security);
    } catch (error) {
      if (!this.overview()) this.toasts.show(errorMessage(error), 'error');
    }
  }

  protected gap = (t: Ticker) => (t.last && t.reference ? 100 * (t.last / t.reference - 1) : null);

  protected audit = () => this.run(() => this.api.audit(), 'Conti ricontrollati.');
  protected halt = (t: Ticker) => this.run(() => this.api.haltMarket(t.symbol, !t.halted), t.halted ? `${t.symbol} riaperto.` : `${t.symbol} sospeso.`);
  protected enable = (u: UserRow) => this.run(() => this.api.enableUser(u.id, !u.enabled), u.enabled ? `${u.username} disattivato.` : `${u.username} riattivato.`);

  private async run(action: () => Promise<unknown>, done: string): Promise<void> {
    this.busy.set(true);
    try {
      await action();
      this.toasts.show(done);
    } catch (error) {
      this.toasts.show(errorMessage(error), 'error');
    } finally {
      this.busy.set(false);
      await this.load();
    }
  }
}
