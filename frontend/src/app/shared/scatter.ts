import { Component, computed, input, signal } from '@angular/core';
import { number } from '../core/format';

export interface ScatterPoint { x: number; y: number; label: string }

const W = 460, H = 320, LEFT = 46, BOTTOM = 42, TOP = 10, RIGHT = 12;

function ticks(min: number, max: number): number[] {
  const rough = (max - min) / 5, power = 10 ** Math.floor(Math.log10(rough));
  const step = [1, 2, 5, 10].map((m) => m * power).find((s) => s >= rough)!;
  const result: number[] = [];
  for (let v = Math.ceil(min / step) * step; v <= max; v += step) result.push(Number(v.toPrecision(10)));
  return result;
}

/** Un punto per ogni combinazione provata: se la scelta valesse anche per il futuro, i punti salirebbero verso destra. */
@Component({
  selector: 'app-scatter',
  template: `
    <figure class="scatter">
      <svg viewBox="0 0 ${W} ${H}" role="img" [attr.aria-label]="'Ogni punto è una combinazione. ' + xLabel() + ' e ' + yLabel()" (pointerleave)="active.set(null)">
        @for (t of view().yTicks; track t) {
          <line class="grid" [class.zero]="t === 0" x1="${LEFT}" x2="${W - RIGHT}" [attr.y1]="view().y(t)" [attr.y2]="view().y(t)" />
          <text class="tick" x="${LEFT - 6}" [attr.y]="view().y(t) + 4" text-anchor="end">{{ short(t) }}</text>
        }
        @for (t of view().xTicks; track t) {
          <line class="grid" [class.zero]="t === 0" y1="${TOP}" y2="${H - BOTTOM}" [attr.x1]="view().x(t)" [attr.x2]="view().x(t)" />
          <text class="tick" y="${H - BOTTOM + 15}" [attr.x]="view().x(t)" text-anchor="middle">{{ short(t) }}</text>
        }
        <text class="tick" x="${(LEFT + W - RIGHT) / 2}" y="${H - 6}" text-anchor="middle">{{ xLabel() }}</text>
        <text class="tick" transform="translate(11 ${(TOP + H - BOTTOM) / 2}) rotate(-90)" text-anchor="middle">{{ yLabel() }}</text>
        @for (p of points(); track $index) {
          <g (pointerenter)="active.set(p)" (click)="active.set(p)"><circle class="hit" r="12" [attr.cx]="view().x(p.x)" [attr.cy]="view().y(p.y)" />
            <circle class="dot" [class.on]="active() === p" r="4.5" [attr.cx]="view().x(p.x)" [attr.cy]="view().y(p.y)" /></g>
        }
      </svg>
      <figcaption class="small">@if (active(); as a) { <b>{{ a.label }}</b>: {{ long(a.x) }} nella scelta, {{ long(a.y) }} nella verifica }
        @else { <span class="muted">Un punto per ogni combinazione: passaci sopra o toccalo per i dettagli.</span> }</figcaption>
    </figure>`,
})
export class Scatter {
  readonly points = input.required<ScatterPoint[]>();
  readonly xLabel = input('');
  readonly yLabel = input('');
  protected readonly active = signal<ScatterPoint | null>(null);

  protected readonly view = computed(() => {
    const range = (values: number[]) => {
      const min = Math.min(0, ...values), max = Math.max(0, ...values), pad = (max - min || 1) * 0.06;
      return [min - pad, max + pad];
    };
    const [x0, x1] = range(this.points().map((p) => p.x)), [y0, y1] = range(this.points().map((p) => p.y));
    return {
      x: (v: number) => LEFT + ((v - x0) / (x1 - x0)) * (W - LEFT - RIGHT),
      y: (v: number) => H - BOTTOM - ((v - y0) / (y1 - y0)) * (H - BOTTOM - TOP),
      xTicks: ticks(x0, x1), yTicks: ticks(y0, y1),
    };
  });
  protected short = (v: number) => number(v, 0, 2);
  protected long = (v: number) => number(v, 2, 2, true) + '%';
}
