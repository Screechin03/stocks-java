import { describe, expect, it } from 'vitest';
import type { Film, PastStep } from './api';
import { ladder, momentOf, outcome, pictureAt, place, spanAround, wish } from './past';

const at = (s: number) => new Date(1_800_000_000_000 + s * 1000).toISOString();
const frame = (s: number, sizes: number[]) => ({ at: at(s), bid: 100, ask: 110, sizes, mine: [] });
const film: Film = { symbol: 'TCS', since: at(0), layout: { first: 90, step: 10, columns: 4 }, frames: [frame(0, [5, 0, 0, -1]), frame(10, [0, 5, -2, 0]), frame(20, [0, 0, 7, -3])] };
const step = (s: Partial<PastStep>): PastStep => ({ offset: 1, at: at(12), orderId: 9, side: 'BUY', price: 35_000, quantity: 10, result: 'OPEN', deals: [], after: frame(12, [1, 1, 1, 1]), ...s });

describe('moments', () => {
  it('finds a moment in the film and back', () => {
    const t = Date.parse(at(15));
    expect(place(film, t)).toBe(1.5);
    expect(momentOf(film, 1.5)).toBe(t);
    expect(place(film, t - 1e9)).toBe(0);
    expect(place(film, t + 1e9)).toBe(2);
  });
  it('shows the past, never the next picture early', () => {
    expect(pictureAt(film, Date.parse(at(9.9)), null).at).toBe(at(0));
    expect(pictureAt(film, Date.parse(at(10)), null).at).toBe(at(10));
    expect(pictureAt(film, Date.parse(at(12)), step({})).at).toBe(at(12));
  });
  it('never asks for the future', () => {
    expect(spanAround(1000, 400, 5000)).toEqual({ from: 800, to: 1200 });
    expect(spanAround(1000, 400, 1100)).toEqual({ from: 700, to: 1100 });
  });
});

it('lists buyers and sellers from the market outwards', () => {
  expect(ladder(film.layout, [5, 6, -7, -8], 5)).toEqual({ bids: [{ price: 100, quantity: 6 }, { price: 90, quantity: 5 }], asks: [{ price: 110, quantity: 7 }, { price: 120, quantity: 8 }] });
});

describe('orders in words', () => {
  it('says what somebody wanted', () => {
    expect(wish(step({}))).toBe('Buy 10 at ₹350.00');
    expect(wish(step({ side: 'SELL', price: 0 }))).toBe('Sell 10 at any price');
    expect(wish(step({ side: null, quantity: 1 }))).toBe('Take back an order for 1 share');
  });
  it('says what they got', () => {
    expect(outcome(step({ result: 'FILLED', deals: [{ price: 35_000, quantity: 10 }] }))).toBe('Bought at ₹350.00');
    expect(outcome(step({ side: 'SELL', result: 'PARTIALLY_FILLED', deals: [{ price: 35_000, quantity: 3 }, { price: 34_900, quantity: 1 }] }))).toBe('Sold 4 at ₹349.00 to ₹350.00, 6 wait in line');
    expect(outcome(step({ result: 'EXPIRED' }))).toBe('Nobody was there');
  });
});
