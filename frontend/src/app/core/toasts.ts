import { Injectable, signal } from '@angular/core';

export interface Toast { id: number; text: string; kind: 'ok' | 'error' }

@Injectable({ providedIn: 'root' })
export class Toasts {
  readonly items = signal<Toast[]>([]);
  private next = 0;

  show(text: string, kind: Toast['kind'] = 'ok'): void {
    const id = this.next++;
    this.items.update((all) => [...all.slice(-2), { id, text, kind }]);
    setTimeout(() => this.close(id), kind === 'error' ? 8000 : 5000);
  }

  close(id: number): void {
    this.items.update((all) => all.filter((t) => t.id !== id));
  }
}
