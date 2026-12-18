import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { api, isActive, type Instrument, type Listing, type Order, type Portfolio, type Trade, type Trigger } from './api';
import { Depth } from './Depth';
import { Follow } from './Follow';
import { aggregate, base, market, useMarket } from './market';
import { inr, inrShort, percent, roundTo, signed, whatIf, type RestingOrder, type Stop } from './money';
import { Stage } from './stage/Stage';
import { Ticket, type Draft } from './Ticket';
import { Today } from './Today';
import { Trades } from './Trades';
import { Trail } from './Trail';

const START_CASH = 100_000_000;
const FRAMES = [{ s: 5, label: '5 s' }, { s: 30, label: '30 s' }, { s: 120, label: '2 min' }];
/** White = up, graphite = down: the same code as the blocks on the board. */
const way = (n: number) => (n > 0 ? 'up' : n < 0 ? 'down' : '');
const toPaise = (rupees: number | null) => (rupees === null ? null : Math.round(rupees * 100));
const FRESH = 60 * 60 * 1000; // how long a stop that couldn't sell stays on the list

function describe(t: Trigger) {
  const what = `${t.side === 'BUY' ? 'uy' : 'ell'} ${t.quantity} ${t.symbol}`;
  const first = t.side === 'BUY' ? 'B' : 'S';
  if (t.status === 'FAILED') return `Could not ${first.toLowerCase()}${what}: ${t.reason}`;
  if (t.status === 'FIRED') return `${first}${what}, on its way`;
  const when = [t.lower !== null && `falls to ${inr(t.lower * 100)}`, t.upper !== null && `rises to ${inr(t.upper * 100)}`].filter(Boolean).join(' or ');
  return `${first}${what} if it ${when}`;
}

export function Desk({ user, onLeave }: { user: string; onLeave: () => void }) {
  const { online, quotes, candles, tape, trails } = useMarket();
  const [instruments, setInstruments] = useState<Instrument[]>([]);
  const [symbol, setSymbol] = useState('RELIANCE');
  const [frame, setFrame] = useState(5);
  const [portfolio, setPortfolio] = useState<Portfolio | null>(null);
  const [orders, setOrders] = useState<Order[]>([]);
  const [triggers, setTriggers] = useState<Trigger[]>([]);
  const [listings, setListings] = useState<Listing[]>([]);
  const [draft, setDraft] = useState<Draft | null>(null);
  const [tab, setTab] = useState<'yours' | 'market'>('yours');
  const [wire, setWire] = useState(false);
  const [following, setFollowing] = useState(false);
  const [preview, setPreview] = useState<number | null>(null); // where the player is dragging the price
  const [target, setTarget] = useState<number | null>(null);   // where the market is being pushed
  const [flat, setFlat] = useState(false);
  const [touched, setTouched] = useState(false);
  const [problem, setProblem] = useState('');
  const [toast, setToast] = useState('');
  const seenFills = useRef<Set<string> | null>(null);

  const refresh = useCallback(async () => {
    const [p, o, t] = await Promise.all([api.portfolio(), api.orders(), api.triggers()]);
    setPortfolio(p);
    setOrders(o);
    setTriggers(t);
    const fresh: Trade[] = seenFills.current ? p.recentFills.filter((f) => !seenFills.current!.has(f.tradeId + f.side)) : [];
    seenFills.current = new Set(p.recentFills.map((f) => f.tradeId + f.side));
    if (fresh.length) {
      const f = fresh[0];
      const count = fresh.filter((x) => x.orderId === f.orderId).reduce((n, x) => n + x.quantity, 0);
      const fired = t.find((x) => x.orderId === f.orderId);
      const why = !fired ? '' : fired.lower !== null && fired.firedPrice! <= fired.lower ? 'Stop reached. ' : 'Target reached. ';
      setToast(`${why}${f.side === 'BUY' ? 'Bought' : 'Sold'} ${count} ${f.symbol} at ${inr(f.pricePaise)}`);
    }
  }, []);

  useEffect(() => {
    let live = true;
    const start = async () => {
      try {
        const list = await api.instruments();
        await api.welcome();
        if (!live) return;
        setInstruments(list);
        await refresh();
        setProblem('');
      } catch (e) {
        if (live) {
          setProblem((e as Error).message);
          setTimeout(start, 2000);
        }
      }
    };
    void start();
    const poll = setInterval(() => {
      if (!document.hidden && seenFills.current) refresh().catch(() => {}); // the next poll tries again
    }, 1000);
    return () => { live = false; clearInterval(poll); };
  }, [refresh]);

  const look = useCallback(async () => { // what can be traded, and what the real markets are doing
    const [i, l] = await Promise.all([api.instruments(), api.listings()]);
    setInstruments(i);
    setListings(l);
  }, []);
  useEffect(() => {
    look().catch(() => {});
    const again = setInterval(() => { if (!document.hidden) look().catch(() => {}); }, 5000);
    return () => clearInterval(again);
  }, [look]);

  const symbols = instruments.map((i) => i.symbol).join(' ');
  useEffect(() => {
    if (!symbols) return;
    const load = () => symbols.split(' ').forEach((s) => void market.loadTrail(s));
    load();
    const again = setInterval(load, 60_000);
    return () => clearInterval(again);
  }, [symbols]);

  const list = useRef<HTMLElement>(null);
  useEffect(() => { // keep the chosen market in view, without moving the page itself
    const nav = list.current;
    const chosen = nav?.querySelector<HTMLElement>('[aria-pressed=true]');
    if (!nav || !chosen) return;
    const left = chosen.offsetLeft - nav.offsetLeft;
    if (left < nav.scrollLeft) nav.scrollLeft = left;
    else if (left + chosen.offsetWidth + 32 > nav.scrollLeft + nav.clientWidth) nav.scrollLeft = left + chosen.offsetWidth + 32 - nav.clientWidth;
  }, [symbol, symbols]);

  useEffect(() => { // B and S, as in other trading apps
    const onKey = (e: KeyboardEvent) => {
      const side = { b: 'BUY', s: 'SELL' }[e.key] as Draft['side'];
      const typing = e.target instanceof HTMLElement && e.target.closest('input, dialog');
      if (side && !typing && !e.metaKey && !e.ctrlKey && !e.altKey) setDraft({ side });
    };
    addEventListener('keydown', onKey);
    return () => removeEventListener('keydown', onKey);
  }, []);

  useEffect(() => {
    void market.loadHistory(symbol);
    const again = setInterval(() => market.loadHistory(symbol), 30_000); // heals anything the stream skipped
    setPreview(null);
    setTarget(null);
    setDraft(null);
    return () => clearInterval(again);
  }, [symbol]);

  useEffect(() => {
    if (!toast) return;
    const t = setTimeout(() => setToast(''), 4500);
    return () => clearTimeout(t);
  }, [toast]);

  const instrument = instruments.find((i) => i.symbol === symbol);
  const listing = listings.find((l) => l.symbol === symbol);
  const follows = !!instrument?.source; // a real market: you can try a price, but nobody can push it
  const quote = quotes[symbol];
  const last = quote?.last ?? 0;
  const position = portfolio?.positions.find((p) => p.symbol === symbol);
  const held = position ? position.available + position.held : 0;
  const average = held ? position!.cost / held : null;

  const resting: RestingOrder[] = useMemo(
    () => orders.filter((o) => o.symbol === symbol && isActive(o) && o.price !== null)
      .map((o) => ({ id: o.id, side: o.side, price: Math.round(o.price! * 100), remaining: o.quantity - o.filledQuantity })),
    [orders, symbol],
  );
  const stops: Stop[] = useMemo(
    () => triggers.filter((t) => t.symbol === symbol && t.status === 'WAITING')
      .map((t) => ({ id: t.id, side: t.side, quantity: t.quantity, lower: toPaise(t.lower), upper: toPaise(t.upper) })),
    [triggers, symbol],
  );
  const bars = useMemo(() => aggregate(candles[symbol] ?? [], frame), [candles, symbol, frame]);
  const fills = useMemo(() => portfolio?.recentFills.filter((f) => f.symbol === symbol) ?? [], [portfolio, symbol]);

  useEffect(() => { // arrived
    if (target !== null && last && Math.abs(last - target) / target < 0.003) setTarget(null);
  }, [last, target]);

  const limits = instrument && { min: Math.ceil(instrument.lower * 1.01), max: Math.floor(instrument.upper * 0.99), tick: instrument.tickSize };
  const push = useCallback(async (price: number) => {
    setPreview(null);
    setTouched(true);
    if (follows) return;
    setTarget(price);
    try {
      await api.push(symbol, price);
      setProblem('');
    } catch (e) {
      setTarget(null);
      setProblem((e as Error).message);
    }
  }, [symbol, follows]);

  const cancel = async (id: number) => {
    try {
      await api.cancel(id);
      await refresh();
    } catch (e) {
      setToast((e as Error).message);
    }
  };

  const moveStop = useCallback(async (id: number, side: 'lower' | 'upper', price: number) => {
    const t = triggers.find((x) => x.id === id);
    if (!t) return;
    try {
      await api.changeTrigger(id, { quantity: t.quantity, lower: t.lower, upper: t.upper, [side]: price / 100 });
    } catch (e) {
      setToast((e as Error).message);
    }
    await refresh().catch(() => {});
  }, [triggers, refresh]);

  const cancelTrigger = async (id: number) => {
    try {
      await api.cancelTrigger(id);
      await refresh();
    } catch (e) {
      setToast((e as Error).message);
    }
  };

  const worth = portfolio
    ? portfolio.cashAvailable + portfolio.cashHeld
      + portfolio.positions.reduce((sum, p) => sum + (p.available + p.held) * (quotes[p.symbol]?.last || p.cost / (p.available + p.held)), 0)
    : START_CASH;
  const sinceStart = Math.round(worth - START_CASH);
  const idea = preview !== null && last ? whatIf(last, preview, held, resting, stops) : null;
  const cost = position?.cost ?? 0;
  const gain = held && last ? Math.round(held * last - cost + (idea?.change ?? 0)) : 0;
  const open = orders.filter(isActive);
  const waiting = triggers.filter((t) => t.status === 'WAITING' || t.status === 'FIRED'
    || (t.status === 'FAILED' && Date.now() - Date.parse(t.updatedAt) < FRESH));
  const gainAll = portfolio?.positions.reduce((sum, p) => sum + (p.available + p.held) * (quotes[p.symbol]?.last ?? 0) - p.cost, 0) ?? 0;

  let status = touched ? '' : follows ? 'Try a price' : 'Drag me';
  if (idea) {
    const crossed = idea.crossed.map((o) => `${o.side === 'SELL' ? 'sells' : 'buys'} ${o.remaining} on the way`).join(', ');
    const change = Math.round(idea.change);
    status = held || crossed
      ? [`${inrShort(Math.abs(change))} ${change >= 0 ? 'better' : 'worse'} off`, crossed].filter(Boolean).join(', ')
      : `You hold no ${symbol} yet`;
    if (limits && preview! >= limits.max) status = `highest price allowed, ${status}`;
    if (limits && preview! <= limits.min) status = `lowest price allowed, ${status}`;
  } else if (target !== null) status = `heading to ${inr(target)}`;

  const nudge = (by: number) => limits && last && push(Math.min(limits.max, Math.max(limits.min, roundTo(last * (1 + by), limits.tick))));

  return (
    <div className="desk">
      <header>
        <h1>Tilt</h1>
        <nav aria-label="Stocks" ref={list}>
          {instruments.map((i) => {
            const q = quotes[i.symbol];
            const from = base(q, listings.find((l) => l.symbol === i.symbol)?.previousClose);
            return (
              <button key={i.symbol} aria-pressed={i.symbol === symbol} onClick={() => setSymbol(i.symbol)}>
                <b>{i.symbol}</b>
                <span className={`chip ${q ? way(q.last - from) : ''}`}>{q?.last ? percent(from, q.last) : 'New'}</span>
                <span className="price">{q?.last ? inr(q.last) : 'Opening…'}</span>
                <Trail prices={trails[i.symbol] ?? []} last={q?.last ?? 0} />
              </button>
            );
          })}
        </nav>
        <button className="add link" onClick={() => setFollowing(true)}>Add an index</button>
        <div className="who">
          <span>{user}</span>
          <button className="link" onClick={onLeave}>Log out</button>
        </div>
      </header>

      <section className="worth" aria-label="What you are worth">
        <strong>{inr(Math.round(worth))}</strong>
        <p><span className={`chip ${way(sinceStart)}`}>{signed(sinceStart)}</span> since you started</p>
        {portfolio && <p>{inr(portfolio.cashAvailable)} free to spend</p>}
      </section>
      {instrument && <Today instrument={instrument} listing={listing} quote={quote} />}

      <section className="stage" aria-label={`${symbol} market`}>
        {bars.length > 0 && limits ? (
          <Stage key={symbol} bars={bars} quote={quote} frame={frame} average={average} lean={cost ? gain / cost : 0}
            gainText={held ? `${signed(gain, inrShort)} since you bought` : `No ${symbol} yet`} orders={resting} stops={stops} fills={fills} wire={wire}
            preview={preview} target={target} status={status} limits={limits} flat={flat} follows={follows} onTilt={() => setFlat(false)}
            onPreview={setPreview} onRelease={push} onMoveStop={moveStop} />
        ) : (
          <p className="waiting">{problem || 'Waiting for the first trades…'}</p>
        )}
        <div className="controls">
          <div className="switch" role="group" aria-label="View">
            <button aria-pressed={!flat} onClick={() => setFlat(false)}>Tilted</button>
            <button aria-pressed={flat} onClick={() => setFlat(true)}>Flat</button>
          </div>
          <div className="switch" role="group" aria-label="Time per block">
            {FRAMES.map((f) => (
              <button key={f.s} aria-pressed={frame === f.s} onClick={() => setFrame(f.s)}>{f.label}</button>
            ))}
          </div>
          <div className="switch"><button aria-pressed={wire} onClick={() => setWire(!wire)}>Average of 20</button></div>
          {!follows && (
            <div className="switch" role="group" aria-label={`Push ${symbol} without dragging`}>
              <button onClick={() => nudge(-0.01)}>Push {'\u2212'}1%</button>
              <button onClick={() => nudge(0.01)}>Push +1%</button>
            </div>
          )}
          <p className="key"><i className="up" /> price rose <i className="down" /> price fell <i className="yours" /> yours</p>
        </div>
        {!online && bars.length > 0 && <p className="offline" role="status">Reconnecting to live prices…</p>}
        {problem && bars.length > 0 && <p className="offline" role="alert">{problem}</p>}
        <div className="toast" role="status" data-show={!!toast}>{toast}</div>
      </section>

      <aside>
        <Ticket key={symbol} symbol={symbol} last={last} upper={instrument?.upper ?? 0} cash={portfolio?.cashAvailable ?? 0}
          available={position?.available ?? 0} tick={instrument?.tickSize ?? 5} draft={draft} onPlaced={refresh} />

        <div className="switch tabs" role="group" aria-label="Show">
          <button aria-pressed={tab === 'yours'} onClick={() => setTab('yours')}>Yours</button>
          <button aria-pressed={tab === 'market'} onClick={() => setTab('market')}>Market</button>
        </div>

        {tab === 'market' ? <Depth quote={quote} tape={tape[symbol] ?? []} onPick={(price) => setDraft({ mode: 'price', price })} /> : <>
        <h2>Your shares</h2>
        {portfolio?.positions.length ? (
          <table>
            <thead><tr><th>Stock</th><th>Shares</th><th>Paid</th><th>Gain</th></tr></thead>
            <tbody>
              {portfolio.positions.map((p) => {
                const n = p.available + p.held;
                const g = Math.round(n * (quotes[p.symbol]?.last ?? 0) - p.cost);
                return (
                  <tr key={p.symbol}>
                    <th scope="row"><button className="link" onClick={() => setSymbol(p.symbol)}>{p.symbol}</button></th>
                    <td>{n}</td>
                    <td>{inr(p.cost / n)}</td>
                    <td><span className={`chip ${way(g)}`}>{signed(g, inrShort)}</span></td>
                  </tr>
                );
              })}
            </tbody>
            {portfolio.positions.length > 1 && (
              <tfoot><tr><th scope="row" colSpan={3}>All together</th><td><span className={`chip ${way(gainAll)}`}>{signed(Math.round(gainAll), inrShort)}</span></td></tr></tfoot>
            )}
          </table>
        ) : <p className="empty">None yet. Buy a few, then move the price.</p>}
        {position && position.available > 0 && (
          <div className="actions">
            <button className="quiet" onClick={() => setDraft({ side: 'SELL', mode: 'now', quantity: position.available })}>Sell all {position.available}</button>
            <button className="quiet" onClick={() => setDraft({ side: 'SELL', mode: 'stop', quantity: position.available })}>Set stop and target</button>
          </div>
        )}

        <h2>Waiting orders</h2>
        {open.length || waiting.length ? (
          <ul>
            {waiting.map((t) => (
              <li key={`t${t.id}`}>
                <span>{describe(t)}</span>
                {t.status === 'WAITING' && <button className="link" onClick={() => cancelTrigger(t.id)} aria-label={`Cancel: ${describe(t)}`}>Cancel</button>}
              </li>
            ))}
            {open.map((o) => (
              <li key={o.id}>
                <span>{o.side === 'BUY' ? 'Buy' : 'Sell'} {o.quantity - o.filledQuantity} {o.symbol} {o.price ? `at ${inr(o.price * 100)}` : 'now'}</span>
                <button className="link" onClick={() => cancel(o.id)} aria-label={`Cancel order for ${o.symbol}`}>Cancel</button>
              </li>
            ))}
          </ul>
        ) : <p className="empty">None. Pick “At a price” or “Stop or target”, then move the price through it.</p>}

        {portfolio && <Trades recent={portfolio.recentFills} symbol={symbol} />}
        </>}
      </aside>
      {following && (
        <Follow instruments={instruments} onClose={() => setFollowing(false)}
          onDone={async (l) => { await look().catch(() => {}); setSymbol(l.symbol); setFollowing(false); }} />
      )}
    </div>
  );
}
