import { Component, inject, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Api, errorMessage } from '../core/api';
import { WhenPipe } from '../core/format';
import { Alert } from '../core/models';
import { Session } from '../core/session';
import { Toasts } from '../core/toasts';

@Component({
  imports: [ReactiveFormsModule, WhenPipe],
  template: `
    <h1>Account di {{ session.user()?.username }}</h1>
    <div class="split even">
      <section class="panel">
        <h2>Tentativi di accesso sospetti</h2>
        @for (a of alerts(); track a.id) {
          <p class="alert-row" [class.new]="!a.seen"><b>{{ a.at | when }}</b> Almeno 5 password sbagliate, l'ultima dall'indirizzo <span class="num">{{ a.ip }}</span>.</p>
        } @empty { <p class="muted">{{ alerts() ? 'Nessuno: nessuno ha provato a indovinare la tua password.' : 'Carico…' }}</p> }
        @if (alerts()?.length) { <p class="muted small">Se non eri tu, cambia la password. Dopo 5 errori quell'indirizzo resta bloccato per 15 minuti.</p> }
      </section>
      <section class="panel">
        <h2>Cambia password</h2>
        <form [formGroup]="form" (ngSubmit)="change()">
          <label>Password attuale <input type="password" formControlName="current" autocomplete="current-password" maxlength="72"></label>
          <label>Nuova password <input type="password" formControlName="next" autocomplete="new-password" maxlength="72"></label>
          <label>Ripeti la nuova password <input type="password" formControlName="again" autocomplete="new-password" maxlength="72"></label>
          @if (error()) { <p class="problem" role="alert">{{ error() }}</p> }
          <button class="primary" [disabled]="busy()">Cambia password</button>
        </form>
        <p class="muted small">Gli altri dispositivi collegati con questo account verranno disconnessi.</p>
      </section>
    </div>`,
})
export class Account {
  private readonly api = inject(Api);
  private readonly toasts = inject(Toasts);
  protected readonly session = inject(Session);
  protected readonly alerts = signal<Alert[] | null>(null);
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly form = inject(NonNullableFormBuilder).group({
    current: ['', Validators.required], next: ['', Validators.required], again: ['', Validators.required],
  });

  constructor() {
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      this.alerts.set(await this.api.alerts());
      if (this.session.user()?.alerts) {
        await this.api.alertsSeen();
        this.session.clearAlerts();
      }
    } catch (error) {
      this.toasts.show(errorMessage(error), 'error');
    }
  }

  protected async change(): Promise<void> {
    const { current, next, again } = this.form.getRawValue();
    this.error.set(this.form.invalid ? 'Compila tutti i campi.' : next !== again ? 'Le due nuove password sono diverse.' : '');
    if (this.error() || this.busy()) return;
    this.busy.set(true);
    try {
      await this.api.changePassword(current, next);
      this.form.reset();
      this.toasts.show('Password cambiata.');
    } catch (error) {
      this.error.set(errorMessage(error));
    } finally {
      this.busy.set(false);
    }
  }
}
