import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom, Observable } from 'rxjs';
import {
  Agent, AgentLog, Alert, AuditReport, Bar, Book, Crew, LabForm, LabRun, LabSearch, MarketTrade, Movement, MyTrade,
  NewAgent, NewOrder, Order, Overview, Page, Portfolio, SecurityInfo, Strategy, Ticker, UserRow,
} from './models';

/** Il messaggio del server, già scritto per chi usa il sito, o uno generico. */
export function errorMessage(error: unknown): string {
  if (error instanceof HttpErrorResponse) {
    if (error.status === 0) return 'Il server non risponde: controlla che sia acceso.';
    const message = (error.error as { message?: unknown } | null)?.message;
    if (typeof message === 'string') return message;
  }
  return 'Qualcosa è andato storto: riprova.';
}

@Injectable({ providedIn: 'root' })
export class Api {
  private readonly http = inject(HttpClient);

  private get<T>(path: string, params?: Record<string, string | number>): Promise<T> {
    return firstValueFrom(this.http.get<T>('/api' + path, { params }));
  }
  private post<T = void>(path: string, body: unknown = {}): Promise<T> {
    return firstValueFrom(this.http.post<T>('/api' + path, body));
  }
  private delete<T = void>(path: string, params?: Record<string, string | boolean>): Promise<T> {
    return firstValueFrom(this.http.delete<T>('/api' + path, { params }));
  }

  markets = () => this.get<Ticker[]>('/public/markets');
  book = (market: string) => this.get<Book>(`/markets/${market}/book`);
  trades = (market: string) => this.get<MarketTrade[]>(`/markets/${market}/trades`);
  /** Un flusso, così chi cambia mercato in fretta può abbandonare la richiesta precedente. */
  candles = (market: string, interval: number): Observable<Bar[]> =>
    this.http.get<Bar[]>(`/api/markets/${market}/candles`, { params: { interval } });

  place = (order: NewOrder) => this.post<Order>('/orders', order);
  openOrders = () => this.get<Order[]>('/orders/open');
  orders = (page: number) => this.get<Page<Order>>('/orders', { page });
  cancel = (id: number) => this.delete<Order>(`/orders/${id}`);
  cancelAll = () => this.delete<{ cancelled: number }>('/orders');
  myTrades = (page: number) => this.get<Page<MyTrade>>('/trades', { page });
  movements = (page: number) => this.get<Page<Movement>>('/movements', { page });
  portfolio = () => this.get<Portfolio>('/portfolio');

  strategies = () => this.get<Strategy[]>('/strategies');
  crew = () => this.get<Crew>('/crew');
  agents = () => this.get<Agent[]>('/agents');
  createAgent = (agent: NewAgent) => this.post<Agent>('/agents', agent);
  toggleAgent = (id: number, run: boolean) => this.post<Agent>(`/agents/${id}/${run ? 'resume' : 'pause'}`);
  closeAgent = (id: number, sell: boolean) => this.delete(`/agents/${id}`, { sell });
  agentLog = (id: number) => this.get<AgentLog[]>(`/agents/${id}/log`);

  labRun = (form: LabForm) => this.post<LabRun>('/lab/run', form);
  labSearch = (form: LabForm) => this.post<LabSearch>('/lab/search', form);

  register = (username: string, password: string) => this.post<{ username: string }>('/auth/register', { username, password });
  changePassword = (current: string, next: string) => this.post('/account/password', { current, next });
  alerts = () => this.get<Alert[]>('/account/alerts');
  alertsSeen = () => this.post('/account/alerts/seen');

  overview = () => this.get<Overview>('/control');
  audit = () => this.post<AuditReport>('/control/audit');
  haltMarket = (market: string, halt: boolean) => this.post(`/control/markets/${market}/${halt ? 'halt' : 'resume'}`);
  users = () => this.get<UserRow[]>('/control/users');
  enableUser = (id: number, enable: boolean) => this.post(`/control/users/${id}/${enable ? 'enable' : 'disable'}`);
  security = () => this.get<SecurityInfo>('/control/security');
}
