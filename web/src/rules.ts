import type { Period, Rule } from './api';

export type Kind = Rule['type'];
/** Where you are in the landscape: two positions, not two numbers. */
export interface Spot { x: number; y: number }

const steps = (from: number, by: number) => Array.from({ length: 14 }, (_, i) => from + i * by);

/** The same grid as Landscape.Kind in strategy-service. */
export const RULES: Record<Kind, {
  name: string; xs: number[]; ys: number[]; x: string; y: string; suffix: [string, string]; start: Spot;
  make: (x: number, y: number) => Rule; says: (x: number, y: number, unit: string) => string;
}> = {
  CROSSOVER: {
    name: 'Two averages', xs: steps(2, 2), ys: steps(10, 10), x: 'Short average', y: 'Long average', suffix: ['', ''], start: { x: 4, y: 4 },
    make: (fast, slow) => ({ type: 'CROSSOVER', fast, slow }),
    says: (x, y, unit) => `Own shares while the average of the last ${x} ${unit} is above the average of the last ${y}.`,
  },
  DIP: {
    name: 'Buy the dip', xs: steps(5, 5), ys: steps(0.5, 0.5), x: 'Normal price', y: 'Buy below it by', suffix: ['', '%'], start: { x: 3, y: 3 },
    make: (average, percent) => ({ type: 'DIP', average, percent }),
    says: (x, y, unit) => `Buy when the price is ${y}% below the average of the last ${x} ${unit}. Sell when it is back there.`,
  },
  BREAKOUT: {
    name: 'Breakout', xs: steps(5, 5), ys: steps(5, 5), x: 'Buy above the last', y: 'Sell below the last', suffix: ['', ''], start: { x: 3, y: 1 },
    make: (high, low) => ({ type: 'BREAKOUT', high, low }),
    says: (x, y, unit) => `Buy when the price is higher than in all of the last ${x} ${unit}. Sell when it is lower than in the last ${y}.`,
  },
};

export const PERIODS: Record<Period, { name: string; unit: string }> = {
  FIVE_YEARS: { name: '5 years, daily', unit: 'days' },
  ONE_YEAR: { name: '1 year, hourly', unit: 'hours' },
  ONE_MONTH: { name: '1 month, every 5 minutes', unit: 'steps' },
};

/** The spot you asked for, or the nearest one that makes sense: a short average has to be shorter than the long one. */
export function allowed(kind: Kind, { x, y }: Spot, moved: 'x' | 'y' = 'x'): Spot {
  if (kind !== 'CROSSOVER') return { x, y };
  const { xs, ys } = RULES.CROSSOVER;
  if (xs[x] < ys[y]) return { x, y };
  return moved === 'x' ? { x, y: ys.findIndex((v) => v > xs[x]) } : { x: xs.findLastIndex((v) => v < ys[y]), y };
}

export const ruleAt = (kind: Kind, { x, y }: Spot) => RULES[kind].make(RULES[kind].xs[x], RULES[kind].ys[y]);

export function describe(rule: Rule): string {
  if (rule.type === 'CROSSOVER') return `${RULES.CROSSOVER.name}, ${rule.fast} and ${rule.slow}`;
  if (rule.type === 'DIP') return `${RULES.DIP.name}, ${rule.percent}% below the average of ${rule.average}`;
  return `${RULES.BREAKOUT.name}, above ${rule.high} and below ${rule.low}`;
}
