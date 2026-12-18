import { useEffect, useRef, useState, type FormEvent } from 'react';
import { api, type Instrument, type Listing } from './api';

const EASY = [
  { label: 'NIFTY 50', source: '^NSEI' }, { label: 'SENSEX', source: '^BSESN' }, { label: 'NIFTY Bank', source: '^NSEBANK' },
  { label: 'NIFTY IT', source: '^CNXIT' }, { label: 'S&P 500', source: '^GSPC' }, { label: 'NASDAQ', source: '^IXIC' },
  { label: 'State Bank of India', source: 'SBIN.NS' }, { label: 'Tata Motors cars', source: 'TMPV.NS' },
];

/** Paste a link to a real index or share, and it becomes a market here. */
export function Follow({ instruments, onClose, onDone }: { instruments: Instrument[]; onClose: () => void; onDone: (l: Listing) => void }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const [link, setLink] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  useEffect(() => { dialog.current?.showModal(); }, []);

  async function follow(what: string) {
    setBusy(true);
    setError('');
    try {
      onDone(await api.follow(what));
    } catch (e) {
      setError((e as Error).message);
      setBusy(false);
    }
  }
  const submit = (e: FormEvent) => { e.preventDefault(); void follow(link); };
  const easy = EASY.filter((s) => !instruments.some((i) => i.source === s.source));

  return (
    <dialog ref={dialog} className="follow" aria-labelledby="follow-title" onClose={onClose}
      onClick={(e) => { if (e.target === dialog.current) dialog.current?.close(); }}>
      <form onSubmit={submit}>
        <div className="title">
          <h2 id="follow-title">Follow a real market</h2>
          <button type="button" className="link" onClick={() => dialog.current?.close()}>Close</button>
        </div>
        <p>Its real price comes in, and you trade it here with pretend money. One index point costs one rupee.</p>
        <label>
          Link or name
          <input value={link} onChange={(e) => setLink(e.target.value)} required maxLength={500} autoFocus spellCheck={false}
            aria-describedby="follow-help" aria-invalid={!!error} />
        </label>
        {error ? <p className="error" role="alert" id="follow-help">{error}</p>
          : <p className="empty" id="follow-help">From Yahoo Finance, TradingView, Google Finance, NSE, Kite or Groww. A name like NIFTY 50 works too.</p>}
        <button className="primary" disabled={busy}>{busy ? 'Looking it up…' : 'Follow this market'}</button>
        {easy.length > 0 && (
          <div className="easy" role="group" aria-label="Or pick one">
            {easy.map((s) => <button key={s.source} type="button" className="quiet" disabled={busy} onClick={() => follow(s.source)}>{s.label}</button>)}
          </div>
        )}
        <p className="empty">Prices come from Yahoo Finance’s free feed. They can arrive late, so use this to practise and not to decide.</p>
      </form>
    </dialog>
  );
}
