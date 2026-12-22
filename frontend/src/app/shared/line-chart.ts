import { Component, DestroyRef, ElementRef, afterNextRender, computed, effect, inject, input, signal, viewChild } from '@angular/core';
import { IChartApi, ISeriesApi, LineSeries, createChart } from 'lightweight-charts';
import { number } from '../core/format';
import { ThemeService } from '../core/theme';
import { chartColors, localTime, tickLabel, timeLabel } from './candle-chart';

export interface Line { name: string; color: string; values: number[] }

/** Linee sulla stessa scala, con legenda che segue il puntatore. */
@Component({
  selector: 'app-line-chart',
  template: `
    <ul class="legend">
      @for (line of lines(); track line.name; let i = $index) {
        <li><i class="key" [class.first]="i === 0" [class.second]="i === 1"></i>{{ line.name }}&ngsp;<b class="num">{{ value(line) }}</b></li>
      }
      <li class="muted num">{{ moment() }}</li>
    </ul>
    <div #host class="chart-host" role="img" [attr.aria-label]="label()"></div>`,
})
export class LineChart {
  readonly times = input.required<number[]>();
  readonly lines = input.required<Line[]>();
  readonly label = input('');

  private readonly host = viewChild.required<ElementRef<HTMLElement>>('host');
  private readonly theme = inject(ThemeService);
  private readonly chart = signal<IChartApi | null>(null);
  private series: ISeriesApi<'Line'>[] = [];
  private readonly hovered = signal<number | null>(null);
  private readonly index = computed(() => {
    const at = this.hovered(), times = this.times();
    const found = at === null ? -1 : times.findIndex((t) => localTime(t) === at);
    return found < 0 ? times.length - 1 : found;
  });

  protected value = (line: Line) => number(line.values[this.index()] ?? 0, 2);
  protected readonly moment = computed(() => {
    const time = this.times()[this.index()];
    return time === undefined ? '' : timeLabel(localTime(time));
  });

  constructor() {
    afterNextRender(() => {
      const chart = createChart(this.host().nativeElement, {
        autoSize: true, ...chartColors(this.theme), crosshair: { mode: 0 },
        localization: { locale: 'it-IT', timeFormatter: timeLabel, priceFormatter: (v: number) => number(v, 1) },
        timeScale: { timeVisible: true, secondsVisible: false, tickMarkFormatter: tickLabel, minBarSpacing: 0.01 },
      });
      chart.subscribeCrosshairMove((event) => this.hovered.set(event.time === undefined ? null : Number(event.time)));
      this.chart.set(chart);
    });
    inject(DestroyRef).onDestroy(() => this.chart()?.remove());

    effect(() => {
      const chart = this.chart(), times = this.times(), lines = this.lines();
      this.theme.theme();
      if (!chart) return;
      queueMicrotask(() => {
        chart.applyOptions(chartColors(this.theme));
        this.series.forEach((s) => chart.removeSeries(s));
        // Due orari uguali (ritorno all'ora solare) farebbero fermare la libreria
        const keep = times.map((t, i) => i === 0 || localTime(t) > localTime(times[i - 1]));
        this.series = lines.map((line) => {
          const series = chart.addSeries(LineSeries, { color: this.theme.color(line.color), lineWidth: 2, priceLineVisible: false, lastValueVisible: false });
          series.setData(times.map((t, i) => ({ time: localTime(t), value: line.values[i] })).filter((_, i) => keep[i]));
          return series;
        });
        chart.timeScale().fitContent();
      });
    });
  }
}
