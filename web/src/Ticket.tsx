import { useEffect, useState, type FormEvent } from 'react';
import { api, type Short } from './api';
import { depositPerShare, limitFor, purposeOf } from './borrow';
import { notify } from './notify';
import { inr, percent, roundTo } from './money';

type Side = 'BUY' | 'SELL';
type Mode = 'now' | 'price' | 'stop';
/** Something elsewhere on the screen that fills in the form. A new object each time, so the same click works twice. */
export interface Draft { side?: Side; mode?: Mode; quantity?: number; price?: number }
interface Props {
  symbol: string; last: number; upper: number; tick: number; cash: number; draft: Draft | null;
  /** shares you can sell now, and all you own, including those in open orders */
  available: number; owned: number;
  /** borrowed shares of this stock that you sold */
  short?: Short;
  onPlaced: () => Promise<void>;
}

const rupees = (paise: number) => (paise / 100).toFixed(2);
const paise = (text: string) => Math.round(Number(text) * 100) || 0;

export function Ticket({ symbol, last, upper, tick, cash, available, owned, short, draft, onPlaced }: Props) {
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

  const purpose = purposeOf(side, owned, short);
  const covering = purpose === 'COVER';
  const when: Mode = covering && mode === 'price' ? 'now' : mode; // borrowed shares are bought back at the best price there is
  const count = Math.max(0, Math.floor(Number(quantity) || 0));
  const limit = paise(price);
  // A market buy reserves the highest price the day allows; what it doesn't need comes straight back. So does the
  // deposit for a short sale, which could also happen at that price.
  const reserved = when === 'price' ? limit : upper;
  const most = covering ? short!.quantity - short!.closing
    : purpose === 'SHORT' ? (upper ? Math.floor(cash / depositPerShare(upper)) : 0)
    : side === 'SELL' ? available : reserved ? Math.floor(cash / reserved) : 0;
  const verb = { NORMAL: side === 'BUY' ? 'Buy' : 'Sell', SHORT: 'Borrow and sell', COVER: 'Buy back' }[purpose];
  const does = { NORMAL: side === 'BUY' ? 'buys' : 'sells', SHORT: 'borrows and sells', COVER: 'buys them back' }[purpose];
  const sale = when === 'price' ? limit : last; // what a short sale would bring in per share, about

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError('');
    try {
      const why = purpose === 'NORMAL' ? {} : { purpose };
      if (when === 'stop') {
        if (!falls && !rises) throw new Error('Fill in at least one of the two prices');
        if (falls && paise(falls) >= last) throw new Error(`The price is already at ${inr(last)}. The first one has to be lower`);
        if (rises && paise(rises) <= last) throw new Error(`The price is already at ${inr(last)}. The second one has to be higher`);
        await api.addTrigger({ symbol, side, ...why, quantity: count, ...(falls ? { lower: falls } : {}), ...(rises ? { upper: rises } : {}) });
      } else {
        await api.place({ symbol, side, ...why, type: when === 'price' ? 'LIMIT' : 'MARKET', quantity: count, ...(when === 'price' ? { price } : {}) });
      }
      const what = purpose === 'SHORT' ? 'Short sale' : purpose === 'COVER' ? 'Buy back' : side === 'BUY' ? 'Buy' : 'Sell';
      notify(when === 'stop' ? `${falls && rises ? 'Stop and target' : falls ? 'Stop' : 'Target'} set for ${count} ${symbol}.`
        : `${what} order for ${count} ${symbol} sent${when === 'price' ? ` at ₹${price}` : ' at the market price'}.`);
      await onPlaced();
    } catch (err) {
      const said = (err as Error).message;
      const message = purpose === 'SHORT' && said === 'insufficient funds' ? 'Not enough free cash for the 20% deposit' : said;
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
      <div className="field">{/* not a button inside the label: a click on the word would press it */}
        <label htmlFor="shares">Shares</label>
        <button type="button" className="link" disabled={most < 1} onClick={() => setQuantity(String(most))}>Up to {most}</button>
        <input id="shares" inputMode="numeric" type="number" min={1} step={1} required value={quantity} onChange={(e) => setQuantity(e.target.value)} />
      </div>
      <div className="switch when" role="group" aria-label="When">
        <button type="button" aria-pressed={when === 'now'} onClick={() => choose('now')}>Now</button>
        {!covering && <button type="button" aria-pressed={when === 'price'} onClick={() => choose('price')}>At a price</button>}
        <button type="button" aria-pressed={when === 'stop'} onClick={() => choose('stop')}>Stop or target</button>
      </div>
      {purpose === 'SHORT' && (
        <p className="empty borrow">
          You own no {symbol}, so this borrows the shares and sells them. You gain when the price falls.
          {when !== 'stop' && sale > 0 && count > 0 && <> {inr(count * depositPerShare(sale))} of your cash becomes a deposit, and at {inr(limitFor(sale))} the exchange buys them back.</>}
        </p>
      )}
      {covering && when === 'now' && (
        <p className="empty borrow">You owe {short!.quantity - short!.closing} borrowed {symbol}. Buying them back returns them and frees their security.</p>
      )}
      {when === 'price' && field(side === 'BUY' ? 'Pay at most' : 'Accept at least', price, setPrice, true)}
      {when === 'stop' && (
        <>
          <div className="pair">
            {field('If it falls to', falls, setFalls, false, away(falls))}
            {field('Or rises to', rises, setRises, false, away(rises))}
          </div>
          <p className="empty">Whichever comes first. Then it {does} at the best price there is, which can be a little {side === 'BUY' ? 'higher' : 'lower'}.</p>
        </>
      )}
      {error && <p className="error" role="alert">{error}</p>}
      <button className="primary" disabled={busy || count < 1 || !last}>
        {when === 'stop' ? `Wait, then ${verb.toLowerCase()} ${count || ''}` : `${verb} ${count || ''} for ${when === 'price' ? '' : 'about '}${inr(count * (when === 'price' ? limit : last))}`}
      </button>
    </form>
  );
}
