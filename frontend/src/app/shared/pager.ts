import { Component, input, output } from '@angular/core';

@Component({
  selector: 'app-pager',
  template: `
    @if (pages() > 1) {
      <nav class="pager" aria-label="Pagine">
        <button type="button" class="ghost" [disabled]="page() === 0" (click)="go.emit(page() - 1)">Più recenti</button>
        <span>{{ page() + 1 }} di {{ pages() }}</span>
        <button type="button" class="ghost" [disabled]="page() + 1 >= pages()" (click)="go.emit(page() + 1)">Più vecchi</button>
      </nav>
    }`,
})
export class Pager {
  readonly page = input.required<number>();
  readonly pages = input.required<number>();
  readonly go = output<number>();
}
