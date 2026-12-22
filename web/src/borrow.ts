import type { Portfolio, Purpose, Short } from './api';

/**
 * The rules of short selling, the same as in the ledger (ShortPosition.java). All amounts in paise.
 *
 * Selling borrowed shares brings in money, but you owe the shares. So the exchange keeps the money from the sale plus a
 * deposit of 20%, and buys the shares back for you before that security runs out: when the price has risen so far that
 * the security is only 10% more than buying back would cost.
 */
export const DEPOSIT_PERCENT = 20;
export const SAFETY_PERCENT = 10;

export const depositPerShare = (price: number) => Math.ceil((price * DEPOSIT_PERCENT) / 100);

/** The price at which the exchange buys back shares that were sold at `price`. About 9% higher. */
export const limitFor = (price: number) => Math.floor(((price + depositPerShare(price)) * 100) / (100 + SAFETY_PERCENT));

/** What a sell or a buy means here: you can only sell short what you don't own, and a buy pays back borrowed shares first. */
export function purposeOf(side: 'BUY' | 'SELL', owned: number, short?: Short): Purpose {
  if (side === 'SELL') return owned > 0 ? 'NORMAL' : 'SHORT';
  return short && short.quantity - short.closing > 0 ? 'COVER' : 'NORMAL';
}

/** Gain on borrowed shares: what the sale brought in, minus what buying them back would cost now. */
export const shortGain = (s: Short, last: number) => s.proceeds - s.quantity * last;

/**
 * Everything you have minus everything you owe. The security for borrowed shares is still your money, and the shares
 * you owe are worth what it would cost to buy them back now.
 */
export function worth(p: Portfolio, priceOf: (symbol: string) => number | undefined) {
  const shares = p.positions.reduce((sum, s) => {
    const n = s.available + s.held;
    return sum + n * (priceOf(s.symbol) || s.cost / n);
  }, 0);
  const owed = p.shorts.reduce((sum, s) => sum + s.quantity * (priceOf(s.symbol) || s.proceeds / s.quantity), 0);
  return p.cashAvailable + p.cashHeld + p.cashMargin + shares - owed;
}
