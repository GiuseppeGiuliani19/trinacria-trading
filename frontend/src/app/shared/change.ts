import { Component, computed, input } from '@angular/core';
import { number } from '../core/format';

/** Una variazione: freccia, segno e colore dicono la stessa cosa, così non serve distinguere i colori. */
@Component({
  selector: 'app-change',
  template: `<span class="change" [class.up]="direction() > 0" [class.down]="direction() < 0">{{ text() }}</span>`,
})
export class Change {
  readonly value = input.required<number | null | undefined>();
  readonly unit = input<'%' | '€'>('%');

  protected readonly rounded = computed(() => Math.round((this.value() ?? 0) * 100) / 100);
  protected readonly direction = computed(() => Math.sign(this.rounded()));
  protected readonly text = computed(() => {
    if (this.value() == null) return '–';
    const arrow = this.direction() > 0 ? '▲ ' : this.direction() < 0 ? '▼ ' : '';
    return arrow + number(this.rounded(), 2, 2, true) + (this.unit() === '%' ? '%' : ' €');
  });
}
