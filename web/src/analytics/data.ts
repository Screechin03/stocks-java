import type { Candle } from '../market';
import { returns } from '../quant';

export async function candles(symbol: string, seconds: number, limit: number) {
  const r = await fetch(`/api/market/${symbol}/candles?seconds=${seconds}&limit=${limit}`).catch(() => null);
  return r?.ok ? ((await r.json()) as Candle[]) : [];
}

/** Returns of every market at the same moments, for correlations: only times all of them traded. */
export function aligned(all: Record<string, Candle[]>) {
  const names = Object.keys(all).filter((s) => all[s].length > 10);
  const maps = names.map((s) => new Map(all[s].map((c) => [c.time, c.close])));
  const times = [...(maps[0]?.keys() ?? [])].filter((t) => maps.every((m) => m.has(t))).sort((a, b) => a - b);
  return { names, returns: maps.map((m) => returns(times.map((t) => m.get(t)!))) };
}
