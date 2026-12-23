import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { errorMessage } from './api';
import { Session, sessionInterceptor } from './session';

describe('sessione', () => {
  let http: HttpTestingController, session: Session, navigate: ReturnType<typeof vi.fn>;

  beforeEach(() => {
    navigate = vi.fn();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withInterceptors([sessionInterceptor])), provideHttpClientTesting(), { provide: Router, useValue: { navigate } }],
    });
    http = TestBed.inject(HttpTestingController);
    session = TestBed.inject(Session);
  });
  afterEach(() => http.verify());

  async function enter(admin = false) {
    const done = session.ready();
    http.expectOne('/api/auth/me').flush({ user: { username: 'anna', admin, alerts: 0 } });
    await done;
  }

  it('chiede chi sei una volta sola', async () => {
    await enter();
    await session.ready();
    expect(session.user()?.username).toBe('anna');
    expect(session.admin()).toBe(false);
  });

  it('dice se è il sito dimostrativo', async () => {
    expect(session.demo()).toBe(false);
    const done = session.ready();
    http.expectOne('/api/auth/me').flush({ user: null, demo: true });
    await done;
    expect(session.demo()).toBe(true);
  });

  it('se la sessione finisce torna all’accesso', async () => {
    await enter();
    const answer = firstValueFrom(TestBed.inject(HttpClient).get('/api/portfolio')).catch(errorMessage);
    http.expectOne('/api/portfolio').flush({ message: 'Devi accedere.' }, { status: 401, statusText: 'x' });
    expect(await answer).toBe('Devi accedere.');
    expect(session.user()).toBeNull();
    expect(navigate).toHaveBeenCalledWith(['/accedi'], { queryParams: { scaduta: 1 } });
  });

  it('una password sbagliata non è una sessione finita', async () => {
    const answer = session.login('anna', 'sbagliata').catch(errorMessage);
    const request = http.expectOne('/api/auth/login');
    expect(request.request.body.toString()).toBe('username=anna&password=sbagliata');
    request.flush({ message: 'Nome utente o password sbagliati.' }, { status: 401, statusText: 'x' });
    expect(await answer).toBe('Nome utente o password sbagliati.');
    expect(navigate).not.toHaveBeenCalled();
  });

  it('non mostra mai dettagli tecnici', () => {
    expect(errorMessage(new Error('stack trace'))).toBe('Qualcosa è andato storto: riprova.');
  });
});
