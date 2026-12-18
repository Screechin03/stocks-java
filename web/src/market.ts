import { useSyncExternalStore } from 'react';

export interface Candle { time: number; open: number; high: number; low: number; close: number; volume: number }
export interface Level { price: number; quantity: number }
export interface Quote { symbol: string; open: number; last: number; candle: Candle | null; bids: Level[]; asks: Level[] }
export interface MarketState { online: boolean; quotes: Record<string, Quote>; candles: Record<string, Candle[]> }

const HISTORY = 1000; // 5-second candles, ~80 minutes

/**
 * Live market data, kept outside React: the 3D scene reads it every frame, components subscribe to changes.
 * The stream only sends the latest state, so after a disconnect we simply reconnect and carry on.
 */
class Market {
  state: MarketState = { online: false, quotes: {}, candles: {} };
  private listeners = new Set<() => void>();
  private socket: WebSocket | null = null;
  private retry = 500;
  private timer = 0;

  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    if (this.listeners.size === 1) this.connect();
    return () => {
      this.listeners.delete(listener);
      if (this.listeners.size === 0) this.disconnect();
    };
  };
  get = () => this.state;

  async loadHistory(symbol: string) {
    const response = await fetch(`/api/market/${symbol}/candles?seconds=5&limit=${HISTORY}`).catch(() => null);
    if (!response?.ok) return;
    const candles = (await response.json()) as Candle[];
    this.set({ candles: { ...this.state.candles, [symbol]: candles } });
  }

  private connect() {
    const socket = new WebSocket(`${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/ws/market`);
    this.socket = socket;
    socket.onopen = () => {
      this.retry = 500;
      this.set({ online: true });
      Object.keys(this.state.candles).forEach((s) => void this.loadHistory(s)); // fill the gap we slept through
    };
    socket.onmessage = (e) => this.apply((JSON.parse(e.data) as { quotes: Quote[] }).quotes);
    socket.onclose = () => {
      if (this.socket !== socket) return;
      this.set({ online: false });
      // Random delay: after an outage, thousands of browsers must not all come back in the same millisecond.
      this.timer = window.setTimeout(() => this.connect(), this.retry * (0.5 + Math.random()));
      this.retry = Math.min(this.retry * 2, 8000);
    };
  }

  private disconnect() {
    clearTimeout(this.timer);
    const socket = this.socket;
    this.socket = null;
    socket?.close();
  }

  private apply(changes: Quote[]) {
    const quotes = { ...this.state.quotes };
    const candles = { ...this.state.candles };
    for (const q of changes) {
      quotes[q.symbol] = q;
      const list = candles[q.symbol];
      if (!list || !q.candle) continue;
      const last = list.at(-1);
      if (!last || q.candle.time > last.time) candles[q.symbol] = [...list.slice(-HISTORY), q.candle];
      else if (q.candle.time === last.time) candles[q.symbol] = [...list.slice(0, -1), q.candle];
    }
    this.set({ quotes, candles });
  }

  private set(change: Partial<MarketState>) {
    this.state = { ...this.state, ...change };
    this.listeners.forEach((l) => l());
  }
}

export const market = new Market();
export const useMarket = () => useSyncExternalStore(market.subscribe, market.get);

export function aggregate(candles: Candle[], seconds: number): Candle[] {
  if (seconds === 5) return candles;
  const out: Candle[] = [];
  for (const c of candles) {
    const time = Math.floor(c.time / seconds) * seconds;
    const last = out.at(-1);
    if (last?.time === time) {
      last.high = Math.max(last.high, c.high);
      last.low = Math.min(last.low, c.low);
      last.close = c.close;
      last.volume += c.volume;
    } else out.push({ ...c, time });
  }
  return out;
}
