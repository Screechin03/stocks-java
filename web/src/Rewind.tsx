import { Export } from './charts';
import { rupees } from './csv';
import { memo, useCallback, useEffect, useMemo, useRef, useState, type CSSProperties } from 'react';
import { api, type BookFrame, type Film, type Instrument, type PastBalance, type PastStep } from './api';
import { useLatest } from './latest';
import { holdingWords } from './contracts';
import { inr } from './money';
import { FRAMES, ladder, LENGTHS, momentOf, outcome, pictureAt, place, spanAround, wish, type Span } from './past';
import { Past } from './stage/Past';

const PLAY_MS = 14_000; // the whole film, whatever its length
const day = new Intl.DateTimeFormat('en-IN', { weekday: 'long', day: 'numeric', month: 'long' });
const clock = new Intl.DateTimeFormat('en-IN', { hour: 'numeric', minute: '2-digit', second: '2-digit' });
const short = new Intl.DateTimeFormat('en-IN', { hour: 'numeric', minute: '2-digit' });
const dated = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short', hour: 'numeric', minute: '2-digit' });
const exact = new Intl.DateTimeFormat('en-IN', { hour: 'numeric', minute: '2-digit', second: '2-digit', fractionalSecondDigits: 3 });
const number = new Intl.NumberFormat('en-IN');
/** What <input id="jump" type="datetime-local"> speaks: local time without a zone. */
const local = (ms: number) => new Date(ms - new Date(ms).getTimezoneOffset() * 60_000).toISOString().slice(0, 19);

interface Reel { film: Film; mine: number[]; owned: PastBalance[] }

export function Rewind() {
  const [instruments, setInstruments] = useState<Instrument[]>([]);
  const [symbol, setSymbol] = useState('');
  const [length, setLength] = useState(LENGTHS[0].ms);
  const [span, setSpan] = useState<Span>(() => { const now = Date.now(); return { from: now - LENGTHS[0].ms, to: now }; });
  const [at, setAt] = useState(span.to);
  const [step, setStep] = useState<PastStep | null>(null);
  const [playing, setPlaying] = useState(false);
  const [problem, setProblem] = useState('');

  useEffect(() => {
    let again: ReturnType<typeof setTimeout>;
    const load = () => api.instruments().then((list) => {
      setProblem('');
      setInstruments(list);
      setSymbol((s) => s || (list.find((i) => i.source) ?? list[0])?.symbol || '');
    }).catch((e: Error) => { setProblem(e.message); again = setTimeout(load, 3000); });
    void load();
    return () => clearTimeout(again);
  }, []);

  const reel = useLatest<Reel>(symbol ? async () => {
    const [orders, owned] = await Promise.all([api.ordersBetween(symbol, span.from, span.to), api.pastBalances(span.from, span.to, FRAMES)]);
    const mine = orders.map((o) => o.id);
    return { film: await api.film(symbol, span.from, span.to, FRAMES, mine), mine, owned };
  } : null, 60, [symbol, span]);
  const value = reel.value?.film.symbol === symbol ? reel.value : null;
  const film = value?.film ?? null;

  // The orders around this moment. Asked for when you stop moving, not for every moment you pass.
  const near = useLatest<{ steps: PastStep[]; owned: PastBalance; at: number }>(film && !playing ? async () => {
    const [steps, owned] = await Promise.all([api.steps(symbol, at, film.layout, value!.mine), api.pastBalances(at, at, 1)]);
    return { steps, owned: owned[0], at };
  } : null, step ? 700 : 260, [film, at, playing]);
  const steps = near.value?.steps ?? [];

  const move = useCallback((to: number) => { setStep(null); setAt(to); }, []);
  const scrub = useCallback((t: number) => { setPlaying(false); if (film) move(momentOf(film, t)); }, [film, move]);
  const open = (next: Span, moment: number) => { setPlaying(false); setSpan(next); move(Math.min(Math.max(moment, next.from), next.to)); };

  const choose = useCallback((s: PastStep) => { setPlaying(false); setStep(s); setAt(Date.parse(s.at)); }, []);
  /** -1 or the place in the list of the newest order that has happened. */
  const current = step ? steps.findIndex((s) => s.offset === step.offset) : steps.findLastIndex((s) => Date.parse(s.at) <= at);
  const go = (by: 1 | -1) => {
    const to = steps[current + by];
    if (to) choose(to);
  };

  const last = useRef(0);
  useEffect(() => {
    if (!playing) return;
    let frame = 0;
    last.current = performance.now();
    const tick = (now: number) => {
      const passed = now - last.current;
      last.current = now;
      setAt((t) => Math.min(span.to, t + (passed / PLAY_MS) * (span.to - span.from)));
      frame = requestAnimationFrame(tick);
    };
    frame = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(frame);
  }, [playing, span]);
  useEffect(() => { if (at >= span.to) setPlaying(false); }, [at, span]);

  const play = () => {
    setStep(null);
    if (at >= span.to) setAt(span.from);
    setPlaying(!playing);
  };

  const t = film ? place(film, at) : 0;
  const picture = film ? pictureAt(film, at, step) : null;
  const owned = near.value && near.value.at === at ? near.value.owned : value?.owned[Math.floor(t + 1e-6)];
  const label = span.to - span.from > 86_400_000 / 2 ? dated : short;
  const done = `${((at - span.from) / (span.to - span.from)) * 100}%`;
  const empty = film && film.layout.columns === 0;
  const mine = useMemo(() => new Set(value?.mine), [value]);

  return (
    <main className="lab rewind">
      <section className="terrain" aria-label="The order book over time">
        <div className="about">
          <h2>{symbol || 'The market'} on {day.format(at)}, {clock.format(at)}</h2>
          <p>The front row is the order book at that moment. Drag the amber bar to go back in time.</p>
        </div>
        <Past film={film} t={t} now={picture} clock={clock.format(at)} ends={[label.format(span.from), label.format(span.to)]} onMove={scrub} />
        {!film && <p className="waiting" role={reel.error || problem ? 'alert' : undefined}>{reel.error || problem || 'Playing the orders again'}</p>}
        {empty && <p className="waiting">Nobody traded {symbol} in this time. It opened on {dated.format(new Date(film.since))}.</p>}
        <p className="key"><span><i className="up" /> want to buy</span> <span><i className="down" /> want to sell</span> <span><i className="yours" /> your orders</span></p>
      </section>

      <section className="reel" aria-label="Move through time">
        <input type="range" aria-label="Moment" aria-valuetext={`${day.format(at)}, ${clock.format(at)}`} min={span.from} max={span.to}
          step={Math.max(1, Math.round((span.to - span.from) / 720))} value={at} style={{ '--at': done } as CSSProperties}
          onChange={(e) => { setPlaying(false); move(Number(e.target.value)); }} />
        <div className="buttons">
          <div>
            <button className="quiet" disabled={!film || current <= 0} onClick={() => go(-1)}>One order back</button>
            <button className="quiet" disabled={!film} onClick={play}>{playing ? 'Stop' : 'Play'}</button>
            <button className="quiet" disabled={!film || current + 1 >= steps.length} onClick={() => go(1)}>One order on</button>
          </div>
          <div className="switch" role="group" aria-label="How much time the board shows">
            {LENGTHS.map((l) => <button key={l.ms} aria-pressed={l.ms === length} onClick={() => { setLength(l.ms); open(spanAround(at, l.ms, Date.now()), at); }}>{l.name}</button>)}
          </div>
        </div>
      </section>

      <aside>
        <div className="ticket">
          <label><span>Market</span>
            <select value={symbol} onChange={(e) => { setPlaying(false); setStep(null); setSymbol(e.target.value); }}>
              {instruments.map((i) => <option key={i.symbol} value={i.symbol}>{i.name ?? i.symbol}</option>)}
            </select>
          </label>
          <div className="field">
            <label htmlFor="jump">Go to</label>
            <button type="button" className="link" onClick={() => { const now = Date.now(); open({ from: now - length, to: now }, now); }}>Back to now</button>
            <Jump at={at} onJump={(ms) => open(spanAround(ms, length, Date.now()), ms)} />
          </div>
          <Then symbol={symbol} owned={owned} bid={picture?.bid ?? null} ask={picture?.ask ?? null} waiting={picture?.mine ?? []} />
        </div>
        {film && picture && !empty && <Line film={film} picture={picture} />}
      </aside>

      <section className="outcome">
        <h3>Orders around this moment</h3>
        <p className="empty">Everything on this page is worked out from this list. No picture of the past was ever stored.</p>
        {near.error && <p className="error" role="alert">{near.error}</p>}
        {steps.length > 0 && <Export name={`rewind-${symbol}`} what="these orders" rows={() => [['time', 'order', 'side', 'price_rupees', 'quantity', 'result', 'filled_at_rupees', 'best_bid', 'best_ask'],
          ...steps.map((s) => [s.at, s.orderId, s.side ?? 'CANCEL', rupees(s.price), s.quantity, s.result, s.deals.map((d) => `${d.quantity}@${(d.price / 100).toFixed(2)}`).join(' '), rupees(s.after.bid), rupees(s.after.ask)])]} />}
        {steps.length ? <Orders steps={steps} current={current} mine={mine} onChoose={choose} />
          : !near.error && <p className="empty">{playing ? 'Stop the film to see them.' : near.busy ? 'Looking them up' : 'There were none for a while.'}</p>}
      </section>
    </main>
  );
}

/** Applies when you leave the field or press Enter, not for every digit of the year. */
function Jump({ at, onJump }: { at: number; onJump: (ms: number) => void }) {
  const [draft, setDraft] = useState<string | null>(null);
  const jump = () => {
    const ms = draft ? new Date(draft).getTime() : NaN;
    setDraft(null);
    if (!Number.isNaN(ms) && ms < Date.now()) onJump(ms);
  };
  return (
    <input type="datetime-local" step={1} max={local(Date.now())} value={draft ?? local(at)} onChange={(e) => setDraft(e.target.value)}
      onBlur={() => { if (draft !== null) jump(); }} onKeyDown={(e) => { if (e.key === 'Enter') jump(); }} />
  );
}

/** Shares you have, minus shares you owe. Borrowed ones in an open order to sell them cancel out: they are not sold yet. */
const net = (s: PastBalance['shares'][number]) => s.available + s.held - (s.borrowed ?? 0);

function Then({ symbol, owned, bid, ask, waiting }: {
  symbol: string; owned?: PastBalance; bid: number | null; ask: number | null; waiting: { price: number; quantity: number }[];
}) {
  if (!owned) return <p className="empty">Adding up your account</p>;
  const here = owned.shares.find((s) => s.asset === symbol);
  const shares = here ? net(here) : 0;
  const others = owned.shares.filter((s) => s.asset !== symbol && net(s) !== 0);
  const margin = owned.cashMargin ?? 0;
  const cash = owned.cashAvailable + owned.cashHeld + margin;
  return (
    <div className="then">
      <h3>You, at that moment</h3>
      {!cash && !owned.shares.length ? <p>You had no account yet.</p> : (
        <dl>
          <div><dt>Cash</dt><dd>{inr(cash)}</dd></div>
          {owned.cashHeld > 0 && <div><dt>Of that, set aside for orders</dt><dd>{inr(owned.cashHeld)}</dd></div>}
          {margin > 0 && <div><dt>Of that, security for borrowed shares</dt><dd>{inr(margin)}</dd></div>}
          {shares < 0 ? <div><dt>{symbol} borrowed and sold</dt><dd>{number.format(-shares)}</dd></div>
            : <div><dt>{symbol} shares</dt><dd>{number.format(shares)}</dd></div>}
          {shares > 0 && bid !== null && <div><dt>If sold at the best price</dt><dd>{inr(shares * bid)}</dd></div>}
          {shares < 0 && ask !== null && <div><dt>To buy them back at the best price</dt><dd>{inr(-shares * ask)}</dd></div>}
          {others.length > 0 && <div><dt>Also owned</dt><dd>{others.map((s) => net(s) < 0 ? `${number.format(-net(s))} ${s.asset} borrowed` : holdingWords(s.asset, net(s), new Date(owned.at))).join(', ')}</dd></div>}
          {waiting.map((w, i) => <div key={i} className="mine"><dt>Your order in line</dt><dd>{w.quantity > 0 ? 'Buy' : 'Sell'} {number.format(Math.abs(w.quantity))} at {inr(w.price)}</dd></div>)}
        </dl>
      )}
    </div>
  );
}

/** The front row of the board in numbers. */
function Line({ film, picture }: { film: Film; picture: BookFrame }) {
  const { bids, asks } = ladder(film.layout, picture.sizes, 5);
  const grouped = (bids[0] && bids[0].price !== picture.bid) || (asks[0] && asks[0].price !== picture.ask);
  const most = Math.max(1, ...bids.map((l) => l.quantity), ...asks.map((l) => l.quantity));
  const side = (levels: { price: number; quantity: number }[], kind: string) => (
    <ol className={kind}>
      {levels.map((l) => <li key={l.price}><i style={{ transform: `scaleX(${l.quantity / most})` }} /><span>{number.format(l.quantity)}</span><b>{inr(l.price)}</b></li>)}
    </ol>
  );
  return (
    <section className="then-line">
      <h2>Waiting in line</h2>
      {grouped && <p className="empty">Grouped in steps of {inr(film.layout.step)}</p>}
      <div className="depth still"><p>Buyers</p><p>Sellers</p>{side(bids, 'bid')}{side(asks, 'ask')}</div>
    </section>
  );
}

const Orders = memo(function Orders({ steps, current, mine, onChoose }: { steps: PastStep[]; current: number; mine: Set<number>; onChoose: (s: PastStep) => void }) {
  return (
    <ol className="steps">
      {steps.map((s, i) => Math.abs(i - Math.max(current, 0)) <= 7 && (
        <li key={s.offset} data-future={i > current || undefined}>
          <button aria-current={i === current ? 'step' : undefined} onClick={() => onChoose(s)}>
            <span>{exact.format(new Date(s.at))}</span>
            <b>{wish(s)}{mine.has(s.orderId) && <span className="chip yours">yours</span>}</b>
            <span>{outcome(s)}</span>
          </button>
        </li>
      ))}
    </ol>
  );
});
