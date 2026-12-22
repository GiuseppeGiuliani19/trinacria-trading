import { Pipe, PipeTransform } from '@angular/core';

const cache = new Map<string, Intl.NumberFormat>();

export function number(value: number, min: number, max = min, sign = false): string {
  const key = `${min}/${max}/${sign}`;
  let format = cache.get(key);
  if (!format) {
    format = new Intl.NumberFormat('it-IT', {
      minimumFractionDigits: min, maximumFractionDigits: max, signDisplay: sign ? 'exceptZero' : 'auto', useGrouping: true,
    });
    cache.set(key, format);
  }
  return format.format(value);
}

const NONE = '–';

/** Euro: {{ 1234.5 | euro }} → 1.234,50 €. Con «true» mostra anche il segno più. */
@Pipe({ name: 'euro' })
export class EuroPipe implements PipeTransform {
  transform(value: number | null | undefined, sign = false, decimals = 2): string {
    return value == null ? NONE : number(value, decimals, decimals, sign) + ' €';
  }
}

@Pipe({ name: 'num' })
export class NumPipe implements PipeTransform {
  transform(value: number | null | undefined, min = 0, max = Math.max(min, 5)): string {
    return value == null ? NONE : number(value, min, max);
  }
}

@Pipe({ name: 'pct' })
export class PctPipe implements PipeTransform {
  transform(value: number | null | undefined, sign = true): string {
    return value == null ? NONE : number(value, 2, 2, sign) + '%';
  }
}

const clock = new Intl.DateTimeFormat('it-IT', { hour: '2-digit', minute: '2-digit', second: '2-digit' });
const day = new Intl.DateTimeFormat('it-IT', { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' });

/** «ora»: solo l'orario; «data»: giorno e ora. */
@Pipe({ name: 'when' })
export class WhenPipe implements PipeTransform {
  transform(value: string | null | undefined, style: 'ora' | 'data' = 'data'): string {
    return value ? (style === 'ora' ? clock : day).format(new Date(value)) : NONE;
  }
}

/**
 * Legge un numero scritto a mano: accetta «1.234,5», «1234,5» e «1234.5». Null se non è un numero.
 * «1.234» vale milleduecentotrentaquattro, come nel resto del sito; «0.234» può essere solo un decimale.
 */
export function parseNumber(text: string): number | null {
  let clean = text.replace(/[\s€']/g, '');
  if (clean.includes(',') || /^[1-9]\d{0,2}(\.\d{3})+$/.test(clean)) clean = clean.replace(/\./g, '').replace(',', '.');
  return /^\d+(\.\d*)?$|^\.\d+$/.test(clean) ? Number(clean) : null;
}

export const decimalsOf = (value: number): number => {
  const [mantissa, exponent] = String(value).split('e');
  return Math.max(0, (mantissa.split('.')[1]?.length ?? 0) - Number(exponent ?? 0));
};

/** Arrotonda per difetto senza gli errori dei numeri binari (0,29 × 100 = 28,999…). */
export function floorTo(value: number, decimals: number): number {
  const factor = 10 ** decimals;
  return Math.floor(Number((value * factor).toPrecision(12))) / factor;
}
