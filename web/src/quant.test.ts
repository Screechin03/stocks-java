import { describe, expect, it } from 'vitest';
import {
  amihud, autocorrelation, beta, bookShape, capacityFrom, correlation, cumulative, drawdown, histogram, jarqueBera, kurtosis,
  littlesLaw, mean, queueTime, quantile, regression, returns, rollSpread, roundTrips, scorecard, sharpe, skewness, sortino,
  stdev, valueAtRisk, varianceRatio, type Fill, fit, normCdf, blackScholes, walkBook, covariance, mix, riskShares, frontier, fan,
} from './quant';

/** The same "random" numbers every run. */
function noise(n: number, seed = 1) {
  let s = seed;
  const next = () => ((s = (s * 16807) % 2147483647) / 2147483647);
  return Array.from({ length: n }, () => Math.sqrt(-2 * Math.log(next())) * Math.cos(2 * Math.PI * next()));
}

describe('describing numbers', () => {
  it('knows the basics', () => {
    expect(mean([1, 2, 3, 4])).toBe(2.5);
    expect(stdev([2, 4, 4, 4, 5, 5, 7, 9])).toBeCloseTo(2.138, 3);
    expect(returns([100, 110, 99])).toEqual([Math.log(1.1), Math.log(0.9)]);
    expect(quantile([1, 2, 3, 4, 5], 0.5)).toBe(3);
    expect(quantile([1, 2, 3, 4, 5], 0.25)).toBe(2);
  });
  it('sees the shape of a distribution', () => {
    const bell = noise(20_000);
    expect(skewness(bell)).toBeCloseTo(0, 1);
    expect(kurtosis(bell)).toBeCloseTo(0, 1);
    expect(jarqueBera(bell)).toBeLessThan(5.99);
    const crashes = [...noise(2000).map((v) => v * 0.01), -0.2, -0.25, -0.3];
    expect(skewness(crashes)).toBeLessThan(-1);
    expect(kurtosis(crashes)).toBeGreaterThan(10);
    expect(jarqueBera(crashes)).toBeGreaterThan(5.99);
  });
  it('finds memory in returns', () => {
    const walk = noise(5000);
    expect(Math.abs(autocorrelation(walk, 1))).toBeLessThan(0.05);
    expect(varianceRatio(walk, 5)).toBeCloseTo(1, 0);
    const bounce = walk.map((v, i) => v - (walk[i - 1] ?? 0)); // every move partly undone by the next
    expect(autocorrelation(bounce, 1)).toBeCloseTo(-0.5, 1);
    expect(varianceRatio(bounce, 5)).toBeLessThan(0.5);
  });
  it('bins numbers and compares them with the bell curve', () => {
    const h = histogram(noise(10_000), 20);
    expect(h.reduce((a, b) => a + b.count, 0)).toBe(10_000);
    const middle = h.reduce((a, b) => (b.count > a.count ? b : a));
    expect(middle.count / middle.normal).toBeCloseTo(1, 0);
  });
});

describe('risk', () => {
  it('measures the tail', () => {
    const r = Array.from({ length: 100 }, (_, i) => (i - 50) / 1000); // -5% .. +4.9%
    const { var: v, shortfall } = valueAtRisk(r, 0.95);
    expect(v).toBeCloseTo(0.04505, 4);
    expect(shortfall).toBeGreaterThan(v);
  });
  it('measures the deepest fall', () => {
    const d = drawdown([100, 120, 90, 130, 104]);
    expect(d.max).toBeCloseTo(0.25);
    expect(d.at).toBe(2);
    expect(d.under.at(-1)).toBeCloseTo(-0.2);
  });
  it('puts return per risk on a yearly scale', () => {
    const steady = [0.01, 0.012, 0.008, 0.011, 0.009];
    expect(sharpe(steady, 252)).toBeGreaterThan(50);
    expect(sharpe(steady.map((v) => -v), 252)).toBeLessThan(0);
    expect(sortino([0.02, -0.01, 0.02, -0.01], 1)).toBeCloseTo(0.5 / Math.sqrt(0.5), 5);
  });
});

describe('relations', () => {
  it('fits a line', () => {
    const r = regression([1, 2, 3, 4], [3, 5, 7, 9]);
    expect([r.slope, r.intercept, r.r2]).toEqual([2, 1, 1]);
  });
  it('measures moving together', () => {
    const market = noise(500);
    const share = market.map((v, i) => 1.5 * v + 0.1 * noise(500, 9)[i]);
    expect(beta(share, market)).toBeCloseTo(1.5, 1);
    expect(correlation(share, market)).toBeGreaterThan(0.99);
    expect(correlation(share.map((v) => -v), market)).toBeLessThan(-0.99);
  });
});

describe('the order book', () => {
  const bids = [{ price: 99, quantity: 300 }, { price: 98, quantity: 100 }];
  const asks = [{ price: 101, quantity: 100 }, { price: 102, quantity: 100 }];
  it('reads spread, imbalance and microprice', () => {
    const b = bookShape(bids, asks)!;
    expect(b.spread).toBe(2);
    expect(b.spreadBps).toBeCloseTo(200);
    expect(b.imbalance).toBeCloseTo(1 / 3);
    expect(b.microprice).toBeCloseTo(100.5); // more buyers waiting: the next trade is likelier near the ask
    expect(bookShape([], asks)).toBeNull();
    expect(cumulative(bids).map((l) => l.quantity)).toEqual([300, 400]);
  });
  it('sees the spread in prices that bounce', () => {
    const side = noise(20_000, 3); // each trade at the bid or the ask, at random: Roll's model
    const prices = side.map((v) => 100 + (v > 0 ? 0.5 : -0.5));
    expect(rollSpread(prices)).toBeCloseTo(1, 1);
    expect(rollSpread([1, 2, 3, 4, 5, 6])).toBeNull();
  });
  it('sees a thin market', () => {
    expect(amihud([0.01, -0.02], [1000, 1000])).toBeCloseTo(0.000015);
    expect(amihud([0.01, -0.02], [100_000, 100_000])).toBeLessThan(0.000001);
  });
});

describe('your trades', () => {
  const fill = (side: 'BUY' | 'SELL', quantity: number, price: number, at: number, symbol = 'TCS'): Fill => ({ symbol, side, quantity, price, at });
  it('matches the first shares bought with the first sold', () => {
    const trips = roundTrips([fill('BUY', 10, 100, 1), fill('BUY', 10, 110, 2), fill('SELL', 15, 120, 3)]);
    expect(trips.map((t) => [t.quantity, t.openPrice, t.pnl])).toEqual([[10, 100, 200], [5, 110, 50]]);
  });
  it('sees short sales too', () => {
    const [t] = roundTrips([fill('SELL', 5, 200, 1), fill('BUY', 5, 180, 2)]);
    expect([t.direction, t.pnl, t.gain]).toEqual(['SHORT', 100, 0.1]);
  });
  it('keeps markets apart', () => {
    expect(roundTrips([fill('BUY', 1, 100, 1, 'TCS'), fill('SELL', 1, 90, 2, 'INFY')])).toEqual([]);
  });
  it('grades a way of trading', () => {
    const trips = roundTrips([
      fill('BUY', 1, 100, 0), fill('SELL', 1, 130, 60_000),
      fill('BUY', 1, 100, 60_000), fill('SELL', 1, 90, 120_000),
      fill('BUY', 1, 100, 120_000), fill('SELL', 1, 90, 180_000),
    ]);
    const s = scorecard(trips);
    expect(s.winRate).toBeCloseTo(1 / 3);
    expect(s.payoff).toBe(3);
    expect(s.profitFactor).toBe(1.5);
    expect(s.expectancy).toBeCloseTo(10 / 3);
    expect(s.kelly).toBeCloseTo(1 / 3 - 2 / 3 / 3);
    expect(s.longestLosing).toBe(2);
    expect(s.averageHoldSeconds).toBe(60);
  });
});

describe('queues', () => {
  it('follows Little and M/M/1', () => {
    expect(littlesLaw(20, 0.05)).toBe(1);
    expect(queueTime(90, 100)).toBeCloseTo(0.1);
    expect(queueTime(100, 100)).toBe(Infinity);
    expect(capacityFrom(90, 0.1)).toBeCloseTo(100);
  });
});

describe('more tools', () => {
  it('knows how sure a fit is', () => {
    const x = noise(400, 5);
    const y = x.map((v, i) => 0.5 + 2 * v + noise(400, 6)[i]);
    const f = fit(x, y);
    expect(f.slope).toBeCloseTo(2, 0);
    expect(f.slopeCi[0]).toBeLessThan(2);
    expect(f.slopeCi[1]).toBeGreaterThan(2);
    expect(f.tIntercept).toBeGreaterThan(5);
    const none = fit(x, noise(400, 8));
    expect(Math.abs(none.tSlope)).toBeLessThan(3);
  });
  it('prices options like the textbook', () => {
    expect(normCdf(0)).toBeCloseTo(0.5, 6);
    expect(normCdf(1.96)).toBeCloseTo(0.975, 3);
    expect(blackScholes('CALL', 100, 100, 1, 0.05, 0.2)).toBeCloseTo(10.4506, 3);
    const call = blackScholes('CALL', 105, 100, 0.5, 0.065, 0.3);
    const put = blackScholes('PUT', 105, 100, 0.5, 0.065, 0.3);
    expect(call - put).toBeCloseTo(105 - 100 * Math.exp(-0.065 * 0.5), 6); // put-call parity
    expect(blackScholes('PUT', 90, 100, 0, 0.065, 0.3)).toBe(10);
  });
  it('walks the book', () => {
    const asks = [{ price: 101, quantity: 10 }, { price: 102, quantity: 10 }, { price: 105, quantity: 5 }];
    const w = walkBook(asks, 15, 100);
    expect([w.filled, w.left, w.levels, w.worst]).toEqual([15, 0, 2, 102]);
    expect(w.average).toBeCloseTo((10 * 101 + 5 * 102) / 15);
    expect(walkBook(asks, 40, 100).left).toBe(15);
  });
  it('adds up risk', () => {
    const cov = [[0.04, 0.01], [0.01, 0.09]];
    expect(covariance([[1, 2, 3, 4], [2, 4, 6, 8]])[0][1]).toBeCloseTo(10 / 3);
    const m = mix([0.5, 0.5], [0.1, 0.2], cov);
    expect(m.ret).toBeCloseTo(0.15);
    expect(m.risk).toBeCloseTo(Math.sqrt(0.25 * 0.04 + 0.25 * 0.09 + 2 * 0.25 * 0.01));
    expect(mix([0.5, 0], [0.1, 0.2], cov, 0.05).ret).toBeCloseTo(0.075); // half in cash
    const shares = riskShares([0.5, 0.5], cov);
    expect(shares[0] + shares[1]).toBeCloseTo(1);
    expect(shares[1]).toBeGreaterThan(shares[0]);
  });
  it('draws a frontier and a fan', () => {
    const cloud = frontier([0.1, 0.2], [[0.04, 0], [0, 0.09]], 500);
    expect(cloud.every((p) => Math.abs(p.weights[0] + p.weights[1] - 1) < 1e-9)).toBe(true);
    expect(Math.min(...cloud.map((p) => p.risk))).toBeLessThan(0.17); // diversification: below both alone (0.2, 0.3)
    const [low, , middle, , high] = fan(100, 0, 0.01, 100, 2000);
    expect(middle[100]).toBeCloseTo(100 * Math.exp(-0.005), -0.5);
    expect(low[100]).toBeLessThan(middle[100]);
    expect(high[100]).toBeGreaterThan(middle[100]);
    expect(high[50] - low[50]).toBeLessThan(high[100] - low[100]); // uncertainty grows with time
  });
});
