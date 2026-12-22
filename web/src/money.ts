/** All prices and amounts are whole paise, exactly like in the backend. Rupees exist only on screen. */

const rupees = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' });
const wholeRupees = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', maximumFractionDigits: 0 });

export const inr = (paise: number) => rupees.format(paise / 100);
export const inrShort = (paise: number) => wholeRupees.format(paise / 100);
export const signed = (paise: number, format = inr) => (paise > 0 ? '+' : paise < 0 ? '\u2212' : '') + format(Math.abs(paise));

export const percent = (from: number, to: number) => {
  if (!from) return '0.00%';
  const p = ((to - from) / from) * 100;
  return `${p > 0 ? '+' : p < 0 ? '\u2212' : ''}${Math.abs(p).toFixed(2)}%`;
};

export const roundTo = (price: number, tick: number) => Math.round(price / tick) * tick;

export interface RestingOrder {
  id: number;
  side: 'BUY' | 'SELL';
  price: number;
  remaining: number;
  /** sells borrowed shares */
  borrows?: boolean;
}

/** A stop-loss and/or target: becomes a market order when the price gets there. */
export interface Stop {
  id: number; side: 'BUY' | 'SELL'; quantity: number; lower: number | null; upper: number | null;
  /** sells borrowed shares, so it doesn't need shares of yours */
  borrows?: boolean;
  /** the exchange's buy-back of borrowed shares: it can't be moved */
  forced?: boolean;
  /** how its label starts, "Buy back" for example */
  verb?: string;
}

export interface WhatIf {
  /** profit or loss compared to now */
  change: number;
  /** orders that would trade on the way there, nearest first */
  crossed: RestingOrder[];
  sharesAfter: number;
}

/**
 * What happens to your position if the price travels from `last` to `target`? `held` is negative for borrowed shares.
 * Shares you keep gain or lose the full move. What is sold on the way leaves at the price where it was sold, so it
 * stops gaining (or losing) there. What is bought on the way joins at its price and travels the rest with you.
 */
export function whatIf(last: number, target: number, held: number, orders: RestingOrder[], stops: Stop[] = []): WhatIf {
  const onTheWay = (price: number) => (target > last ? price > last && price <= target : price < last && price >= target);
  const resting = orders.filter((o) => onTheWay(o.price) && (o.side === 'SELL') === (target > last));
  const fired = stops.flatMap((s): RestingOrder[] => {
    const price = target > last ? s.upper : s.lower;
    return price !== null && onTheWay(price) ? [{ id: -s.id, side: s.side, price, remaining: s.quantity, borrows: s.borrows }] : [];
  });
  const crossed: RestingOrder[] = [];
  let keep = held;
  let bought = 0;
  let change = 0;
  for (const o of [...resting, ...fired].sort((a, b) => Math.abs(a.price - last) - Math.abs(b.price - last))) {
    if (o.side === 'BUY') {
      bought += o.remaining;
      change += o.remaining * (target - o.price);
    } else {
      if (o.id < 0 && !o.borrows && o.remaining > keep) continue; // a stop can't sell shares that are gone
      keep -= o.remaining;
      change += o.remaining * (o.price - last);
    }
    crossed.push(o);
  }
  return { change: change + keep * (target - last), crossed, sharesAfter: keep + bought };
}
