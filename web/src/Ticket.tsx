import { useState, type FormEvent } from 'react';
import { api } from './api';
import { inr } from './money';

interface Props {
  symbol: string; last: number; upper: number; cash: number; available: number; onPlaced: () => Promise<void>;
}

export function Ticket({ symbol, last, upper, cash, available, onPlaced }: Props) {
  const [side, setSide] = useState<'BUY' | 'SELL'>('BUY');
  const [atPrice, setAtPrice] = useState(false);
  const [quantity, setQuantity] = useState('10');
  const [price, setPrice] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  const count = Math.max(0, Math.floor(Number(quantity) || 0));
  const limit = Math.round(Number(price) * 100) || 0;
  // A market buy reserves the highest price the day allows; what it doesn't need comes straight back.
  const reserved = atPrice ? limit : upper;
  const most = side === 'SELL' ? available : reserved ? Math.floor(cash / reserved) : 0;

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError('');
    try {
      await api.place({ symbol, side, type: atPrice ? 'LIMIT' : 'MARKET', quantity: count, ...(atPrice ? { price } : {}) });
      await onPlaced();
    } catch (err) {
      const message = (err as Error).message;
      setError(message.charAt(0).toUpperCase() + message.slice(1) + (/[.?!]$/.test(message) ? '' : '.'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="ticket" data-side={side} onSubmit={submit}>
      <div className="switch" role="group" aria-label="Buy or sell">
        <button type="button" aria-pressed={side === 'BUY'} onClick={() => setSide('BUY')}>Buy</button>
        <button type="button" aria-pressed={side === 'SELL'} onClick={() => setSide('SELL')}>Sell</button>
      </div>
      <label>
        <span>Shares <button type="button" className="link" disabled={most < 1} onClick={() => setQuantity(String(most))}>Max {most}</button></span>
        <input inputMode="numeric" type="number" min={1} step={1} required value={quantity} onChange={(e) => setQuantity(e.target.value)} />
      </label>
      <div className="switch small" role="group" aria-label="Price">
        <button type="button" aria-pressed={!atPrice} onClick={() => setAtPrice(false)}>Right now</button>
        <button type="button" aria-pressed={atPrice} onClick={() => { setAtPrice(true); if (!price) setPrice((last / 100).toFixed(2)); }}>At a price</button>
      </div>
      {atPrice && (
        <label>
          <span>{side === 'BUY' ? 'Pay at most' : 'Accept at least'}</span>
          <input inputMode="decimal" type="number" step="0.05" min="0.05" required value={price} onChange={(e) => setPrice(e.target.value)} />
        </label>
      )}
      {error && <p className="error" role="alert">{error}</p>}
      <button className="primary" disabled={busy || count < 1 || !last}>
        {side === 'BUY' ? 'Buy' : 'Sell'} {count || ''} for {atPrice ? '' : 'about '}{inr(count * (atPrice ? limit : last))}
      </button>
    </form>
  );
}
