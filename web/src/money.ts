/** All prices and amounts are whole paise, exactly like in the backend. Rupees exist only on screen. */

const rupees = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' });
const wholeRupees = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', maximumFractionDigits: 0 });

export const inr = (paise: number) => rupees.format(paise / 100);
export const inrShort = (paise: number) => wholeRupees.format(paise / 100);
export const signed = (paise: number, format = inr) => (paise > 0 ? '+' : paise < 0 ? '\u2212' : '') + format(Math.abs(paise));
export const shares = (n: number) => `${n.toLocaleString('en-IN')} share${n === 1 ? '' : 's'}`;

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
}

export interface WhatIf {
  /** profit or loss compared to now */
  change: number;
  /** orders that would trade on the way there */
  crossed: RestingOrder[];
  sharesAfter: number;
}

/**
 * What happens to your position if the price travels from `last` to `target`?
 * Shares you keep gain or lose the full move. A sell order on the way leaves at ITS price, so it stops gaining there;
 * a buy order on the way joins at its price and takes the rest of the fall with you.
 */
export function whatIf(last: number, target: number, held: number, orders: RestingOrder[]): WhatIf {
  const crossed = orders.filter((o) =>
    o.side === 'SELL' ? o.price > last && o.price <= target : o.price < last && o.price >= target,
  );
  let keep = held;
  let change = 0;
  for (const o of crossed) {
    if (o.side === 'SELL') {
      keep -= o.remaining;
      change += o.remaining * (o.price - last);
    } else {
      change += o.remaining * (target - o.price);
    }
  }
  change += keep * (target - last);
  const bought = crossed.filter((o) => o.side === 'BUY').reduce((sum, o) => sum + o.remaining, 0);
  return { change, crossed, sharesAfter: keep + bought };
}
