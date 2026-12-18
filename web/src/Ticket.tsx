import { useEffect, useState, type FormEvent } from 'react';
import { api } from './api';
import { inr, percent, roundTo } from './money';

type Side = 'BUY' | 'SELL';
type Mode = 'now' | 'price' | 'stop';
/** Something elsewhere on the screen that fills in the form. A new object each time, so the same click works twice. */
export interface Draft { side?: Side; mode?: Mode; quantity?: number; price?: number }
interface Props {
  symbol: string; last: number; upper: number; tick: number; cash: number; available: number; draft: Draft | null;
  onPlaced: () => Promise<void>;
}

const rupees = (paise: number) => (paise / 100).toFixed(2);
const paise = (text: string) => Math.round(Number(text) * 100) || 0;

export function Ticket({ symbol, last, upper, tick, cash, available, draft, onPlaced }: Props) {
  const [side, setSide] = useState<Side>('BUY');
  const [mode, setMode] = useState<Mode>('now');
  const [quantity, setQuantity] = useState('10');
  const [price, setPrice] = useState('');
  const [falls, setFalls] = useState('');
  const [rises, setRises] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  const choose = (next: Mode) => {
    setMode(next);
    setError('');
    if (next === 'price' && !price) setPrice(rupees(last));
    if (next === 'stop' && !falls && !rises) {
      setFalls(rupees(roundTo(last * 0.98, tick)));
      setRises(rupees(roundTo(last * 1.03, tick)));
    }
  };

  useEffect(() => {
    if (!draft) return;
    if (draft.side) setSide(draft.side);
    if (draft.quantity) setQuantity(String(draft.quantity));
    if (draft.price) setPrice(rupees(draft.price));
    if (draft.mode) choose(draft.mode);
    // eslint-disable-next-line -- only a new draft fills in the form
  }, [draft]);

  const count = Math.max(0, Math.floor(Number(quantity) || 0));
  const limit = paise(price);
  // A market buy reserves the highest price the day allows; what it doesn't need comes straight back.
  const reserved = mode === 'price' ? limit : upper;
  const most = side === 'SELL' ? available : reserved ? Math.floor(cash / reserved) : 0;
  const verb = side === 'BUY' ? 'Buy' : 'Sell';

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError('');
    try {
      if (mode === 'stop') {
        if (!falls && !rises) throw new Error('Fill in at least one of the two prices');
        if (falls && paise(falls) >= last) throw new Error(`The price is already at ${inr(last)}. The first one has to be lower`);
        if (rises && paise(rises) <= last) throw new Error(`The price is already at ${inr(last)}. The second one has to be higher`);
        await api.addTrigger({ symbol, side, quantity: count, ...(falls ? { lower: falls } : {}), ...(rises ? { upper: rises } : {}) });
      } else {
        await api.place({ symbol, side, type: mode === 'price' ? 'LIMIT' : 'MARKET', quantity: count, ...(mode === 'price' ? { price } : {}) });
      }
      await onPlaced();
    } catch (err) {
      const message = (err as Error).message;
      setError(message.charAt(0).toUpperCase() + message.slice(1) + (/[.?!]$/.test(message) ? '' : '.'));
    } finally {
      setBusy(false);
    }
  }

  const field = (label: string, value: string, set: (v: string) => void, required: boolean, hint?: string) => (
    <label>
      <span>{label} {hint && <small>{hint}</small>}</span>
      <input inputMode="decimal" type="number" step="0.05" min="0.05" required={required} value={value} onChange={(e) => set(e.target.value)} />
    </label>
  );
  const away = (text: string) => (text && last ? percent(last, paise(text)) : 'not used');

  return (
    <form className="ticket" data-side={side} onSubmit={submit} aria-label={`Trade ${symbol}`}>
      <div className="switch" role="group" aria-label="Buy or sell">
        <button type="button" aria-pressed={side === 'BUY'} aria-keyshortcuts="b" onClick={() => setSide('BUY')}>Buy</button>
        <button type="button" aria-pressed={side === 'SELL'} aria-keyshortcuts="s" onClick={() => setSide('SELL')}>Sell</button>
      </div>
      <label>
        <span>Shares <button type="button" className="link" disabled={most < 1} onClick={() => setQuantity(String(most))}>Up to {most}</button></span>
        <input inputMode="numeric" type="number" min={1} step={1} required value={quantity} onChange={(e) => setQuantity(e.target.value)} />
      </label>
      <div className="switch when" role="group" aria-label="When">
        <button type="button" aria-pressed={mode === 'now'} onClick={() => choose('now')}>Now</button>
        <button type="button" aria-pressed={mode === 'price'} onClick={() => choose('price')}>At a price</button>
        <button type="button" aria-pressed={mode === 'stop'} onClick={() => choose('stop')}>Stop or target</button>
      </div>
      {mode === 'price' && field(side === 'BUY' ? 'Pay at most' : 'Accept at least', price, setPrice, true)}
      {mode === 'stop' && (
        <>
          <div className="pair">
            {field('If it falls to', falls, setFalls, false, away(falls))}
            {field('Or rises to', rises, setRises, false, away(rises))}
          </div>
          <p className="empty">Whichever comes first. Then it {side === 'BUY' ? 'buys' : 'sells'} at the best price there is, which can be a little {side === 'BUY' ? 'higher' : 'lower'}.</p>
        </>
      )}
      {error && <p className="error" role="alert">{error}</p>}
      <button className="primary" disabled={busy || count < 1 || !last}>
        {mode === 'stop' ? `Wait, then ${verb.toLowerCase()} ${count || ''}` : `${verb} ${count || ''} for ${mode === 'price' ? '' : 'about '}${inr(count * (mode === 'price' ? limit : last))}`}
      </button>
    </form>
  );
}
