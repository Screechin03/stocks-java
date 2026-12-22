import { useEffect, useRef, useState } from 'react';
import type { Instrument, Listing } from './api';
import { base, type Quote } from './market';
import { inr, percent } from './money';
import { Trail } from './Trail';

const way = (n: number) => (n > 0 ? 'up' : n < 0 ? 'down' : '');

/**
 * One button for the market you look at; the others open in a list when you want them. Real indices and our own
 * shares are listed apart, because they behave differently: only our own can be pushed.
 */
export function MarketPicker({ instruments, quotes, listings, trails, symbol, onPick, onFollow }: {
  instruments: Instrument[]; quotes: Record<string, Quote>; listings: Listing[]; trails: Record<string, number[]>;
  symbol: string; onPick: (symbol: string) => void; onFollow: () => void;
}) {
  const [open, setOpen] = useState(false);
  const root = useRef<HTMLDivElement>(null);
  const button = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    if (!open) return;
    const away = (e: PointerEvent) => { if (!root.current?.contains(e.target as Node)) setOpen(false); };
    const key = (e: KeyboardEvent) => { if (e.key === 'Escape') { setOpen(false); button.current?.focus(); } };
    addEventListener('pointerdown', away);
    addEventListener('keydown', key);
    root.current?.querySelector<HTMLElement>('[aria-current]')?.focus();
    return () => { removeEventListener('pointerdown', away); removeEventListener('keydown', key); };
  }, [open]);

  const change = (s: string) => {
    const q = quotes[s];
    const from = base(q, listings.find((l) => l.symbol === s)?.previousClose);
    return { q, move: q?.last ? q.last - from : 0, text: q?.last ? percent(from, q.last) : 'New' };
  };
  const now = change(symbol);
  const groups = [
    { name: 'Real indices and shares', note: 'Follow the real price. Try a price, but nobody can push them.', list: instruments.filter((i) => i.source) },
    { name: 'Our own shares', note: 'Only traded here. Push them, or change how they behave in the Lab.', list: instruments.filter((i) => !i.source) },
  ].filter((g) => g.list.length);

  return (
    <div className="picker" ref={root}>
      <button ref={button} className="chosen" aria-expanded={open} aria-haspopup="true" onClick={() => setOpen(!open)}>
        <b>{symbol}</b>
        <span className="price">{now.q?.last ? inr(now.q.last) : 'Opening'}</span>
        <span className={`chip ${way(now.move)}`}>{now.text}</span>
        <i aria-hidden="true" />
        <span className="hint">{instruments.length} markets</span>
      </button>
      {open && (
        <div className="list" role="dialog" aria-label="Choose a market">
          {groups.map((g) => (
            <section key={g.name}>
              <h3>{g.name}</h3>
              <p>{g.note}</p>
              <ul>
                {g.list.map((i) => {
                  const c = change(i.symbol);
                  return (
                    <li key={i.symbol}>
                      <button aria-current={i.symbol === symbol || undefined} onClick={() => { onPick(i.symbol); setOpen(false); button.current?.focus(); }}>
                        <span className="name"><b>{i.symbol}</b>{i.name && i.name !== i.symbol && <small>{i.name}</small>}</span>
                        <Trail prices={trails[i.symbol] ?? []} last={c.q?.last ?? 0} />
                        <span className="price">{c.q?.last ? inr(c.q.last) : 'Opening'}</span>
                        <span className={`chip ${way(c.move)}`}>{c.text}</span>
                      </button>
                    </li>
                  );
                })}
              </ul>
            </section>
          ))}
          <button className="quiet add" onClick={() => { setOpen(false); onFollow(); }}>Add a real index or share</button>
        </div>
      )}
    </div>
  );
}
