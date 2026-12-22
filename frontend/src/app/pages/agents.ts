import { Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { debounceTime, interval, merge } from 'rxjs';
import { Api, errorMessage } from '../core/api';
import { EuroPipe, NumPipe, WhenPipe, parseNumber } from '../core/format';
import { Live } from '../core/live';
import { Markets } from '../core/markets';
import { Agent, AgentLog, Crew, CrewMessage, Params, Strategy } from '../core/models';
import { Toasts } from '../core/toasts';
import { Change } from '../shared/change';
import { StrategyFields, initialParams, paramsProblem } from './strategy-fields';

@Component({
  imports: [Change, StrategyFields, EuroPipe, NumPipe, WhenPipe, RouterLink],
  templateUrl: './agents.html',
})
export class Agents {
  private readonly api = inject(Api);
  private readonly live = inject(Live);
  private readonly toasts = inject(Toasts);
  protected readonly markets = inject(Markets);

  protected readonly agents = signal<Agent[] | null>(null);
  protected readonly crew = signal<Crew | null>(null);
  protected readonly strategies = signal<Strategy[]>([]);
  protected readonly logs = signal<{ id: number; lines: AgentLog[] } | null>(null);
  protected readonly closing = signal<number | null>(null);
  protected readonly working = signal(false);

  protected readonly name = signal('');
  protected readonly market = signal('BTC-EUR');
  protected readonly strategyId = signal('MA_CROSS');
  protected readonly params = signal<Params>({});
  protected readonly interval = signal(5);
  protected readonly budget = signal('1000');
  protected readonly maxLoss = signal(20);
  protected readonly error = signal('');
  protected readonly strategy = computed(() => this.strategies().find((s) => s.id === this.strategyId()));

  constructor() {
    // Dal laboratorio si può arrivare con una strategia già scelta
    const query = inject(ActivatedRoute).snapshot.queryParamMap;
    void this.api.strategies().then((all) => {
      this.strategies.set(all);
      const wanted = all.find((s) => s.id === query.get('strategia'));
      this.choose(wanted?.id ?? 'MA_CROSS');
      if (wanted) this.params.update((params) => Object.fromEntries(Object.entries(params).map(([k, v]) => [k, Number(query.get(k) ?? v)])));
      const market = query.get('mercato');
      if (market) this.market.set(market);
    }).catch((error) => this.error.set(errorMessage(error)));

    merge(toObservable(this.live.connections), this.live.watch('/user/queue/events'), interval(10_000))
      .pipe(debounceTime(150), takeUntilDestroyed()).subscribe(() => void this.load());
    this.live.watch<CrewMessage>('/topic/agents').pipe(takeUntilDestroyed()).subscribe((message) =>
      this.crew.update((crew) => crew && { ...crew, messages: [message, ...crew.messages].slice(0, 40) }));
  }

  private async load(): Promise<void> {
    try {
      const [agents, crew] = await Promise.all([this.api.agents(), this.api.crew()]);
      this.agents.set(agents);
      this.crew.set(crew);
      const open = this.logs();
      if (open) this.logs.set({ id: open.id, lines: await this.api.agentLog(open.id) });
    } catch {
      // Si riprova al prossimo giro
    }
  }

  protected text = (event: Event) => (event.target as HTMLInputElement).value;

  protected choose(id: string): void {
    this.strategyId.set(id);
    const strategy = this.strategy();
    if (strategy) this.params.set(initialParams(strategy));
  }

  protected async create(): Promise<void> {
    const strategy = this.strategy(), budget = parseNumber(this.budget()), name = this.name().trim();
    if (!strategy || this.working()) return;
    const problem = name.length < 2 ? "Dai un nome all'agente, di almeno 2 lettere." : paramsProblem(strategy, this.params())
      || (!budget ? 'Scrivi il budget in euro.' : !(this.maxLoss() >= 1 && this.maxLoss() <= 90) ? 'La perdita massima va da 1 a 90%.' : '');
    this.error.set(problem);
    if (problem) return;
    await this.run(async () => {
      const agent = await this.api.createAgent({
        name, market: this.market(), strategy: strategy.id, params: this.params(), interval: this.interval(),
        budget: budget!, maxLossPct: Math.round(this.maxLoss()),
      });
      this.name.set('');
      this.toasts.show(`${agent.name} è al lavoro.`);
    }, (message) => this.error.set(message));
  }

  protected toggle(agent: Agent): Promise<void> {
    return this.run(async () => void (await this.api.toggleAgent(agent.id, agent.status === 'PAUSED')));
  }

  protected close(agent: Agent, sell: boolean): Promise<void> {
    return this.run(async () => {
      await this.api.closeAgent(agent.id, sell);
      this.closing.set(null);
      if (this.logs()?.id === agent.id) this.logs.set(null);
      this.toasts.show(`${agent.name} è stato chiuso.`);
    });
  }

  protected async toggleLog(agent: Agent): Promise<void> {
    if (this.logs()?.id === agent.id) return this.logs.set(null);
    await this.run(async () => this.logs.set({ id: agent.id, lines: await this.api.agentLog(agent.id) }));
  }

  private async run(action: () => Promise<void>, failed = (message: string) => this.toasts.show(message, 'error')): Promise<void> {
    this.working.set(true);
    try {
      await action();
    } catch (error) {
      failed(errorMessage(error));
    } finally {
      this.working.set(false);
      await this.load();
    }
  }
}
