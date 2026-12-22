import { useEffect, useState, type FormEvent } from 'react';
import { api, ApiError, type Instrument, type Session } from './api';
import { market, useMarket } from './market';
import { inrShort, signed } from './money';
import { Stage } from './stage/Stage';

const SYMBOL = 'RELIANCE';
const SHARES = 10;

export function Login({ notice, onDone }: { notice: string; onDone: (s: Session) => void }) {
  const [isNew, setIsNew] = useState(!notice);
  const [name, setName] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError('');
    try {
      onDone(await (isNew ? api.register : api.login)(name, password));
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Something went wrong. Try again.');
      setBusy(false);
    }
  }

  return (
    <main className="login">
      <section>
        <h1>Tilt</h1>
        <p className="lead">A practice stock market you can move by hand. Real order matching, pretend money.</p>
        {notice && <p className="notice">{notice}</p>}
        <form onSubmit={submit}>
          <label>
            Name
            <input value={name} onChange={(e) => setName(e.target.value.toLowerCase())} required minLength={3} maxLength={20}
              pattern="[a-z0-9_\-]+" title="Letters, numbers, - and _" autoComplete="username" autoCapitalize="none" spellCheck={false} />
          </label>
          <label>
            <span>Password {isNew && <small>at least 8 characters</small>}</span>
            <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} required minLength={8} maxLength={72}
              autoComplete={isNew ? 'new-password' : 'current-password'} />
          </label>
          {error && <p className="error" role="alert">{error}</p>}
          <button className="primary" disabled={busy}>{isNew ? 'Start with ₹10,00,000' : 'Log in'}</button>
        </form>
        <button className="link" onClick={() => { setIsNew(!isNew); setError(''); }}>
          {isNew ? 'I already have an account' : 'Create a new account'}
        </button>
      </section>
      <Demo />
    </main>
  );
}

/** The real market, live, before you sign up. Dragging only shows what would happen: nothing is sent. */
function Demo() {
  const { quotes, candles } = useMarket();
  const [instrument, setInstrument] = useState<Instrument | null>(null);
  const [paid, setPaid] = useState<number | null>(null);
  const [preview, setPreview] = useState<number | null>(null);
  const [tried, setTried] = useState(false);
  const quote = quotes[SYMBOL];
  const last = quote?.last ?? 0;

  useEffect(() => {
    let timer = 0;
    const load = () => api.instruments().then(
      (all) => { setInstrument(all.find((i) => i.symbol === SYMBOL) ?? null); void market.loadHistory(SYMBOL); },
      () => { timer = window.setTimeout(load, 3000); }, // the exchange may still be starting
    );
    void load();
    return () => clearTimeout(timer);
  }, []);
  useEffect(() => {
    if (last && paid === null) setPaid(last);
  }, [last, paid]);

  const bars = candles[SYMBOL] ?? [];
  if (!instrument || !bars.length || paid === null) {
    return <div className="demo"><p className="waiting">Waiting for the exchange to open…</p></div>;
  }
  const gain = SHARES * ((preview ?? last) - paid);
  return (
    <div className="demo">
      <Stage inset={470} bars={bars} quote={quote} frame={5} average={paid} averageLabel="You paid" lean={gain / (SHARES * paid)} gainText={`${signed(gain, inrShort)} if you held ${SHARES}`}
        orders={[]} stops={[]} fills={[]} wire={false} onMoveStop={() => {}} preview={preview} target={null} flat={false} follows={false} onTilt={() => {}}
        status={preview !== null ? `${inrShort(Math.abs(gain))} ${gain >= 0 ? 'better' : 'worse'} off` : tried ? 'Now with your own shares' : 'Drag me'}
        limits={{ min: Math.ceil(instrument.lower * 1.01), max: Math.floor(instrument.upper * 0.99), tick: instrument.tickSize }}
        onPreview={setPreview} onRelease={() => { setPreview(null); setTried(true); }} />
    </div>
  );
}
