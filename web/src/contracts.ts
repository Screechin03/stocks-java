import type { Greeks, MyOptions, OptionBoard, Quote } from './api';
import { inr, signed } from './money';

export type OptionKind = 'CALL' | 'PUT';
/** strikePaise: the level it pays above (a call) or below (a put). One unit pays ₹1 for every point beyond it. */
export interface Contract { underlying: string; expiry: Date; strikePaise: number; kind: OptionKind }

const NAME = /^([^-]+)-(\d{2})(\d{2})(\d{2})(\d{2})(\d{2})-([1-9]\d{0,8})-([CP])$/;
const INDIA = 'Asia/Kolkata';
const HOUR = 3_600_000;
const DAY = 24 * HOUR;

/**
 * NIFTY50-2612221530-25700-C = NIFTY50, ends 22 Dec 2026 at 15:30 India time, pays above 25,700, a call.
 * null when the name is not an option (a share, say). India has no summer time, so it is always UTC+5:30.
 */
export function parseContract(name: string): Contract | null {
  const m = NAME.exec(name);
  if (!m) return null;
  const [, underlying, yy, mo, dd, hh, mi, strike, kind] = m;
  const expiry = new Date(Date.UTC(2000 + Number(yy), Number(mo) - 1, Number(dd), Number(hh), Number(mi)) - 330 * 60_000);
  return { underlying, expiry, strikePaise: Number(strike) * 100, kind: kind === 'C' ? 'CALL' : 'PUT' };
}

/** The same option of the other kind: same level, same end. */
export const otherKind = (name: string) => name.replace(/-([CP])$/, (_, k) => (k === 'C' ? '-P' : '-C'));

const level = new Intl.NumberFormat('en-IN', { maximumFractionDigits: 0 });
const index = new Intl.NumberFormat('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const clock = new Intl.DateTimeFormat('en-IN', { timeZone: INDIA, hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });
const date = new Intl.DateTimeFormat('en-IN', { timeZone: INDIA, weekday: 'short', day: 'numeric', month: 'short' });
const dayOf = new Intl.DateTimeFormat('en-CA', { timeZone: INDIA, year: 'numeric', month: '2-digit', day: '2-digit' });

/** 25,700: a strike or an index level in whole rupees */
export const levelWords = (paise: number) => level.format(Math.round(paise / 100));
/** 25,721.85: the index itself */
export const indexWords = (paise: number) => index.format(paise / 100);

/** "13:00" today, otherwise "Tue, 22 Dec, 15:30". All in India time, like the names. */
export function whenWords(at: Date, now: Date) {
  const today = dayOf.format(at) === dayOf.format(now);
  return today ? clock.format(at) : `${date.format(at)}, ${clock.format(at)}`;
}

/** Short, for a board label: "13:00" today, otherwise "22 Dec". */
export function whenShort(at: Date, now: Date) {
  return dayOf.format(at) === dayOf.format(now) ? clock.format(at) : date.format(at).replace(/^\w+, /, '');
}

/** "58 min", "3 h 5 min", "2 days 4 h" */
export function timeLeft(at: Date, now: Date) {
  const ms = at.getTime() - now.getTime();
  if (ms <= 0) return 'no time';
  if (ms < HOUR) return `${Math.max(1, Math.floor(ms / 60_000))}\u00a0min`;
  if (ms < DAY) {
    const minutes = Math.floor((ms % HOUR) / 60_000);
    return `${Math.floor(ms / HOUR)}\u00a0h${minutes ? ` ${minutes}\u00a0min` : ''}`; // no break inside "2 h"
  }
  const days = Math.floor(ms / DAY);
  const hours = Math.floor((ms % DAY) / HOUR);
  return `${days} day${days === 1 ? '' : 's'}${hours ? ` ${hours} h` : ''}`;
}

/** "NIFTY50 25,700 call" */
export const optionWords = (c: Contract) => `${c.underlying} ${levelWords(c.strikePaise)} ${c.kind === 'CALL' ? 'call' : 'put'}`;

/** For a list of what you own: "5 NIFTY50 25,800 calls ending 22 Dec 15:30", or "5 TCS" for shares. */
export function holdingWords(asset: string, quantity: number, now: Date) {
  const c = parseContract(asset);
  if (!c) return `${level.format(quantity)} ${asset}`;
  return `${level.format(quantity)} ${optionWords(c)}${quantity === 1 ? '' : 's'} ending ${whenWords(c.expiry, now)}`;
}

/** What one unit pays at the end, with the index at `at`. */
export const payout = (c: Contract, at: number) => Math.max(0, c.kind === 'CALL' ? at - c.strikePaise : c.strikePaise - at);

/** The sentence that says what you would own. */
export function saysWords(c: Contract, spot: number, now: Date) {
  const way = c.kind === 'CALL' ? 'above' : 'below';
  return `${c.underlying} is at ${indexWords(spot)}. This pays ₹1 for every point it ends ${way} ${levelWords(c.strikePaise)}, `
    + `at ${whenWords(c.expiry, now)}. That is in ${timeLeft(c.expiry, now)}.`;
}

/**
 * The Greeks as consequences, for `units` units, in paise. delta is per point of the index, so a ₹100 rise moves the
 * price 100 x delta rupees. With less than a day left the clock is counted in hours: a day would be past the end.
 */
export function sensitivities(g: Greeks, units: number, expiry: Date, now: Date) {
  const hourly = expiry.getTime() - now.getTime() < DAY;
  return [
    { what: 'If NIFTY50 rises ₹100', paise: Math.round(g.delta * 100 * 100 * units) },
    { what: hourly ? 'Each hour that passes' : 'Each day that passes', paise: Math.round((hourly ? g.thetaPerDay / 24 : g.thetaPerDay) * units) },
    { what: 'If volatility rises 1 point', paise: Math.round(g.vegaPerPoint * units) },
  ].map((s) => ({ ...s, words: signed(s.paise) }));
}

/** Where a contract sits on the board: [strike, expiry]. null when it is not on it (any more). */
export function locate(board: OptionBoard, name: string): { x: number; y: number } | null {
  const grid = name.endsWith('-C') ? board.calls : board.puts;
  for (let y = 0; y < grid.length; y++) {
    const x = grid[y].findIndex((q) => q.contract === name);
    if (x >= 0) return { x, y };
  }
  return null;
}

/**
 * The contract to show: the one you chose, or the nearest one when it has left the board (the levels follow the index,
 * and the hourly one rolls over). With nothing chosen: the level nearest the index, ending next Tuesday.
 */
export function settle(board: OptionBoard, kind: OptionKind, chosen: string | null): Quote | null {
  const grid = kind === 'CALL' ? board.calls : board.puts;
  if (!grid.length || !grid[0].length) return null;
  const middle = Math.floor(board.strikes.length / 2);
  const wanted = chosen ? parseContract(chosen) : null;
  if (!wanted) return grid[Math.min(1, grid.length - 1)][middle];
  const here = locate(board, kind === wanted.kind ? chosen! : otherKind(chosen!));
  if (here) return grid[here.y][here.x];
  const y = Math.max(0, board.expiries.findIndex((e) => new Date(e.at).getTime() >= wanted.expiry.getTime()));
  let x = 0;
  board.strikes.forEach((k, i) => { if (Math.abs(k - wanted.strikePaise) < Math.abs(board.strikes[x] - wanted.strikePaise)) x = i; });
  return grid[y][x];
}

/** What your options add to your worth. Paid ones are already cash. Without a price: what they cost. */
export const optionsValue = (mine: MyOptions | null) =>
  mine?.positions.reduce((sum, p) => sum + (p.state === 'PAID' ? 0 : p.valuePaise ?? p.costPaise), 0) ?? 0;

/** The price you would trade at: the dealer sells at ask, buys at bid. */
export const priceFor = (q: Quote, side: 'BUY' | 'SELL') => (side === 'BUY' ? q.ask : q.bid);

export const each = (paise: number) => `${inr(paise)} each`;
