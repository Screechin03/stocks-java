import { expect, it } from 'vitest';
import { aggregate, base, movingAverage, type Candle, type Quote } from './market';

const candle = (time: number, close: number): Candle => ({ time, open: close, high: close, low: close, close, volume: 1 });

it('averages the last few closing prices', () => {
  expect(movingAverage([1, 2, 3, 7].map((c, i) => candle(i, c)), 3)).toEqual([null, null, 2, 4]);
  expect(movingAverage([], 3)).toEqual([]);
});

it('merges small candles into bigger ones', () => {
  expect(aggregate([candle(0, 10), candle(5, 14), candle(30, 9)], 30).map((c) => [c.time, c.high, c.close, c.volume]))
    .toEqual([[0, 14, 14, 2], [30, 9, 9, 1]]);
});

it('measures the day against the real close, then ours, then the first price', () => {
  const quote = (previousClose: number) => ({ day: { previousClose, open: 100 } }) as Quote;
  expect([base(quote(95), 90), base(quote(95)), base(quote(0)), base(undefined)]).toEqual([90, 95, 100, 0]);
});
