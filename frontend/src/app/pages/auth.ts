import { Component, computed, inject, input, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Api, errorMessage } from '../core/api';
import { Session } from '../core/session';

@Component({
  imports: [ReactiveFormsModule, RouterLink],
  template: `
    <section class="panel auth">
      <h1>{{ registering() ? 'Crea un account' : 'Accedi' }}</h1>
      @if (scaduta()) { <p class="notice">La sessione è finita: accedi di nuovo.</p> }
      <form [formGroup]="form" (ngSubmit)="submit()">
        <label>Nome utente
          <input formControlName="username" autocomplete="username" autocapitalize="none" spellcheck="false" maxlength="20"></label>
        <label>Password
          <input [type]="visible() ? 'text' : 'password'" formControlName="password" maxlength="72"
                 [autocomplete]="registering() ? 'new-password' : 'current-password'"></label>
        <label class="check"><input type="checkbox" [checked]="visible()" (change)="visible.set(!visible())"> Mostra la password</label>
        @if (registering()) {
          <p class="muted small">Nome: da 3 a 20 lettere, numeri o _. Password: almeno 10 caratteri, diversa dal nome.</p>
        }
        @if (error()) { <p class="problem" role="alert">{{ error() }}</p> }
        <button class="primary" [disabled]="busy()">{{ busy() ? 'Un momento…' : registering() ? 'Crea account' : 'Accedi' }}</button>
      </form>
      @if (registering()) { <p>Hai già un account? <a routerLink="/accedi">Accedi</a></p> }
      @else { <p>Non hai un account? <a routerLink="/registrati">Creane uno</a></p> }
    </section>`,
})
export class Auth {
  readonly mode = input<'login' | 'register'>('login');
  readonly scaduta = input<string>();

  private readonly api = inject(Api);
  private readonly session = inject(Session);
  private readonly router = inject(Router);
  protected readonly form = inject(NonNullableFormBuilder).group({
    username: ['', Validators.required], password: ['', Validators.required],
  });
  protected readonly registering = computed(() => this.mode() === 'register');
  protected readonly visible = signal(false);
  protected readonly busy = signal(false);
  protected readonly error = signal('');

  protected async submit(): Promise<void> {
    if (this.busy()) return;
    if (this.form.invalid) return this.error.set('Scrivi nome utente e password.');
    const { username, password } = this.form.getRawValue();
    this.busy.set(true);
    this.error.set('');
    try {
      if (this.registering()) await this.api.register(username.trim(), password);
      await this.session.login(username.trim(), password);
      await this.router.navigateByUrl('/mercato');
    } catch (error) {
      this.error.set(errorMessage(error));
    } finally {
      this.busy.set(false);
    }
  }
}
