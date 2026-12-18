import { describe, expect, it } from 'vitest';
import { percent, roundTo, signed, whatIf, type RestingOrder } from './money';

const sell = (price: number, remaining: number): RestingOrder => ({ id: 1, side: 'SELL', price, remaining });
const buy = (price: number, remaining: number): RestingOrder => ({ id: 2, side: 'BUY', price, remaining });

describe('whatIf', () => {
  it('moves the value of every share you hold', () => {
    expect(whatIf(250_000, 264_000, 12, [])).toEqual({ change: 12 * 14_000, crossed: [], sharesAfter: 12 });
  });

  it('a sell order on the way caps the gain at its own price', () => {
    const result = whatIf(250_000, 264_000, 12, [sell(260_000, 10)]);
    expect(result.change).toBe(10 * 10_000 + 2 * 14_000);
    expect(result.sharesAfter).toBe(2);
  });

  it('a buy order on the way down adds shares that then keep falling', () => {
    const result = whatIf(250_000, 240_000, 0, [buy(245_000, 10)]);
    expect(result.change).toBe(-10 * 5_000);
    expect(result.sharesAfter).toBe(10);
  });

  it('ignores orders beyond the target', () => {
    expect(whatIf(250_000, 255_000, 5, [sell(260_000, 5), buy(240_000, 5)]).crossed).toEqual([]);
  });
});

it('formats the Indian way, with real minus signs', () => {
  expect(signed(10_000_000)).toBe('+₹1,00,000.00');
  expect(signed(-150)).toBe('−₹1.50');
  expect(percent(200, 190)).toBe('−5.00%');
  expect(roundTo(250_003, 5)).toBe(250_005);
});

describe('whatIf with a stop-loss and a target', () => {
  const stop = { id: 7, side: 'SELL' as const, quantity: 10, lower: 245_000, upper: 258_000 };

  it('the stop limits the loss', () => {
    const r = whatIf(250_000, 230_000, 10, [], [stop]);
    expect(r.change).toBe(-10 * 5_000);
    expect(r.sharesAfter).toBe(0);
  });
  it('the target takes the gain, and only one of the two is used', () => {
    const r = whatIf(250_000, 270_000, 10, [], [stop]);
    expect(r.change).toBe(10 * 8_000);
    expect(r.crossed).toHaveLength(1);
  });
  it('a nearer sell order can leave the stop without shares', () => {
    const r = whatIf(250_000, 260_000, 10, [sell(255_000, 10)], [stop]);
    expect(r.change).toBe(10 * 5_000);
    expect(r.crossed).toHaveLength(1);
  });
  it('does nothing while the price stays between them', () => {
    expect(whatIf(250_000, 252_000, 10, [], [stop]).crossed).toEqual([]);
  });
});
