import { Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { interval } from 'rxjs';
import { Markets } from '../core/markets';
import { EuroPipe } from '../core/format';
import { Change } from '../shared/change';

@Component({
  imports: [RouterLink, EuroPipe, Change],
  template: `
    <section class="hero">
      <div>
        <h1>Impara a fare trading senza rischiare un euro.</h1>
        <p class="lead">Prezzi veri di quattro criptovalute, soldi finti e un mercato sempre aperto: dall'altra parte ci sono
          cinque agenti che comprano e vendono giorno e notte.</p>
        <p class="actions"><a class="button primary" routerLink="/registrati">Crea un account con 10.000 € finti</a>
          <a class="button ghost" routerLink="/accedi">Ho già un account</a></p>
      </div>
      <div class="panel live-prices">
        <h2>Prezzi di adesso</h2>
        <ul>
          @for (t of markets.all(); track t.symbol) {
            <li><span><b>{{ t.label }}</b>&ngsp;<span class="muted">{{ t.base }}</span></span>
              <span class="num">{{ t.last | euro: false : t.priceDecimals }}</span><app-change [value]="t.change" /></li>
          } @empty { <li class="muted">Il mercato sta aprendo…</li> }
        </ul>
        <p class="muted small">Variazione nelle ultime 24 ore. I prezzi seguono quelli reali di CoinGecko.</p>
      </div>
    </section>
    <section class="features">
      <article><h2>Un mercato vero, in piccolo</h2><p>Ordini a prezzo limite o a mercato, libro degli ordini, commissioni e grafici che si aggiornano da soli.</p></article>
      <article><h2>Agenti che lavorano per te</h2><p>Scegli una strategia, un budget e una perdita massima: l'agente decide a ogni candela e spiega cosa fa.</p></article>
      <article><h2>Prima prova, poi rischia</h2><p>Nel laboratorio ogni strategia si misura sui prezzi veri dell'ultimo anno, confrontata con chi compra e aspetta.</p></article>
    </section>`,
})
export class Landing {
  protected readonly markets = inject(Markets);

  constructor() {
    // Senza accesso non c'è il collegamento in tempo reale: basta un'occhiata ogni tanto
    interval(5000).pipe(takeUntilDestroyed()).subscribe(() => void this.markets.load());
  }
}
