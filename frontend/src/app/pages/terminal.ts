import { Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { Router } from '@angular/router';
import { EMPTY, catchError, combineLatest, debounceTime, merge, repeat, switchMap, tap, timer } from 'rxjs';
import { Api, errorMessage } from '../core/api';
import { EuroPipe, NumPipe, WhenPipe } from '../core/format';
import { Live } from '../core/live';
import { Markets } from '../core/markets';
import { Bar, Book, Level, MarketNews, MarketTrade, Order, Portfolio } from '../core/models';
import { Toasts } from '../core/toasts';
import { CandleChart } from '../shared/candle-chart';
import { Change } from '../shared/change';
import { OrderForm } from './order-form';

const EMPTY_BOOK: Book = { bids: [], asks: [] };
const DEPTH = 9;

@Component({
  imports: [CandleChart, Change, OrderForm, EuroPipe, NumPipe, WhenPipe],
  templateUrl: './terminal.html',
})
export class Terminal {
  readonly symbol = input.required<string>();

  private readonly api = inject(Api);
  private readonly live = inject(Live);
  private readonly router = inject(Router);
  private readonly toasts = inject(Toasts);
  protected readonly markets = inject(Markets);

  protected readonly intervals = [{ value: 1, label: '1 min' }, { value: 5, label: '5 min' }, { value: 15, label: '15 min' }, { value: 60, label: '1 ora' }];
  protected readonly interval = signal(5);
  protected readonly tab = signal<'chart' | 'book' | 'trades'>('chart');
  protected readonly ticker = computed(() => this.markets.bySymbol().get(this.symbol()));
  protected readonly bars = signal<Bar[]>([]);
  private readonly book = signal<Book>(EMPTY_BOOK);
  protected readonly trades = signal<MarketTrade[]>([]);
  protected readonly orders = signal<Order[]>([]);
  protected readonly portfolio = signal<Portfolio | null>(null);
  protected readonly picked = signal<{ price: number } | null>(null);
  protected readonly cancelling = signal<ReadonlySet<number>>(new Set());

  protected readonly fullBook = this.book.asReadonly();
  protected readonly asks = computed(() => this.rows(this.book().asks).reverse());
  protected readonly bids = computed(() => this.rows(this.book().bids));
  protected readonly spread = computed(() => {
    const ask = this.book().asks[0]?.[0], bid = this.book().bids[0]?.[0];
    return ask && bid ? { value: ask - bid, percent: (100 * (ask - bid)) / bid } : null;
  });
  protected readonly simulated = computed(() => this.bars().some((b) => b.source === 'SIM'));

  constructor() {
    const symbol$ = toObservable(this.symbol), interval$ = toObservable(this.interval), connections$ = toObservable(this.live.connections);

    // Mercato sconosciuto nell'indirizzo: si torna al primo
    effect(() => {
      if (this.markets.all().length && !this.ticker()) void this.router.navigateByUrl('/mercato/BTC-EUR');
    });

    symbol$.pipe(takeUntilDestroyed()).subscribe(() => {
      this.book.set(EMPTY_BOOK);
      this.trades.set([]);
      this.picked.set(null);
    });
    combineLatest([symbol$, interval$, connections$]).pipe(
      debounceTime(0),
      // Finché il passato manca o è simulato si richiede: i prezzi veri possono arrivare dopo qualche minuto
      switchMap(([symbol, interval]) => this.api.candles(symbol, interval).pipe(
        tap((bars) => this.bars.set(bars)),
        catchError(() => EMPTY),
        repeat({ delay: () => (this.bars().length < 20 || this.simulated() ? timer(30_000) : EMPTY) }),
      )),
      takeUntilDestroyed(),
    ).subscribe();
    combineLatest([symbol$, connections$]).pipe(debounceTime(0), takeUntilDestroyed()).subscribe(([symbol]) => void this.loadMarket(symbol));
    symbol$.pipe(
      switchMap((symbol) => this.live.watch<MarketNews>(`/topic/market.${symbol}`)), takeUntilDestroyed(),
    ).subscribe((news) => this.onNews(news));

    // I propri ordini: si rileggono quando il server avvisa che è cambiato qualcosa
    merge(connections$, this.live.watch('/user/queue/events')).pipe(debounceTime(150), takeUntilDestroyed()).subscribe(() => void this.loadMine());
  }

  private async loadMarket(symbol: string): Promise<void> {
    try {
      const [book, trades] = await Promise.all([this.api.book(symbol), this.api.trades(symbol)]);
      if (symbol !== this.symbol()) return;
      this.book.set(book);
      this.trades.set(trades);
    } catch {
      // Il prossimo aggiornamento in tempo reale rimette a posto
    }
  }

  protected async loadMine(): Promise<void> {
    try {
      const [orders, portfolio] = await Promise.all([this.api.openOrders(), this.api.portfolio()]);
      this.orders.set(orders);
      this.portfolio.set(portfolio);
    } catch {
      // Come sopra
    }
  }

  private onNews(news: MarketNews): void {
    if (news.ticker.symbol !== untracked(this.symbol)) return;
    this.book.set(news.book);
    if (!news.trades.length) return;
    this.trades.update((old) => {
      const known = new Set(old.map((t) => t.id));
      return [...news.trades.filter((t) => !known.has(t.id)).reverse(), ...old].slice(0, 50);
    });
    this.bars.update((bars) => this.withTrades(bars, news.trades));
  }

  /** Aggiunge gli scambi all'ultima candela, o ne apre una nuova. */
  private withTrades(bars: Bar[], trades: MarketTrade[]): Bar[] {
    const result = [...bars], size = this.interval() * 60;
    for (const trade of trades) {
      const time = Math.floor(Date.parse(trade.at) / 1000 / size) * size, last = result.at(-1);
      if (last && time < last.time) continue;
      if (last?.time === time) {
        result[result.length - 1] = {
          ...last, close: trade.price, high: Math.max(last.high, trade.price), low: Math.min(last.low, trade.price),
          volume: last.volume + trade.quantity,
        };
      } else {
        result.push({ time, open: trade.price, high: trade.price, low: trade.price, close: trade.price, volume: trade.quantity, source: 'TRADE' });
      }
    }
    return result;
  }

  private rows(levels: Level[]) {
    const shown = levels.slice(0, DEPTH), whole = shown.reduce((sum, [, q]) => sum + q, 0);
    let sum = 0;
    return shown.map(([price, quantity]) => ({ price, quantity, depth: (100 * (sum += quantity)) / whole }));
  }

  protected pick(price: number): void {
    this.picked.set({ price });
  }

  protected go(symbol: string): void {
    void this.router.navigate(['/mercato', symbol]);
  }

  protected async cancel(order: Order): Promise<void> {
    this.cancelling.update((ids) => new Set(ids).add(order.id));
    try {
      await this.api.cancel(order.id);
      this.toasts.show('Ordine annullato.');
    } catch (error) {
      this.toasts.show(errorMessage(error), 'error');
    } finally {
      this.cancelling.update((ids) => new Set([...ids].filter((id) => id !== order.id)));
      await this.loadMine();
    }
  }

  protected async cancelAll(): Promise<void> {
    try {
      const { cancelled } = await this.api.cancelAll();
      this.toasts.show(cancelled === 1 ? 'Annullato 1 ordine.' : `Annullati ${cancelled} ordini.`);
    } catch (error) {
      this.toasts.show(errorMessage(error), 'error');
    }
    await this.loadMine();
  }
}
