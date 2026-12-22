import { Component, input, model } from '@angular/core';
import { Params, Strategy } from '../core/models';

/** I parametri della strategia scelta, uguali per gli agenti e per il laboratorio. */
@Component({
  selector: 'app-strategy-fields',
  template: `
    <p class="muted small">{{ strategy().description }}</p>
    <div class="fields">
      @for (p of strategy().params; track p.key) {
        <label>{{ p.label }}
          <input class="num" type="number" [min]="p.min" [max]="p.max" step="1" [value]="params()[p.key]" (input)="set(p.key, $event)"></label>
      }
    </div>`,
})
export class StrategyFields {
  readonly strategy = input.required<Strategy>();
  readonly params = model.required<Params>();

  protected set(key: string, event: Event): void {
    this.params.update((all) => ({ ...all, [key]: (event.target as HTMLInputElement).valueAsNumber }));
  }
}

export const initialParams = (strategy: Strategy): Params => Object.fromEntries(strategy.params.map((p) => [p.key, p.initial]));

/** Il primo parametro fuori misura, spiegato; vuoto se vanno tutti bene. */
export function paramsProblem(strategy: Strategy, params: Params): string {
  const wrong = strategy.params.find((p) => !Number.isInteger(params[p.key]) || params[p.key] < p.min || params[p.key] > p.max);
  return wrong ? `${wrong.label}: scegli un numero intero da ${wrong.min} a ${wrong.max}.` : '';
}
