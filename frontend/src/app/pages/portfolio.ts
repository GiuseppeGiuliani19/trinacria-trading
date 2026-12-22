import { Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { debounceTime, merge } from 'rxjs';
import { Api, errorMessage } from '../core/api';
import { EuroPipe, NumPipe, WhenPipe } from '../core/format';
import { Live } from '../core/live';
import { Markets } from '../core/markets';
import { Movement, MyTrade, Order, Page, Portfolio } from '../core/models';
import { Change } from '../shared/change';
import { Pager } from '../shared/pager';

type Tab = 'orders' | 'trades' | 'movements';

@Component({
  imports: [Change, Pager, EuroPipe, NumPipe, WhenPipe, RouterLink],
  templateUrl: './portfolio.html',
})
export class PortfolioPage {
  private readonly api = inject(Api);
  private readonly live = inject(Live);
  protected readonly markets = inject(Markets);

  protected readonly tabs: { id: Tab; label: string }[] = [
    { id: 'orders', label: 'Ordini' }, { id: 'trades', label: 'Scambi' }, { id: 'movements', label: 'Movimenti' }];
  protected readonly tab = signal<Tab>('orders');
  protected readonly page = signal(0);
  private readonly data = signal<Portfolio | null>(null);
  protected readonly orders = signal<Page<Order> | null>(null);
  protected readonly trades = signal<Page<MyTrade> | null>(null);
  protected readonly movements = signal<Page<Movement> | null>(null);
  protected readonly problem = signal('');
  protected readonly status = { OPEN: 'Aperto', FILLED: 'Eseguito', CANCELLED: 'Annullato' };
  protected readonly kinds = { DEPOSIT: 'Deposito', TRADE: 'Scambio', FEE: 'Commissione' };

  /** Il valore segue i prezzi in tempo reale senza chiedere ogni volta al server. */
  protected readonly portfolio = computed(() => {
    const data = this.data();
    if (!data) return null;
    const holdings = data.holdings.map((h) => {
      const price = h.asset === 'EUR' ? 1 : (this.markets.bySymbol().get(h.asset + '-EUR')?.last ?? h.price);
      const value = h.amount * (price ?? 0);
      return { ...h, price, value, result: h.averagePrice === null ? null : value - h.averagePrice * h.amount };
    });
    const equity = holdings.reduce((sum, h) => sum + h.value, 0);
    return { ...data, equity, result: equity - data.deposited, holdings: holdings.map((h) => ({ ...h, share: equity ? (100 * h.value) / equity : 0 })) };
  });

  constructor() {
    merge(toObservable(this.live.connections), this.live.watch('/user/queue/events'), toObservable(this.tab), toObservable(this.page))
      .pipe(debounceTime(100), takeUntilDestroyed()).subscribe(() => void this.load());
  }

  protected show(tab: Tab): void {
    this.page.set(0);
    this.tab.set(tab);
  }

  private async load(): Promise<void> {
    const tab = this.tab(), page = this.page();
    try {
      const list = tab === 'orders' ? this.api.orders(page).then((r) => this.orders.set(r))
        : tab === 'trades' ? this.api.myTrades(page).then((r) => this.trades.set(r)) : this.api.movements(page).then((r) => this.movements.set(r));
      const [portfolio] = await Promise.all([this.api.portfolio(), list]);
      this.data.set(portfolio);
      this.problem.set('');
    } catch (error) {
      this.problem.set(errorMessage(error));
    }
  }
}
