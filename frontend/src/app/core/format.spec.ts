import { EuroPipe, NumPipe, decimalsOf, floorTo, number, parseNumber } from './format';

describe('numeri', () => {
  it('legge i numeri scritti all’italiana e all’inglese', () => {
    const cases: [string, number | null][] = [
      ['1.234,5', 1234.5], ['1234,5', 1234.5], ['1234.5', 1234.5], ['0.234', 0.234], ['0,00001', 0.00001], [' 42 300,10 € ', 42300.1],
      ['1.000', 1000], ['42.300', 42300], ['1.234.567', 1234567], ['1.5', 1.5], ['.5', 0.5], ['7', 7],
      ['', null], ['ciao', null], ['-5', null], ['1e5', null], ['1,2,3', null], ['Infinity', null], ['0x10', null],
    ];
    for (const [text, value] of cases) expect(parseNumber(text), text).toBe(value);
  });

  it('conta i decimali anche dei numeri piccolissimi', () => {
    expect([1, 0.5, 0.00001, 1e-7, 1200].map(decimalsOf)).toEqual([0, 1, 5, 7, 0]);
  });

  it('arrotonda sempre per difetto, senza errori binari', () => {
    expect(floorTo(0.29, 2)).toBe(0.29);
    expect(floorTo(0.129999, 2)).toBe(0.12);
    expect(floorTo(1.005, 5)).toBe(1.005);
  });

  it('scrive i numeri all’italiana', () => {
    expect(number(1234.5, 2)).toBe('1.234,50');
    expect(number(3, 2, 2, true)).toBe('+3,00');
    expect(new EuroPipe().transform(42300.126)).toBe('42.300,13 €');
    expect(new EuroPipe().transform(null)).toBe('–');
    expect(new NumPipe().transform(0.05)).toBe('0,05');
  });
});
