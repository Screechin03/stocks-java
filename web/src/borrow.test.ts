import { describe, expect, it } from 'vitest';
import type { Portfolio, Short } from './api';
import { depositPerShare, limitFor, purposeOf, shortGain, worth } from './borrow';
import { whatIf } from './money';

const short = (quantity: number, price: number, closing = 0): Short => {
  const collateral = quantity * (price + depositPerShare(price));
  return { symbol: 'HDFCBANK', quantity, closing, proceeds: quantity * price, collateral, limitPaise: Math.floor((collateral * 100) / (quantity * 110)) };
};

describe('short selling', () => {
  it('asks the same deposit and buy-back price as the ledger', () => {
    // From a live run: 40 sold at 1,640.10, so 78,724.80 locked and bought back at 1,789.20.
    const s = short(40, 164_010);
    expect(s.collateral - s.proceeds).toBe(1_312_080);
    expect(s.limitPaise).toBe(178_920);
    expect(limitFor(164_010)).toBe(178_920);
    expect(depositPerShare(164_013)).toBe(32_803); // rounded up, never a paisa too little
  });

  it('sells short only what you do not own, and buys back before buying more', () => {
    expect(purposeOf('SELL', 0)).toBe('SHORT');
    expect(purposeOf('SELL', 5)).toBe('NORMAL');
    expect(purposeOf('BUY', 0)).toBe('NORMAL');
    expect(purposeOf('BUY', 0, short(30, 164_010))).toBe('COVER');
    expect(purposeOf('BUY', 0, short(30, 164_010, 30)), 'all of them are being bought back already').toBe('NORMAL');
  });

  it('gains when the price falls', () => {
    expect(shortGain(short(30, 164_010), 160_000)).toBe(30 * 4_010);
    expect(shortGain(short(30, 164_010), 170_000)).toBe(-30 * 5_990);
  });

  it('counts the security as yours and the borrowed shares as owed', () => {
    const s = short(30, 164_010);
    const p: Portfolio = { trader: 't', cashAvailable: 1_000_000, cashHeld: 0, cashMargin: s.collateral, realisedPnl: 0, positions: [], shorts: [s], recentFills: [] };
    // Right after the sale you are worth what you had: the deposit is still yours, the sale pays for the debt.
    expect(worth(p, () => 164_010)).toBe(1_000_000 + s.collateral - s.proceeds);
    expect(worth(p, () => 160_010) - worth(p, () => 164_010)).toBe(30 * 4_000);
  });

  it('stops the loss where the exchange buys back', () => {
    const guard = { id: 7, side: 'BUY' as const, quantity: 30, lower: null, upper: 178_920 };
    const idea = whatIf(164_010, 190_000, -30, [], [guard]);
    expect(idea.change).toBe(-30 * (178_920 - 164_010));
    expect(idea.sharesAfter).toBe(0);
  });

  it('a stop that sells short can sell what you do not have', () => {
    const borrowAndSell = { id: 8, side: 'SELL' as const, quantity: 10, lower: 150_000, upper: null, borrows: true };
    const idea = whatIf(164_010, 140_000, 0, [], [borrowAndSell]);
    expect(idea.change).toBe(10 * (150_000 - 140_000));
    expect(idea.sharesAfter).toBe(-10);
  });
});
