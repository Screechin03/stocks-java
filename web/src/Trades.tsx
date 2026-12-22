import { Export } from './charts';
import { rupees } from './csv';
import { useCallback, useEffect, useRef, useState } from 'react';
import { api, type Trade } from './api';
import { inr } from './money';

const FEW = 6;
const keyOf = (t: Trade) => t.tradeId + t.side; // trading with yourself gives two fills with one trade ID
const numberOf = (t: Trade) => Number(t.tradeId.slice(t.tradeId.lastIndexOf('-') + 1));

function when(at: string) {
  const d = new Date(at);
  const time = d.toLocaleTimeString('en-IN', { hour: 'numeric', minute: '2-digit' });
  return d.toDateString() === new Date().toDateString() ? time : `${d.toLocaleDateString('en-IN', { day: 'numeric', month: 'short' })}, ${time}`;
}

/** Newest first, every trade once, whichever source it came from. */
export function merge(...sources: Trade[][]): Trade[] {
  // The first source wins: the ledger's copy knows a little more (whether the shares were borrowed).
  const all = new Map<string, Trade>();
  for (const t of sources.flat()) if (!all.has(keyOf(t))) all.set(keyOf(t), t);
  return [...all.values()].sort((a, b) => Date.parse(b.at) - Date.parse(a.at) || numberOf(b) - numberOf(a));
}

/**
 * Two sources: `recent` comes from the ledger every second and is always right, but short. Older trades come from the
 * history service, page by page. The same trade can be in both, so they are merged.
 */
export function Trades({ recent, symbol }: { recent: Trade[]; symbol: string }) {
  const [open, setOpen] = useState(false);
  const [onlyThis, setOnlyThis] = useState(false);
  const [live, setLive] = useState<Trade[]>([]);
  const [older, setOlder] = useState<Trade[]>([]);
  const [next, setNext] = useState<string | null>(null);
  const [state, setState] = useState<'idle' | 'loading' | 'failed'>('idle');
  const request = useRef(0);
  const scope = onlyThis ? symbol : undefined;

  // `recent` is a sliding window. Keep what slides out, or a busy minute would leave a gap in an open list.
  useEffect(() => setLive((before) => merge(recent, before)), [recent]);

  const load = useCallback(async (before: string | null) => {
    const mine = ++request.current;
    setState('loading');
    try {
      const page = await api.history(scope, before);
      if (mine !== request.current) return; // the filter changed meanwhile
      setOlder((have) => (before ? [...have, ...page.trades] : page.trades));
      setNext(page.next);
      setState('idle');
    } catch {
      if (mine === request.current) setState('failed');
    }
  }, [scope]);

  useEffect(() => {
    if (!open) return;
    setOlder([]);
    setNext(null);
    void load(null);
  }, [open, load]);

  const shown = open ? merge(live, older).filter((t) => !onlyThis || t.symbol === symbol) : live.slice(0, FEW);
  if (!live.length) return null;
  return (
    <section aria-label="Your trades">
      <div className="title">
        <h2>Your trades</h2>
        <button className="link" aria-expanded={open} onClick={() => setOpen(!open)}>{open ? 'Show fewer' : 'Show all'}</button>
      </div>
      {open && (
        <div className="switch" role="group" aria-label="Which trades">
          <button aria-pressed={!onlyThis} onClick={() => setOnlyThis(false)}>All stocks</button>
          <button aria-pressed={onlyThis} onClick={() => setOnlyThis(true)}>Only {symbol}</button>
        </div>
      )}
      <ul>
        {shown.map((t) => (
          <li key={keyOf(t)}>
            <span>{t.purpose === 'SHORT' ? 'Borrowed and sold' : t.purpose === 'COVER' ? 'Bought back' : t.side === 'BUY' ? 'Bought' : 'Sold'} {t.quantity} {t.symbol} at {inr(t.pricePaise)}</span>
            <time dateTime={t.at}>{when(t.at)}</time>
          </li>
        ))}
      </ul>
      {open && (
        <div role="status">
          {state === 'loading' && <p className="empty">Looking further back…</p>}
          {state === 'failed' && <p className="error">Older trades can’t be loaded right now. <button className="link" onClick={() => load(next)}>Try again</button></p>}
          {state === 'idle' && next && <button className="link" onClick={() => load(next)}>Show older trades</button>}
          {state === 'idle' && !next && <p className="empty">{shown.length ? 'That’s all of them.' : `No trades in ${symbol} yet.`}</p>}
          {shown.length > 0 && <Export name="trades" what={`these ${shown.length}`} rows={() => [['time', 'symbol', 'side', 'purpose', 'quantity', 'price_rupees', 'trade_id'],
            ...shown.map((t) => [t.at, t.symbol, t.side, t.purpose ?? '', t.quantity, rupees(t.pricePaise), t.tradeId])]} />}
        </div>
      )}
    </section>
  );
}
