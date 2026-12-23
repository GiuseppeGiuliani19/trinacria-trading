import { HttpClient, HttpErrorResponse, HttpInterceptorFn, HttpParams } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { catchError, firstValueFrom, throwError } from 'rxjs';
import { User } from './models';

/** Chi sta usando il sito. La sessione vera è in un cookie che il codice della pagina non può leggere. */
@Injectable({ providedIn: 'root' })
export class Session {
  private readonly http = inject(HttpClient);
  private readonly state = signal<User | null>(null);
  private loading?: Promise<void>;

  readonly user = this.state.asReadonly();
  /** Sito dimostrativo: gli account si cancellano da soli, e chi si iscrive deve saperlo. */
  readonly demo = signal(false);
  readonly admin = computed(() => this.state()?.admin ?? false);

  /** Chiede al server chi siamo, una volta sola; le guardie delle pagine aspettano la risposta. */
  ready(): Promise<void> {
    return (this.loading ??= this.refresh());
  }

  async refresh(): Promise<void> {
    try {
      const me = await firstValueFrom(this.http.get<{ user: User | null; demo?: boolean }>('/api/auth/me'));
      this.state.set(me.user);
      this.demo.set(me.demo ?? false);
    } catch {
      // Server spento per un attimo: si tiene quello che si sapeva
    }
  }

  async login(username: string, password: string): Promise<void> {
    const body = new HttpParams({ fromObject: { username, password } });
    await firstValueFrom(this.http.post('/api/auth/login', body));
    await this.refresh();
  }

  async logout(): Promise<void> {
    await firstValueFrom(this.http.post('/api/auth/logout', null));
    this.state.set(null);
    // Rinnova il token di sicurezza per il prossimo accesso
    await this.refresh();
  }

  expired(): void {
    this.state.set(null);
  }

  clearAlerts(): void {
    this.state.update((user) => user && { ...user, alerts: 0 });
  }
}

/** Sessione finita mentre si lavora: si torna all'accesso. */
export const sessionInterceptor: HttpInterceptorFn = (request, next) => {
  const session = inject(Session);
  const router = inject(Router);
  return next(request).pipe(
    catchError((error: HttpErrorResponse) => {
      if (error.status === 401 && session.user() && !request.url.startsWith('/api/auth/')) {
        session.expired();
        void router.navigate(['/accedi'], { queryParams: { scaduta: 1 } });
      }
      return throwError(() => error);
    }),
  );
};
