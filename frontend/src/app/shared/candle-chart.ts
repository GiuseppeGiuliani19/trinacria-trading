import { Component, ElementRef, afterNextRender, computed, effect, inject, input, signal, viewChild, DestroyRef } from '@angular/core';
import {
  CandlestickData, CandlestickSeries, ColorType, HistogramSeries, IChartApi, ISeriesApi, TickMarkType, UTCTimestamp, createChart,
} from 'lightweight-charts';
import { Bar } from '../core/models';
import { number } from '../core/format';
import { ThemeService } from '../core/theme';

// La libreria ragiona in UTC: spostiamo gli orari per mostrare quelli di chi guarda
export const localTime = (seconds: number): UTCTimestamp =>
  (seconds - new Date(seconds * 1000).getTimezoneOffset() * 60) as UTCTimestamp;

const asUtc = (time: unknown, options: Intl.DateTimeFormatOptions): string =>
  new Intl.DateTimeFormat('it-IT', { ...options, timeZone: 'UTC' }).format(new Date(Number(time) * 1000));

export const timeLabel = (time: unknown): string =>
  asUtc(time, { day: '2-digit', month: 'short', hour: '2-digit', minute: '2-digit' });

export const tickLabel = (time: unknown, type: TickMarkType): string =>
  type >= TickMarkType.Time ? asUtc(time, { hour: '2-digit', minute: '2-digit' })
    : type === TickMarkType.Year ? asUtc(time, { year: 'numeric' })
    : type === TickMarkType.Month ? asUtc(time, { month: 'short' }) : asUtc(time, { day: 'numeric', month: 'short' });

export function chartColors(theme: ThemeService) {
  return {
    layout: {
      background: { type: ColorType.Solid, color: theme.color('--panel') }, textColor: theme.color('--muted'),
      fontFamily: "'IBM Plex Mono', monospace", fontSize: 11, attributionLogo: false,
    },
    grid: { vertLines: { visible: false }, horzLines: { color: theme.color('--line') } },
    rightPriceScale: { borderColor: theme.color('--line') },
    timeScale: { borderColor: theme.color('--line') },
  };
}

@Component({
  selector: 'app-candle-chart',
  template: `
    <p class="chart-legend num" aria-live="off">
      @if (shown(); as bar) {
        <span>A {{ format(bar.open) }}</span><span>Max {{ format(bar.high) }}</span>
        <span>Min {{ format(bar.low) }}</span><span>C {{ format(bar.close) }}</span><span>Vol {{ volume(bar.volume) }}</span>
      }
    </p>
    <div #host class="chart-host" role="img" [attr.aria-label]="summary()"></div>`,
})
export class CandleChart {
  readonly bars = input.required<Bar[]>();
  readonly decimals = input.required<number>();
  readonly label = input('');

  private readonly host = viewChild.required<ElementRef<HTMLElement>>('host');
  private readonly theme = inject(ThemeService);
  private readonly chart = signal<IChartApi | null>(null);
  private candles?: ISeriesApi<'Candlestick'>;
  private volumes?: ISeriesApi<'Histogram'>;
  private drawn: { first: number; count: number } | null = null;
  private readonly hovered = signal<number | null>(null);

  protected readonly shown = computed(() => {
    const bars = this.bars(), at = this.hovered();
    return (at === null ? undefined : bars.find((b) => localTime(b.time) === at)) ?? bars.at(-1);
  });
  protected readonly summary = computed(() => {
    const last = this.bars().at(-1);
    return last ? `Grafico a candele di ${this.label()}, ultimo prezzo ${this.format(last.close)} euro` : 'Grafico in caricamento';
  });
  protected format = (value: number) => number(value, this.decimals());
  protected volume = (value: number) => number(value, 0, 2);

  constructor() {
    afterNextRender(() => {
      const chart = createChart(this.host().nativeElement, {
        autoSize: true, ...chartColors(this.theme),
        localization: { locale: 'it-IT', timeFormatter: timeLabel },
        crosshair: { mode: 0 },
        handleScale: { axisPressedMouseMove: { price: false } },
        timeScale: { timeVisible: true, secondsVisible: false, tickMarkFormatter: tickLabel, rightOffset: 3 },
      });
      this.candles = chart.addSeries(CandlestickSeries, {});
      this.volumes = chart.addSeries(HistogramSeries, { priceScaleId: 'volume', priceLineVisible: false, lastValueVisible: false });
      this.candles.priceScale().applyOptions({ scaleMargins: { top: 0.06, bottom: 0.22 } });
      chart.priceScale('volume').applyOptions({ scaleMargins: { top: 0.84, bottom: 0 } });
      chart.subscribeCrosshairMove((event) => this.hovered.set(event.time === undefined ? null : Number(event.time)));
      this.chart.set(chart);
    });
    inject(DestroyRef).onDestroy(() => this.chart()?.remove());

    effect(() => {
      const chart = this.chart(), decimals = this.decimals();
      this.theme.theme();
      if (!chart) return;
      // Dopo che il foglio di stile ha cambiato i colori
      queueMicrotask(() => {
        const up = this.theme.color('--up'), down = this.theme.color('--down');
        chart.applyOptions(chartColors(this.theme));
        this.candles?.applyOptions({
          upColor: up, downColor: down, borderVisible: false, wickUpColor: up, wickDownColor: down,
          priceFormat: { type: 'custom', minMove: 10 ** -decimals, formatter: (v: number) => number(v, decimals) },
        });
        this.volumes?.applyOptions({ color: this.theme.color('--bar'), priceFormat: { type: 'volume' } });
      });
    });
    effect(() => this.draw(this.bars(), this.chart()));
  }

  private draw(bars: Bar[], chart: IChartApi | null): void {
    if (!chart || !this.candles || !this.volumes) return;
    const candle = (b: Bar): CandlestickData => ({ time: localTime(b.time), open: b.open, high: b.high, low: b.low, close: b.close });
    const first = bars[0]?.time ?? 0;
    const sameSeries = this.drawn?.first === first && bars.length > 0 && bars.length - this.drawn.count <= 1 && bars.length >= this.drawn.count;
    if (sameSeries) {
      const last = bars[bars.length - 1];
      this.candles.update(candle(last));
      this.volumes.update({ time: localTime(last.time), value: last.volume });
    } else {
      this.candles.setData(bars.map(candle));
      this.volumes.setData(bars.map((b) => ({ time: localTime(b.time), value: b.volume })));
      chart.timeScale().setVisibleLogicalRange({ from: Math.max(0, bars.length - 110), to: bars.length + 3 });
    }
    this.drawn = { first, count: bars.length };
  }
}
