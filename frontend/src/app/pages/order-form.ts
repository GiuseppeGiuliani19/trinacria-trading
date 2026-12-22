import { Component, computed, effect, inject, input, linkedSignal, output, signal } from '@angular/core';
import { Api, errorMessage } from '../core/api';
import { EuroPipe, NumPipe, decimalsOf, floorTo, number, parseNumber } from '../core/format';
import { Book, Order, OrderType, Portfolio, Side, Ticker } from '../core/models';
import { Toasts } from '../core/toasts';

@Component({
  selector: 'app-order-form',
  imports: [EuroPipe, NumPipe],
  template: `
    <form (submit)="$event.preventDefault(); submit()" novalidate>
      <div class="segmented" role="group" aria-label="Cosa vuoi fare">
        <button type="button" class="buy" [class.on]="side() === 'BUY'" [attr.aria-pressed]="side() === 'BUY'" (click)="side.set('BUY')">Compra</button>
        <button type="button" class="sell" [class.on]="side() === 'SELL'" [attr.aria-pressed]="side() === 'SELL'" (click)="side.set('SELL')">Vendi</button>
      </div>
      <div class="segmented small" role="group" aria-label="Tipo di ordine">
        <button type="button" [class.on]="type() === 'LIMIT'" [attr.aria-pressed]="type() === 'LIMIT'" (click)="type.set('LIMIT')">Prezzo limite</button>
        <button type="button" [class.on]="type() === 'MARKET'" [attr.aria-pressed]="type() === 'MARKET'" (click)="type.set('MARKET')">A mercato</button>
      </div>
      @if (type() === 'LIMIT') {
        <label>Prezzo per 1 {{ ticker().base }} (€)
          <input class="num" inputmode="decimal" autocomplete="off" [value]="price()" (input)="price.set(text($event))"></label>
      } @else {
        <p class="muted small">Esegue subito al miglior prezzo disponibile{{ best() ? ', ora ' : '' }}<b class="num">{{ best() ? (best() | euro: false : ticker().priceDecimals) : '' }}</b>.</p>
      }
      <label>Quantità ({{ ticker().base }})
        <input class="num" inputmode="decimal" autocomplete="off" [value]="quantity()" (input)="quantity.set(text($event))"></label>
      <div class="shares" role="group" aria-label="Usa una parte di ciò che hai">
        @for (share of [25, 50, 75, 100]; track share) { <button type="button" class="ghost" (click)="use(share)">{{ share }}%</button> }
      </div>
      <dl class="summary">
        <dt>Disponibili</dt><dd class="num">@if (side() === 'BUY') { {{ available() | euro }} } @else { {{ available() | num }} {{ ticker().base }} }</dd>
        <dt>Totale</dt><dd class="num">{{ total() | euro }}</dd>
        <dt>Commissione{{ type() === 'LIMIT' ? ' massima' : '' }}</dt><dd class="num">{{ fee() | euro }}</dd>
      </dl>
      @if (error()) { <p class="problem" role="alert">{{ error() }}</p> }
      <button class="wide" [class.buy]="side() === 'BUY'" [class.sell]="side() === 'SELL'" [disabled]="busy() || ticker().halted">
        {{ ticker().halted ? 'Mercato sospeso' : busy() ? 'Invio…' : (side() === 'BUY' ? 'Compra ' : 'Vendi ') + ticker().base }}</button>
    </form>`,
})
export class OrderForm {
  readonly ticker = input.required<Ticker>();
  readonly portfolio = input<Portfolio | null>(null);
  readonly book = input.required<Book>();
  /** Un prezzo scelto cliccando sul libro. */
  readonly picked = input<{ price: number } | null>(null);
  readonly placed = output<Order>();

  private readonly api = inject(Api);
  private readonly toasts = inject(Toasts);
  protected readonly side = signal<Side>('BUY');
  protected readonly type = signal<OrderType>('LIMIT');
  private readonly symbol = computed(() => this.ticker().symbol);
  // Cambiando mercato i numeri di quello precedente non hanno più senso
  protected readonly price = linkedSignal({ source: this.symbol, computation: () => this.write(this.ticker().last, this.ticker().priceDecimals) });
  protected readonly quantity = linkedSignal({ source: this.symbol, computation: () => '' });
  protected readonly error = linkedSignal({ source: this.symbol, computation: () => '' });
  protected readonly busy = signal(false);
  /** Lo stesso codice finché l'ordine non cambia: un doppio invio non crea due ordini. */
  private attempt: { content: string; id: string } | null = null;

  protected readonly best = computed(() => (this.side() === 'BUY' ? this.book().asks : this.book().bids)[0]?.[0] ?? null);
  private readonly unitPrice = computed(() => (this.type() === 'LIMIT' ? parseNumber(this.price()) : this.best()) ?? 0);
  protected readonly total = computed(() => this.unitPrice() * (parseNumber(this.quantity()) ?? 0));
  protected readonly fee = computed(() => this.total() * (this.portfolio()?.fee ?? 0));
  protected readonly available = computed(() => {
    const asset = this.side() === 'BUY' ? 'EUR' : this.ticker().base;
    return this.portfolio()?.holdings.find((h) => h.asset === asset)?.available ?? 0;
  });

  constructor() {
    effect(() => {
      const picked = this.picked();
      if (!picked) return;
      this.type.set('LIMIT');
      this.price.set(this.write(picked.price, this.ticker().priceDecimals));
    });
  }

  protected text = (event: Event) => (event.target as HTMLInputElement).value;
  private write = (value: number | null, decimals: number) =>
    value === null ? '' : number(value, 0, decimals).replace(/\./g, '');

  protected use(share: number): void {
    const { quantityDecimals } = this.ticker(), fee = this.portfolio()?.fee ?? 0;
    let amount = (this.available() * share) / 100;
    if (this.side() === 'BUY') {
      if (!this.unitPrice()) return;
      // A mercato il prezzo può salire un po' mentre l'ordine viene eseguito
      amount /= this.unitPrice() * (1 + fee) * (this.type() === 'MARKET' ? 1.01 : 1);
    }
    this.quantity.set(this.write(floorTo(amount, quantityDecimals), quantityDecimals));
  }

  protected async submit(): Promise<void> {
    if (this.busy() || this.ticker().halted) return;
    const { symbol, base, priceDecimals, quantityDecimals } = this.ticker();
    const limit = this.type() === 'LIMIT', price = limit ? parseNumber(this.price()) : null, quantity = parseNumber(this.quantity());
    const problem = limit && !price ? 'Scrivi un prezzo, per esempio 1.250,50.'
      : limit && decimalsOf(price!) > priceDecimals ? `Il prezzo può avere al massimo ${priceDecimals} decimali.`
      : !quantity ? 'Scrivi una quantità maggiore di zero.'
      : decimalsOf(quantity) > quantityDecimals ? `La quantità può avere al massimo ${quantityDecimals} decimali.` : '';
    this.error.set(problem);
    if (problem) return;

    const order = { market: symbol, side: this.side(), type: this.type(), price, quantity: quantity! };
    const content = JSON.stringify(order);
    if (this.attempt?.content !== content) this.attempt = { content, id: crypto.randomUUID?.() ?? `${Date.now()}-${Math.random().toString(36).slice(2)}` };
    this.busy.set(true);
    try {
      const result = await this.api.place({ ...order, clientId: this.attempt.id });
      this.attempt = null;
      this.quantity.set('');
      this.toasts.show(this.outcome(result, base));
      this.placed.emit(result);
    } catch (error) {
      this.error.set(errorMessage(error));
    } finally {
      this.busy.set(false);
    }
  }

  private outcome(order: Order, base: string): string {
    const verb = order.side === 'BUY' ? 'Comprati' : 'Venduti', { priceDecimals } = this.ticker();
    if (!order.filled) return 'Ordine inserito: aspetta una controparte al tuo prezzo.';
    const done = `${verb} ${number(order.filled, 0, 5)} ${base} a ${number(order.average!, priceDecimals)} €`;
    return order.status === 'FILLED' ? done + '.' : order.status === 'OPEN' ? done + '. Il resto aspetta nel libro.' : done + '. ' + (order.note ?? '');
  }
}
