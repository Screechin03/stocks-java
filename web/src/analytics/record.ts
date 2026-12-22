import { useEffect, useSyncExternalStore } from 'react';
import { market } from '../market';
import { bookShape } from '../quant';

/** What one market looked like at one moment. Prices in paise, sizes in shares. */
export interface Sample {
  at: number; last: number; mid: number; spreadBps: number; microprice: number; imbalance: number;
  /** shares waiting within the 5 best prices on each side */
  wanted: number; offered: number;
  /** shares traded since the previous sample, by who started the trade */
  bought: number; sold: number;
}

const KEEP = 1200; // 20 minutes at one sample a second
const samples: Record<string, Sample[]> = {};
const seen: Record<string, number> = {};
let users = 0;
let timer = 0;
let version = 0;
const listeners = new Set<() => void>();

/**
 * The exchange only sends the latest state of each book. To see how spread, depth and order flow change over time,
 * the page writes down a sample every second while it is open. Nothing is stored on the server.
 */
function sample() {
  const { quotes, tape } = market.get();
  const now = Date.now();
  for (const [symbol, q] of Object.entries(quotes)) {
    const book = bookShape(q.bids, q.asks);
    if (!book) continue;
    const fresh = (tape[symbol] ?? []).filter((t) => t.id > (seen[symbol] ?? 0));
    if (fresh.length) seen[symbol] = Math.max(...fresh.map((t) => t.id));
    // a new array each time: React compares by reference, and a list changed in place looks unchanged
    samples[symbol] = [...(samples[symbol] ?? []).slice(1 - KEEP), {
      at: now, last: q.last, mid: book.mid, spreadBps: book.spreadBps, microprice: book.microprice, imbalance: book.imbalance,
      wanted: book.wanted, offered: book.offered,
      bought: fresh.filter((t) => t.aggressor === 'BUY').reduce((a, t) => a + t.quantity, 0),
      sold: fresh.filter((t) => t.aggressor === 'SELL').reduce((a, t) => a + t.quantity, 0),
    }];
  }
  version++;
  listeners.forEach((l) => l());
}

const subscribe = (l: () => void) => {
  listeners.add(l);
  return () => listeners.delete(l);
};

/** Samples of one market, oldest first. Recording runs while any part of the page uses it. */
export function useSamples(symbol: string) {
  useEffect(() => {
    const stop = market.subscribe(() => {}); // keeps the stream open
    if (users++ === 0) {
      // skip what the tape held before recording started: those trades happened before the first sample
      for (const [s, lines] of Object.entries(market.get().tape)) seen[s] = Math.max(0, ...lines.map((t) => t.id));
      timer = window.setInterval(sample, 1000);
    }
    return () => {
      stop();
      if (--users === 0) clearInterval(timer);
    };
  }, []);
  useSyncExternalStore(subscribe, () => version);
  return samples[symbol] ?? [];
}

/** Samples grouped into buckets of `seconds`: price change and net shares bought, for Kyle's lambda. */
export function buckets(list: Sample[], seconds: number) {
  const out: { at: number; move: number; flow: number; volume: number }[] = [];
  for (let i = 0; i + seconds < list.length; i += seconds) {
    const part = list.slice(i + 1, i + seconds + 1);
    out.push({
      at: list[i + seconds].at,
      move: (list[i + seconds].mid - list[i].mid) / list[i].mid,
      flow: part.reduce((a, s) => a + s.bought - s.sold, 0),
      volume: part.reduce((a, s) => a + s.bought + s.sold, 0),
    });
  }
  return out;
}
