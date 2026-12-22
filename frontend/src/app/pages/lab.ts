import { Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api, errorMessage } from '../core/api';
import { NumPipe, PctPipe, WhenPipe, number } from '../core/format';
import { Markets } from '../core/markets';
import { Attempt, LabRun, LabSearch, Params, Strategy } from '../core/models';
import { Change } from '../shared/change';
import { Line, LineChart } from '../shared/line-chart';
import { Scatter, ScatterPoint } from '../shared/scatter';
import { StrategyFields, initialParams, paramsProblem } from './strategy-fields';

@Component({
  imports: [Change, LineChart, Scatter, StrategyFields, NumPipe, PctPipe, WhenPipe, RouterLink],
  templateUrl: './lab.html',
})
export class LabPage {
  private readonly api = inject(Api);
  protected readonly markets = inject(Markets);

  protected readonly strategies = signal<Strategy[]>([]);
  protected readonly market = signal('BTC-EUR');
  protected readonly days = signal(90);
  protected readonly strategyId = signal('MA_CROSS');
  protected readonly params = signal<Params>({});
  protected readonly strategy = computed(() => this.strategies().find((s) => s.id === this.strategyId()));
  protected readonly busy = signal<'run' | 'search' | null>(null);
  protected readonly error = signal('');
  protected readonly run = signal<LabRun | null>(null);
  protected readonly search = signal<LabSearch | null>(null);

  protected readonly lines = computed<Line[]>(() => {
    const result = this.run()?.result;
    return result ? [{ name: 'Strategia', color: '--series-1', values: result.equity }, { name: 'Compra e aspetta', color: '--series-2', values: result.hold }] : [];
  });
  protected readonly points = computed<ScatterPoint[]>(() =>
    (this.search()?.all ?? []).map((a) => ({ x: a.training, y: a.check, label: this.describe(a.params) })));
  protected readonly verdict = computed(() => {
    const search = this.search(), best = search?.best[0];
    if (!search || !best) return '';
    if (best.check <= search.holdCheck) return 'Sui dati mai visti i parametri migliori non hanno battuto chi compra e aspetta: probabilmente andavano bene solo per il passato.';
    return best.check < 0 ? 'Sui dati mai visti i parametri migliori hanno perso meno di chi compra e aspetta, ma hanno comunque perso.'
      : 'I parametri migliori hanno battuto chi compra e aspetta anche sui dati mai visti. È un buon segno, non una garanzia.';
  });

  constructor() {
    void this.api.strategies().then((all) => {
      this.strategies.set(all);
      this.choose(this.strategyId());
    }).catch((error) => this.error.set(errorMessage(error)));
  }

  protected text = (event: Event) => (event.target as HTMLInputElement).value;

  protected choose(id: string): void {
    this.strategyId.set(id);
    const strategy = this.strategy();
    if (strategy) this.params.set(initialParams(strategy));
    this.clear();
  }

  protected clear(): void {
    this.run.set(null);
    this.search.set(null);
  }

  protected describe(params: Params): string {
    return (this.strategy()?.params ?? []).map((p) => `${p.label.replace(/ \(.*/, '')} ${number(params[p.key], 0)}`).join(', ');
  }

  protected query = (params: Params) => ({ strategia: this.strategyId(), mercato: this.market(), ...params });

  protected async test(): Promise<void> {
    const strategy = this.strategy();
    if (!strategy || this.busy()) return;
    this.error.set(paramsProblem(strategy, this.params()));
    if (this.error()) return;
    await this.work('run', async () => this.run.set(await this.api.labRun(this.form())));
  }

  protected find = () => this.work('search', async () => this.search.set(await this.api.labSearch(this.form())));

  protected use(attempt: Attempt): Promise<void> {
    this.params.set({ ...attempt.params });
    return this.test();
  }

  private form = () => ({ market: this.market(), days: this.days(), strategy: this.strategyId(), params: this.params() });

  private async work(kind: 'run' | 'search', action: () => Promise<void>): Promise<void> {
    if (this.busy()) return;
    this.busy.set(kind);
    this.error.set('');
    try {
      await action();
    } catch (error) {
      this.error.set(errorMessage(error));
    } finally {
      this.busy.set(null);
    }
  }
}
