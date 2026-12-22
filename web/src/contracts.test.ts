import { describe, expect, it } from 'vitest';
import type { OptionBoard, Quote } from './api';
import { holdingWords, locate, optionsValue, otherKind, parseContract, payout, sensitivities, settle, timeLeft, whenShort, whenWords } from './contracts';

const NOW = new Date('2026-12-20T06:28:00Z'); // Sunday 11:58 in India

describe('option names', () => {
  it('reads the name the ledger uses, in India time', () => {
    const c = parseContract('NIFTY50-2612221530-25700-C')!;
    expect(c.underlying).toBe('NIFTY50');
    expect(c.expiry.toISOString()).toBe('2026-12-22T10:00:00.000Z');
    expect(c.strikePaise).toBe(2_570_000);
    expect(c.kind).toBe('CALL');
    expect(parseContract('NIFTY50-2701261530-26000-P')!.kind).toBe('PUT');
    expect(parseContract('TCS')).toBeNull();
    expect(parseContract('NIFTY50-2612221530-0-C')).toBeNull();
    expect(otherKind('NIFTY50-2612221530-25700-C')).toBe('NIFTY50-2612221530-25700-P');
  });

  it('says when in words', () => {
    expect(whenWords(new Date('2026-12-20T07:30:00Z'), NOW)).toBe('13:00');
    expect(whenWords(new Date('2026-12-22T10:00:00Z'), NOW)).toBe('Tue, 22 Dec, 15:30');
    expect(whenShort(new Date('2026-12-22T10:00:00Z'), NOW)).toBe('22 Dec');
    expect(timeLeft(new Date('2026-12-20T07:26:00Z'), NOW)).toBe('58\u00a0min'); // a no-break space: "58" never ends a line alone
    expect(timeLeft(new Date('2026-12-20T09:33:00Z'), NOW)).toBe('3\u00a0h 5\u00a0min');
    expect(timeLeft(new Date('2026-12-22T10:00:00Z'), NOW)).toBe('2 days 3 h');
    expect(holdingWords('NIFTY50-2612221530-25800-C', 5, NOW)).toBe('5 NIFTY50 25,800 calls ending Tue, 22 Dec, 15:30');
    expect(holdingWords('TCS', 12, NOW)).toBe('12 TCS');
  });

  it('pays only beyond the level', () => {
    const call = parseContract('NIFTY50-2612201300-25700-C')!;
    const put = parseContract('NIFTY50-2612201300-25700-P')!;
    expect(payout(call, 2_573_500)).toBe(3_500);
    expect(payout(call, 2_560_000)).toBe(0);
    expect(payout(put, 2_560_000)).toBe(10_000);
  });
});

describe('the Greeks in words', () => {
  const g = { delta: 0.54, gamma: 0.0003, thetaPerDay: -3_092, vegaPerPoint: 1_310 };
  it('counts days, or hours on the last day', () => {
    const [rise, time, swings] = sensitivities(g, 50, new Date('2026-12-22T10:00:00Z'), NOW);
    expect(rise.paise).toBe(270_000); // ₹100 x 0.54 x 50 units
    expect(time).toMatchObject({ what: 'Each day that passes', paise: -154_600 });
    expect(swings.paise).toBe(65_500);
    expect(rise.words).toBe('+₹2,700.00');
    expect(sensitivities(g, 1, new Date('2026-12-20T07:30:00Z'), NOW)[1]).toMatchObject({ what: 'Each hour that passes', paise: -129 });
  });
});

const q = (contract: string, ask = 100): Quote => ({ contract, bid: ask - 5, ask, mid: ask - 2, vol: 0.15, greeks: { delta: 0.5, gamma: 0, thetaPerDay: 0, vegaPerPoint: 0 } });
const board = (strikes: number[], ends: string[]): OptionBoard => ({
  underlying: 'NIFTY50', spotPaise: strikes[1], rate: 0.065, closesBeforeSeconds: 60, synthetic: true,
  expiries: ends.map((e) => ({ at: new Date(Date.UTC(2000 + +e.slice(0, 2), +e.slice(2, 4) - 1, +e.slice(4, 6), +e.slice(6, 8), +e.slice(8, 10)) - 330 * 60_000).toISOString(), cycle: 'WEEKLY' })),
  strikes,
  calls: ends.map((e) => strikes.map((k) => q(`NIFTY50-${e}-${k / 100}-C`))),
  puts: ends.map((e) => strikes.map((k) => q(`NIFTY50-${e}-${k / 100}-P`))),
});

describe('the chosen option', () => {
  const b = board([2_560_000, 2_570_000, 2_580_000], ['2612201300', '2612221530']);
  it('starts at the level nearest the index, ending on Tuesday', () => {
    expect(settle(b, 'CALL', null)!.contract).toBe('NIFTY50-2612221530-25700-C');
  });
  it('keeps your choice, and its twin of the other kind', () => {
    expect(settle(b, 'CALL', 'NIFTY50-2612201300-25800-C')!.contract).toBe('NIFTY50-2612201300-25800-C');
    expect(settle(b, 'PUT', 'NIFTY50-2612201300-25800-C')!.contract).toBe('NIFTY50-2612201300-25800-P');
    expect(locate(b, 'NIFTY50-2612221530-25600-P')).toEqual({ x: 0, y: 1 });
  });
  it('moves to the nearest one when yours has left the board', () => {
    expect(settle(b, 'CALL', 'NIFTY50-2612221530-26400-C')!.contract).toBe('NIFTY50-2612221530-25800-C');
    expect(settle(b, 'CALL', 'NIFTY50-2612201200-25700-C')!.contract).toBe('NIFTY50-2612201300-25700-C'); // the hour rolled over
  });
});

describe('worth', () => {
  it('adds what they are worth now, or what they cost, and leaves paid ones to the cash', () => {
    const p = (state: 'OPEN' | 'EXPIRED' | 'PAID', valuePaise: number | null) => ({ contract: 'x', quantity: 1, costPaise: 500, expiry: '', state, valuePaise, settlePaise: null });
    expect(optionsValue({ positions: [p('OPEN', 700), p('EXPIRED', null), p('PAID', 900)], deals: [] })).toBe(1_200);
    expect(optionsValue(null)).toBe(0);
  });
});
