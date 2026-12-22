/**
 * The numbers traders, quants and economists use, written out plainly. Pure functions without React, so every one is
 * tested on its own (quant.test.ts). Prices can be in any unit; returns are fractions (0.01 = 1%).
 */

export const sum = (x: number[]) => x.reduce((a, b) => a + b, 0);
export const mean = (x: number[]) => (x.length ? sum(x) / x.length : NaN);

/** Sample standard deviation: divided by n - 1, because the mean was estimated from the same numbers. */
export function stdev(x: number[]) {
  if (x.length < 2) return NaN;
  const m = mean(x);
  return Math.sqrt(sum(x.map((v) => (v - m) ** 2)) / (x.length - 1));
}

/** Log returns: they add up over time, and a fall of 50% and a rise of 100% are the same size. */
export function returns(prices: number[]) {
  const out: number[] = [];
  for (let i = 1; i < prices.length; i++) if (prices[i - 1] > 0 && prices[i] > 0) out.push(Math.log(prices[i] / prices[i - 1]));
  return out;
}

/** 0 for a symmetric distribution. Negative: rare big falls (crashes), the usual shape of share prices. */
export function skewness(x: number[]) {
  const m = mean(x);
  const s = Math.sqrt(mean(x.map((v) => (v - m) ** 2)));
  return x.length < 3 || !s ? NaN : mean(x.map((v) => ((v - m) / s) ** 3));
}

/** Excess kurtosis: 0 for the normal distribution. Above 0: "fat tails", big moves happen more often than the bell curve says. */
export function kurtosis(x: number[]) {
  const m = mean(x);
  const s2 = mean(x.map((v) => (v - m) ** 2));
  return x.length < 4 || !s2 ? NaN : mean(x.map((v) => (v - m) ** 4)) / s2 ** 2 - 3;
}

/** Jarque-Bera: how far from normal the shape is. Above 5.99, normality is rejected at 95% confidence. */
export const jarqueBera = (x: number[]) => (x.length / 6) * (skewness(x) ** 2 + kurtosis(x) ** 2 / 4);

/** How much a return says about the next one. Lag 1 below 0: moves tend to reverse (bid-ask bounce, mean reversion). */
export function autocorrelation(x: number[], lag: number) {
  if (x.length <= lag + 1) return NaN;
  const m = mean(x);
  const variance = sum(x.map((v) => (v - m) ** 2));
  let covariance = 0;
  for (let i = lag; i < x.length; i++) covariance += (x[i] - m) * (x[i - lag] - m);
  return variance ? covariance / variance : NaN;
}

/**
 * Variance ratio (Lo and MacKinlay): the variance of q-step returns over q times the variance of 1-step returns.
 * 1 = a random walk. Above 1: trends continue (momentum). Below 1: they reverse (mean reversion).
 */
export function varianceRatio(x: number[], q: number) {
  if (x.length < q * 4) return NaN;
  const long: number[] = [];
  for (let i = q; i <= x.length; i++) long.push(sum(x.slice(i - q, i)));
  return stdev(long) ** 2 / (q * stdev(x) ** 2);
}

/** The value below which a fraction p of the numbers lie, with linear interpolation. */
export function quantile(x: number[], p: number) {
  if (!x.length) return NaN;
  const s = [...x].sort((a, b) => a - b);
  const at = (s.length - 1) * p;
  const low = Math.floor(at);
  return s[low] + (s[Math.min(low + 1, s.length - 1)] - s[low]) * (at - low);
}

/**
 * Value at Risk, from history: the loss that was not exceeded in a fraction `confidence` of the periods.
 * Expected shortfall (CVaR): the average loss in the remaining, worst periods. It sees how bad the tail is; VaR doesn't.
 * Both as positive fractions: 0.02 = a 2% loss.
 */
export function valueAtRisk(x: number[], confidence = 0.95) {
  const cut = quantile(x, 1 - confidence);
  const tail = x.filter((v) => v <= cut);
  return { var: -cut, shortfall: -mean(tail) };
}

/** The deepest fall from a high, as a fraction, and the fall at every point (the "underwater" curve). */
export function drawdown(values: number[]) {
  let peak = -Infinity;
  let worst = 0;
  let at = -1;
  const under = values.map((v, i) => {
    peak = Math.max(peak, v);
    const d = peak > 0 ? v / peak - 1 : 0;
    if (d < worst) { worst = d; at = i; }
    return d;
  });
  return { max: -worst, at, under };
}

/** Return per unit of risk, per year. perYear: how many periods a year has. 0 = no better than cash. */
export function sharpe(x: number[], perYear: number, riskFreePerYear = 0) {
  const excess = x.map((v) => v - riskFreePerYear / perYear);
  return (mean(excess) / stdev(excess)) * Math.sqrt(perYear);
}

/** Like Sharpe, but only falls count as risk: a strategy is not punished for jumping up. */
export function sortino(x: number[], perYear: number) {
  const downside = Math.sqrt(mean(x.map((v) => Math.min(0, v) ** 2)));
  return downside ? (mean(x) / downside) * Math.sqrt(perYear) : NaN;
}

/** Least squares y = a + b x. r2: the share of y's variation that x explains. */
export function regression(x: number[], y: number[]) {
  const mx = mean(x);
  const my = mean(y);
  let sxy = 0;
  let sxx = 0;
  let syy = 0;
  for (let i = 0; i < x.length; i++) {
    sxy += (x[i] - mx) * (y[i] - my);
    sxx += (x[i] - mx) ** 2;
    syy += (y[i] - my) ** 2;
  }
  const slope = sxx ? sxy / sxx : NaN;
  return { slope, intercept: my - slope * mx, r2: sxx && syy ? (sxy * sxy) / (sxx * syy) : NaN };
}

export function correlation(a: number[], b: number[]) {
  const n = Math.min(a.length, b.length);
  if (n < 3) return NaN;
  const { slope, r2 } = regression(a.slice(-n), b.slice(-n));
  return Math.sign(slope) * Math.sqrt(r2);
}

/** How much a share moves with the market: 1.5 = 1.5% when the market moves 1%. */
export const beta = (share: number[], market: number[]) => {
  const n = Math.min(share.length, market.length);
  return regression(market.slice(-n), share.slice(-n)).slope;
};

/**
 * Roll's estimate of the spread, from prices alone: trades bounce between bid and ask, which makes price changes
 * negatively correlated. spread = 2 * sqrt(-cov(change, previous change)). null when there is no bounce to see.
 */
export function rollSpread(prices: number[]) {
  const d = prices.slice(1).map((p, i) => p - prices[i]);
  if (d.length < 3) return null;
  const a = d.slice(1);
  const b = d.slice(0, -1);
  const ma = mean(a);
  const mb = mean(b);
  const cov = sum(a.map((v, i) => (v - ma) * (b[i] - mb))) / (a.length - 1);
  return cov < 0 ? 2 * Math.sqrt(-cov) : null;
}

/** Amihud illiquidity: the average price move per rupee traded. Higher = thinner market: money moves it more. */
export function amihud(r: number[], turnover: number[]) {
  const pairs = r.map((v, i) => [Math.abs(v), turnover[i]]).filter(([, t]) => t > 0);
  return pairs.length ? mean(pairs.map(([v, t]) => v / t)) : NaN;
}

export interface Level { price: number; quantity: number }

/** What the order book says right now. Prices as given; spread also in basis points (1 bp = 0.01%). */
export function bookShape(bids: Level[], asks: Level[], depth = 5) {
  const bid = bids[0];
  const ask = asks[0];
  if (!bid || !ask) return null;
  const mid = (bid.price + ask.price) / 2;
  const top = (side: Level[]) => sum(side.slice(0, depth).map((l) => l.quantity));
  const wanted = top(bids);
  const offered = top(asks);
  return {
    mid,
    spread: ask.price - bid.price,
    spreadBps: ((ask.price - bid.price) / mid) * 10_000,
    /** where the next trade is more likely: weighted towards the side with fewer shares waiting */
    microprice: (bid.price * ask.quantity + ask.price * bid.quantity) / (bid.quantity + ask.quantity),
    /** -1 = only sellers waiting, +1 = only buyers */
    imbalance: wanted + offered ? (wanted - offered) / (wanted + offered) : 0,
    wanted,
    offered,
  };
}

/** Running totals from the best price outwards: the shape of a depth chart. */
export const cumulative = (side: Level[]) => {
  let total = 0;
  return side.map((l) => ({ price: l.price, quantity: (total += l.quantity) }));
};

/** Bins of equal width. normal: how many a normal distribution with the same mean and spread would put in each. */
export function histogram(x: number[], bins: number) {
  if (!x.length) return [];
  const low = Math.min(...x);
  const high = Math.max(...x);
  const width = (high - low) / bins || 1;
  const counts = Array<number>(bins).fill(0);
  for (const v of x) counts[Math.min(bins - 1, Math.floor((v - low) / width))]++;
  const m = mean(x);
  const s = stdev(x);
  return counts.map((count, i) => {
    const centre = low + (i + 0.5) * width;
    const normal = s ? (x.length * width * Math.exp(-(((centre - m) / s) ** 2) / 2)) / (s * Math.sqrt(2 * Math.PI)) : 0;
    return { from: low + i * width, to: low + (i + 1) * width, count, normal };
  });
}

export interface Fill { symbol: string; side: 'BUY' | 'SELL'; quantity: number; price: number; at: number }
export interface Trip {
  symbol: string; direction: 'LONG' | 'SHORT'; quantity: number;
  openedAt: number; openPrice: number; closedAt: number; closePrice: number;
  /** in the unit of the prices, for all shares */
  pnl: number;
  /** of the money at stake */
  gain: number;
}

/**
 * Round trips: every share bought is matched with the first share sold after it, first in, first out. Selling with
 * nothing bought opens a short, and buying closes it. Shares still open at the end are not a trip yet.
 */
export function roundTrips(fills: Fill[]): Trip[] {
  const trips: Trip[] = [];
  const open = new Map<string, { direction: 'LONG' | 'SHORT'; quantity: number; price: number; at: number }[]>();
  for (const f of [...fills].sort((a, b) => a.at - b.at)) {
    const lots = open.get(f.symbol) ?? [];
    open.set(f.symbol, lots);
    const closing = f.side === 'BUY' ? 'SHORT' : 'LONG';
    let left = f.quantity;
    while (left > 0 && lots.length && lots[0].direction === closing) {
      const lot = lots[0];
      const n = Math.min(left, lot.quantity);
      const pnl = (closing === 'LONG' ? f.price - lot.price : lot.price - f.price) * n;
      trips.push({ symbol: f.symbol, direction: closing, quantity: n, openedAt: lot.at, openPrice: lot.price, closedAt: f.at, closePrice: f.price, pnl, gain: pnl / (lot.price * n) });
      lot.quantity -= n;
      left -= n;
      if (!lot.quantity) lots.shift();
    }
    if (left > 0) lots.push({ direction: f.side === 'BUY' ? 'LONG' : 'SHORT', quantity: left, price: f.price, at: f.at });
  }
  return trips;
}

/** The trader's report card. All money in the unit of the trips. */
export function scorecard(trips: Trip[]) {
  const wins = trips.filter((t) => t.pnl > 0);
  const losses = trips.filter((t) => t.pnl < 0);
  const won = sum(wins.map((t) => t.pnl));
  const lost = -sum(losses.map((t) => t.pnl));
  const winRate = trips.length ? wins.length / trips.length : NaN;
  const averageWin = wins.length ? won / wins.length : NaN;
  const averageLoss = losses.length ? lost / losses.length : NaN;
  const payoff = averageWin / averageLoss;
  let streak = 0;
  let longestLosing = 0;
  for (const t of trips) {
    streak = t.pnl < 0 ? streak + 1 : 0;
    longestLosing = Math.max(longestLosing, streak);
  }
  return {
    trips: trips.length,
    pnl: won - lost,
    winRate,
    averageWin,
    averageLoss,
    /** what you win on average for every rupee you lose, per trip */
    payoff,
    /** all wins over all losses. Above 1 = making money */
    profitFactor: lost ? won / lost : won ? Infinity : NaN,
    /** what one trip brings on average */
    expectancy: trips.length ? (won - lost) / trips.length : NaN,
    /** Kelly: the share of your money a bet with these odds deserves. Below 0: this way of trading loses */
    kelly: Number.isFinite(payoff) ? winRate - (1 - winRate) / payoff : NaN,
    averageHoldSeconds: trips.length ? mean(trips.map((t) => (t.closedAt - t.openedAt) / 1000)) : NaN,
    longestLosing,
    best: trips.length ? Math.max(...trips.map((t) => t.pnl)) : NaN,
    worst: trips.length ? Math.min(...trips.map((t) => t.pnl)) : NaN,
  };
}

/**
 * Queueing. Little's law: orders inside = arrivals per second x seconds each spends inside. True for any system that
 * keeps up, whatever is inside.
 * M/M/1: one server that can do `capacity` per second, random arrivals. Time inside = 1 / (capacity - arrivals):
 * it explodes as arrivals get close to capacity, which is the bend in every load test.
 */
export const littlesLaw = (perSecond: number, seconds: number) => perSecond * seconds;
export const queueTime = (arrivals: number, capacity: number) => (arrivals < capacity ? 1 / (capacity - arrivals) : Infinity);
/** The capacity that explains a measured time at a measured rate, if it were one M/M/1 queue. */
export const capacityFrom = (arrivals: number, seconds: number) => arrivals + 1 / seconds;

/** A trading year: 252 days of 6.25 hours, like the NSE. Used to put any period on a yearly scale. */
export const TRADING_YEAR_SECONDS = 252 * 6.25 * 3600;
export const perYear = (periodSeconds: number) => TRADING_YEAR_SECONDS / periodSeconds;

/**
 * Least squares with the uncertainty of its answers. se: standard errors; t: how many standard errors from 0.
 * |t| above about 2 = unlikely to be chance (95%). ci: 95% confidence intervals, normal approximation.
 */
export function fit(x: number[], y: number[]) {
  const n = Math.min(x.length, y.length);
  const { slope, intercept, r2 } = regression(x.slice(0, n), y.slice(0, n));
  const mx = mean(x.slice(0, n));
  const sxx = sum(x.slice(0, n).map((v) => (v - mx) ** 2));
  const residual = sum(y.slice(0, n).map((v, i) => (v - intercept - slope * x[i]) ** 2));
  const s2 = n > 2 ? residual / (n - 2) : NaN;
  const seSlope = Math.sqrt(s2 / sxx);
  const seIntercept = Math.sqrt(s2 * (1 / n + (mx * mx) / sxx));
  return {
    n, slope, intercept, r2, seSlope, seIntercept,
    tSlope: slope / seSlope, tIntercept: intercept / seIntercept,
    slopeCi: [slope - 1.96 * seSlope, slope + 1.96 * seSlope] as const,
    interceptCi: [intercept - 1.96 * seIntercept, intercept + 1.96 * seIntercept] as const,
  };
}

/** The standard normal distribution's cumulative probability (Abramowitz and Stegun 7.1.26, error below 1e-7). */
export function normCdf(x: number) {
  const t = 1 / (1 + 0.3275911 * Math.abs(x) / Math.SQRT2);
  const poly = t * (0.254829592 + t * (-0.284496736 + t * (1.421413741 + t * (-1.453152027 + t * 1.061405429))));
  const erf = 1 - poly * Math.exp(-(x * x) / 2);
  return x >= 0 ? (1 + erf) / 2 : (1 - erf) / 2;
}

/** Black-Scholes for a European option. years 0 = what it pays now. */
export function blackScholes(kind: 'CALL' | 'PUT', spot: number, strike: number, years: number, rate: number, vol: number) {
  if (years <= 0 || vol <= 0) return Math.max(0, kind === 'CALL' ? spot - strike : strike - spot);
  const d1 = (Math.log(spot / strike) + (rate + (vol * vol) / 2) * years) / (vol * Math.sqrt(years));
  const d2 = d1 - vol * Math.sqrt(years);
  const k = strike * Math.exp(-rate * years);
  return kind === 'CALL' ? spot * normCdf(d1) - k * normCdf(d2) : k * normCdf(-d2) - spot * normCdf(-d1);
}

/**
 * What a market order of `quantity` would pay, eating through the book from the best price. levels: best first.
 * left: shares nobody offers. cost: against the middle price, as a fraction (0.001 = 10 bp).
 */
export function walkBook(levels: Level[], quantity: number, mid: number) {
  let left = quantity;
  let paid = 0;
  let used = 0;
  for (const l of levels) {
    if (left <= 0) break;
    const n = Math.min(left, l.quantity);
    paid += n * l.price;
    left -= n;
    used++;
  }
  const filled = quantity - left;
  const average = filled ? paid / filled : NaN;
  return { filled, left, average, levels: used, worst: used ? levels[used - 1].price : NaN, cost: Math.abs(average / mid - 1) };
}

/** Sample covariance matrix of series of equal length. */
export function covariance(series: number[][]) {
  const means = series.map(mean);
  const n = series[0]?.length ?? 0;
  return series.map((a, i) => series.map((b, j) => sum(a.map((v, k) => (v - means[i]) * (b[k] - means[j]))) / (n - 1)));
}

/** Return and risk of a mix. weights add up to what is invested; the rest is cash that earns `cash`. */
export function mix(weights: number[], means: number[], cov: number[][], cash = 0) {
  const invested = sum(weights);
  const ret = sum(weights.map((w, i) => w * means[i])) + (1 - invested) * cash;
  const variance = sum(weights.map((w, i) => sum(weights.map((v, j) => w * v * cov[i][j]))));
  return { ret, risk: Math.sqrt(Math.max(0, variance)) };
}

/** Each holding's share of the total risk: w_i (Cov w)_i / variance. They add up to 1. */
export function riskShares(weights: number[], cov: number[][]) {
  const marginal = weights.map((_, i) => sum(weights.map((w, j) => w * cov[i][j])));
  const variance = sum(weights.map((w, i) => w * marginal[i]));
  return weights.map((w, i) => (variance ? (w * marginal[i]) / variance : 0));
}

/** A random generator with a seed, so pictures don't jump on every render. */
export function seeded(seed: number) {
  let s = seed % 2147483647 || 1;
  return () => (s = (s * 16807) % 2147483647) / 2147483647;
}

/**
 * Many random fully invested mixes without borrowing or selling short: their cloud's upper edge is the efficient
 * frontier, the best return for each level of risk (Markowitz, 1952).
 */
export function frontier(means: number[], cov: number[][], count = 2000, seed = 7) {
  const random = seeded(seed);
  return Array.from({ length: count }, () => {
    const raw = means.map(() => -Math.log(random())); // uniform over all mixes (Dirichlet 1)
    const total = sum(raw);
    const weights = raw.map((r) => r / total);
    return { weights, ...mix(weights, means, cov) };
  });
}

/** Normal random numbers from uniform ones (Box-Muller). */
export function gaussian(random: () => number) {
  return Math.sqrt(-2 * Math.log(random() || 1e-12)) * Math.cos(2 * Math.PI * random());
}

/**
 * Where wealth could be after each of `steps` periods, if returns were normal with this drift and volatility per
 * period: the given quantiles over `paths` simulated paths (Monte Carlo).
 */
export function fan(start: number, drift: number, vol: number, steps: number, paths = 2000, quantiles = [0.05, 0.25, 0.5, 0.75, 0.95], seed = 11) {
  const random = seeded(seed);
  const at: number[][] = Array.from({ length: steps + 1 }, () => []);
  for (let p = 0; p < paths; p++) {
    let value = start;
    at[0].push(value);
    for (let s = 1; s <= steps; s++) {
      value *= Math.exp(drift - (vol * vol) / 2 + vol * gaussian(random));
      at[s].push(value);
    }
  }
  return quantiles.map((q) => at.map((values) => quantile(values, q)));
}
