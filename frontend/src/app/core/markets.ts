import { Injectable, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Api } from './api';
import { Live } from './live';
import { Ticker } from './models';

/** I prezzi di tutti i mercati, condivisi tra le pagine. */
@Injectable({ providedIn: 'root' })
export class Markets {
  private readonly api = inject(Api);
  private readonly state = signal<Ticker[]>([]);

  readonly all = this.state.asReadonly();
  readonly bySymbol = computed(() => new Map(this.state().map((t) => [t.symbol, t])));

  constructor() {
    inject(Live).watch<Ticker[]>('/topic/markets').pipe(takeUntilDestroyed()).subscribe((all) => this.state.set(all));
    void this.load();
  }

  async load(): Promise<void> {
    try {
      this.state.set(await this.api.markets());
    } catch {
      // Arriveranno con il prossimo aggiornamento
    }
  }

  /** Decimali con cui scrivere il prezzo di un mercato. */
  priceDecimals(symbol: string): number {
    return this.bySymbol().get(symbol)?.priceDecimals ?? 2;
  }
}
