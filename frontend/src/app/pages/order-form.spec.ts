import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Api } from '../core/api';
import { Book, NewOrder, Order, Portfolio, Ticker } from '../core/models';
import { OrderForm } from './order-form';

const ticker = { symbol: 'BTC-EUR', base: 'BTC', label: 'Bitcoin', priceDecimals: 2, quantityDecimals: 5, last: 40000, halted: false } as Ticker;
const portfolio = { fee: 0.001, holdings: [{ asset: 'EUR', available: 1000 }, { asset: 'BTC', available: 0.5 }] } as Portfolio;
const book: Book = { bids: [[39990, 1]], asks: [[40010, 1]] };

describe('modulo degli ordini', () => {
  let fixture: ComponentFixture<OrderForm>, element: HTMLElement;
  const place = vi.fn<(order: NewOrder) => Promise<Order>>();

  beforeEach(async () => {
    place.mockReset().mockResolvedValue({ status: 'OPEN', filled: 0, side: 'BUY' } as Order);
    TestBed.configureTestingModule({ providers: [{ provide: Api, useValue: { place } }] });
    fixture = TestBed.createComponent(OrderForm);
    fixture.componentRef.setInput('ticker', ticker);
    fixture.componentRef.setInput('portfolio', portfolio);
    fixture.componentRef.setInput('book', book);
    element = fixture.nativeElement;
    await fixture.whenStable();
  });

  const button = (text: string) => [...element.querySelectorAll('button')].find((b) => b.textContent!.trim() === text)!;
  const click = async (text: string) => { button(text).click(); await fixture.whenStable(); };
  const inputs = () => [...element.querySelectorAll('input')];
  const type = async (index: number, value: string) => {
    inputs()[index].value = value;
    inputs()[index].dispatchEvent(new Event('input'));
    await fixture.whenStable();
  };
  const submit = async () => { element.querySelector('form')!.dispatchEvent(new Event('submit')); await fixture.whenStable(); };
  const problem = () => element.querySelector('.problem')?.textContent;

  it('parte dal prezzo di mercato e invia i numeri giusti', async () => {
    expect(inputs()[0].value).toBe('40000');
    await type(0, '39.500,50');
    await type(1, '0,01');
    expect(element.querySelector('.summary')!.textContent).toContain('395,01 €');
    await submit();
    expect(place).toHaveBeenCalledWith(expect.objectContaining({ market: 'BTC-EUR', side: 'BUY', type: 'LIMIT', price: 39500.5, quantity: 0.01 }));
    expect(inputs()[1].value).toBe('');
  });

  it('spiega gli errori senza disturbare il server', async () => {
    await submit();
    expect(problem()).toContain('quantità maggiore di zero');
    await type(1, '0,000001');
    await submit();
    expect(problem()).toContain('5 decimali');
    await type(0, 'tanto');
    await submit();
    expect(problem()).toContain('Scrivi un prezzo');
    expect(place).not.toHaveBeenCalled();
  });

  it('il 100% lascia spazio alla commissione', async () => {
    await click('100%');
    // 1000 / (40000 × 1,001) = 0,024975…, arrotondato per difetto
    expect(inputs()[1].value).toBe('0,02497');
    await click('Vendi');
    await click('50%');
    expect(inputs()[1].value).toBe('0,25');
  });

  it('dopo un errore riprova con lo stesso codice, così non nascono due ordini', async () => {
    place.mockRejectedValueOnce(new Error('rete'));
    await type(1, '0,01');
    await submit();
    expect(problem()).toContain('andato storto');
    await submit();
    const [first, second] = place.mock.calls.map(([order]) => order.clientId);
    expect(first).toBeTruthy();
    expect(second).toBe(first);
    await type(1, '0,01');
    await submit();
    expect(place.mock.calls[2][0].clientId).not.toBe(first);
  });

  it('a mercato non invia nessun prezzo e a mercato sospeso non invia niente', async () => {
    await click('A mercato');
    expect(inputs()).toHaveLength(1);
    await type(0, '0,01');
    await submit();
    expect(place).toHaveBeenCalledWith(expect.objectContaining({ type: 'MARKET', price: null }));
    fixture.componentRef.setInput('ticker', { ...ticker, halted: true });
    await fixture.whenStable();
    await type(0, '0,01');
    await submit();
    expect(place).toHaveBeenCalledTimes(1);
    expect(element.textContent).toContain('Mercato sospeso');
  });
});
