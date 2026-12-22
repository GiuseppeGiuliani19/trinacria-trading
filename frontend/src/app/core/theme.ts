import { Injectable, effect, signal } from '@angular/core';

export type Theme = 'dark' | 'light';
const KEY = 'trinacria-tema';

@Injectable({ providedIn: 'root' })
export class ThemeService {
  readonly theme = signal<Theme>(this.initial());

  constructor() {
    effect(() => (document.documentElement.dataset['theme'] = this.theme()));
  }

  toggle(): void {
    this.theme.update((t) => (t === 'dark' ? 'light' : 'dark'));
    try {
      localStorage.setItem(KEY, this.theme());
    } catch {
      // Navigazione privata: la scelta vale fino alla chiusura
    }
  }

  private initial(): Theme {
    try {
      const saved = localStorage.getItem(KEY);
      if (saved === 'dark' || saved === 'light') return saved;
    } catch {
      // Come sopra
    }
    return matchMedia('(prefers-color-scheme: light)').matches ? 'light' : 'dark';
  }

  /** Il valore attuale di un colore del foglio di stile, per i grafici. */
  color(name: string): string {
    return getComputedStyle(document.documentElement).getPropertyValue(name).trim();
  }
}
