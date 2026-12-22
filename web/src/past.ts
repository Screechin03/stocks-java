import type { BookFrame, Film, Layout, PastStep } from './api';
import { inr } from './money';

export const FRAMES = 72;
const MINUTE = 60_000;
export const LENGTHS = [
  { ms: 10 * MINUTE, name: '10 min' },
  { ms: 60 * MINUTE, name: '1 hour' },
  { ms: 24 * 60 * MINUTE, name: '1 day' },
  { ms: 7 * 24 * 60 * MINUTE, name: '7 days' },
];

export interface Span { from: number; to: number }

/** A stretch of this length with the moment in its middle, but never into the future. */
export function spanAround(at: number, length: number, now: number): Span {
  const to = Math.min(now, at + length / 2);
  return { from: to - length, to };
}

/** Where a moment is in the film, as a number of pictures: 2.5 = half way between the third and the fourth. */
export function place(film: Film, at: number) {
  const from = Date.parse(film.frames[0].at);
  const to = Date.parse(film.frames[film.frames.length - 1].at);
  return Math.max(0, Math.min(1, (at - from) / (to - from))) * (film.frames.length - 1);
}

export const momentOf = (film: Film, t: number) => {
  const from = Date.parse(film.frames[0].at);
  const to = Date.parse(film.frames[film.frames.length - 1].at);
  return from + (t / (film.frames.length - 1)) * (to - from);
};

export const priceOf = (l: Layout, column: number) => l.first + column * l.step;

/** The best few prices on each side, nearest to the market first. */
export function ladder(l: Layout, sizes: number[], rows: number) {
  const bids: { price: number; quantity: number }[] = [];
  const asks: { price: number; quantity: number }[] = [];
  sizes.forEach((q, i) => {
    if (q > 0) bids.unshift({ price: priceOf(l, i), quantity: q });
    if (q < 0) asks.push({ price: priceOf(l, i), quantity: -q });
  });
  return { bids: bids.slice(0, rows), asks: asks.slice(0, rows) };
}

const number = new Intl.NumberFormat('en-IN');
const count = (n: number) => `${number.format(n)} ${n === 1 ? 'share' : 'shares'}`;

export const wish = (s: PastStep) =>
  s.side === null ? `Take back an order for ${count(s.quantity)}`
    : `${s.side === 'BUY' ? 'Buy' : 'Sell'} ${number.format(s.quantity)} at ${s.price ? inr(s.price) : 'any price'}`;

export function outcome(s: PastStep) {
  const got = s.deals.reduce((n, d) => n + d.quantity, 0);
  const rest = s.quantity - got;
  const prices = s.deals.map((d) => d.price);
  const [low, high] = [Math.min(...prices), Math.max(...prices)];
  const done = `${s.side === 'BUY' ? 'Bought' : 'Sold'} ${got === s.quantity ? '' : `${number.format(got)} `}at ${low === high ? inr(low) : `${inr(low)} to ${inr(high)}`}`;
  switch (s.result) {
    case 'OPEN': return 'Waits in line';
    case 'FILLED': return done;
    case 'PARTIALLY_FILLED': return `${done}, ${number.format(rest)} wait in line`;
    case 'EXPIRED': return got ? `${done}, nobody left for the other ${number.format(rest)}` : 'Nobody was there';
    case 'CANCELLED': return 'Left the line';
    case 'REJECTED': return 'Refused';
  }
}

/** The picture to show: exactly after the chosen order, or the last one of the film before this moment. */
export const pictureAt = (film: Film, at: number, step: PastStep | null): BookFrame => step?.after ?? film.frames[Math.floor(place(film, at) + 1e-6)];
