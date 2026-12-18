import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { api, isActive, type Fill, type Instrument, type Order, type Portfolio } from './api';
import { aggregate, market, useMarket } from './market';
import { inr, inrShort, percent, roundTo, shares, signed, whatIf, type RestingOrder } from './money';
import { Stage } from './Stage';
import { Ticket } from './Ticket';

const START_CASH = 100_000_000;
const FRAMES = [{ s: 5, label: '5 s' }, { s: 30, label: '30 s' }, { s: 120, label: '2 min' }];
const gainClass = (n: number) => (n > 0 ? 'up' : n < 0 ? 'down' : '');

export function Desk({ user, onLeave }: { user: string; onLeave: () => void }) {
  const { online, quotes, candles } = useMarket();
  const [instruments, setInstruments] = useState<Instrument[]>([]);
  const [symbol, setSymbol] = useState('RELIANCE');
  const [frame, setFrame] = useState(5);
  const [portfolio, setPortfolio] = useState<Portfolio | null>(null);
  const [orders, setOrders] = useState<Order[]>([]);
  const [preview, setPreview] = useState<number | null>(null); // where the player is dragging the price
  const [target, setTarget] = useState<number | null>(null);   // where the market is being pushed
  const [problem, setProblem] = useState('');
  const [toast, setToast] = useState('');
  const seenFills = useRef<Set<string> | null>(null);

  const refresh = useCallback(async () => {
    const [p, o] = await Promise.all([api.portfolio(), api.orders()]);
    setPortfolio(p);
    setOrders(o);
    const fresh: Fill[] = seenFills.current ? p.recentFills.filter((f) => !seenFills.current!.has(f.tradeId + f.side)) : [];
    seenFills.current = new Set(p.recentFills.map((f) => f.tradeId + f.side));
    if (fresh.length) {
      const f = fresh[0];
      const count = fresh.filter((x) => x.orderId === f.orderId).reduce((n, x) => n + x.quantity, 0);
      setToast(`${f.side === 'BUY' ? 'Bought' : 'Sold'} ${count} ${f.symbol} at ${inr(f.pricePaise)}`);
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

  useEffect(() => {
    void market.loadHistory(symbol);
    const again = setInterval(() => market.loadHistory(symbol), 30_000); // heals anything the stream skipped
    setPreview(null);
    setTarget(null);
    return () => clearInterval(again);
  }, [symbol]);

  useEffect(() => {
    if (!toast) return;
    const t = setTimeout(() => setToast(''), 4500);
    return () => clearTimeout(t);
  }, [toast]);

  const instrument = instruments.find((i) => i.symbol === symbol);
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
  const bars = useMemo(() => aggregate(candles[symbol] ?? [], frame), [candles, symbol, frame]);
  const fills = useMemo(() => portfolio?.recentFills.filter((f) => f.symbol === symbol) ?? [], [portfolio, symbol]);

  useEffect(() => { // arrived
    if (target !== null && last && Math.abs(last - target) / target < 0.003) setTarget(null);
  }, [last, target]);

  const limits = instrument && { min: Math.ceil(instrument.lower * 1.01), max: Math.floor(instrument.upper * 0.99), tick: instrument.tickSize };
  const push = useCallback(async (price: number) => {
    setPreview(null);
    setTarget(price);
    try {
      await api.push(symbol, price);
      setProblem('');
    } catch (e) {
      setTarget(null);
      setProblem((e as Error).message);
    }
  }, [symbol]);

  const cancel = async (id: number) => {
    try {
      await api.cancel(id);
      await refresh();
    } catch (e) {
      setToast((e as Error).message);
    }
  };

  const worth = portfolio
    ? portfolio.cashAvailable + portfolio.cashHeld
      + portfolio.positions.reduce((sum, p) => sum + (p.available + p.held) * (quotes[p.symbol]?.last || p.cost / (p.available + p.held)), 0)
    : START_CASH;
  const idea = preview !== null && last ? whatIf(last, preview, held, resting) : null;
  const open = orders.filter(isActive);

  return (
    <div className="desk">
      <header>
        <h1>Tilt</h1>
        <nav aria-label="Stocks">
          {instruments.map((i) => {
            const q = quotes[i.symbol];
            return (
              <button key={i.symbol} aria-pressed={i.symbol === symbol} onClick={() => setSymbol(i.symbol)}>
                <b>{i.symbol}</b>
                <span>{q?.last ? inr(q.last) : '\u2013'}</span>
                {q?.last ? <span className={gainClass(q.last - q.open)}>{percent(q.open, q.last)}</span> : null}
              </button>
            );
          })}
        </nav>
        <div className="who">
          <span>{user}</span>
          <button className="link" onClick={onLeave}>Log out</button>
        </div>
      </header>

      <section className="stage" aria-label={`${symbol} chart`}>
        {bars.length > 0 && limits ? (
          <Stage key={symbol} bars={bars} quote={quote} average={average} held={held} orders={resting} fills={fills} frame={frame}
            preview={preview} target={target} limits={limits} onPreview={setPreview} onRelease={push} />
        ) : (
          <p className="waiting">{problem || 'Waiting for the first trades\u2026'}</p>
        )}
        <div className="frames" role="group" aria-label="Time per candle">
          {FRAMES.map((f) => (
            <button key={f.s} aria-pressed={frame === f.s} onClick={() => setFrame(f.s)}>{f.label}</button>
          ))}
        </div>
        {!online && bars.length > 0 && <p className="offline" role="status">Reconnecting to live prices…</p>}
      </section>

      <section className="mover" aria-label="Move the price">
        <p aria-live="polite" aria-atomic="true">
          {idea && preview !== null ? (
            <>
              At <b>{inr(preview)}</b>{' '}
              {held || idea.crossed.length ? (
                <>you would be <b className={gainClass(idea.change)}>{inrShort(Math.abs(Math.round(idea.change)))}</b>{' '}
                  {idea.change >= 0 ? 'better' : 'worse'} off.{' '}
                  {idea.crossed.map((o) => (
                    <span key={o.id} className="mine">{o.side === 'SELL' ? 'Sells' : 'Buys'} {o.remaining} at {inrShort(o.price)} on the way</span>
                  ))}
                </>
              ) : <>nothing changes for you: you hold no {symbol}.</>}
            </>
          ) : target !== null ? (
            <>Pushing {symbol} to <b>{inr(target)}</b>, one trade at a time.</>
          ) : held ? (
            <>You hold <b>{shares(held)}</b> of {symbol}. Drag the marker and see what that does to them.</>
          ) : (
            <>Buy a few shares, then drag the marker up.</>
          )}
        </p>
        {limits && last > 0 && (
          <div className="push">
            <input type="range" aria-label={`Move ${symbol} to`} min={limits.min} max={limits.max} step={limits.tick * 10}
              value={preview ?? target ?? last} aria-valuetext={inr(preview ?? target ?? last)}
              onChange={(e) => setPreview(roundTo(Number(e.target.value), limits.tick))} />
            <button className="primary" disabled={preview === null} onClick={() => preview !== null && push(preview)}>Move the market</button>
            <button className="link" disabled={preview === null} onClick={() => setPreview(null)}>Put it back</button>
          </div>
        )}
        {problem && bars.length > 0 && <p className="error" role="alert">{problem}</p>}
      </section>

      <aside>
        <div className="worth">
          <span>You are worth</span>
          <strong>{inr(Math.round(worth))}</strong>
          <span className={gainClass(Math.round(worth - START_CASH))}>{signed(Math.round(worth - START_CASH))} since you started</span>
        </div>

        <Ticket key={symbol} symbol={symbol} last={last} upper={instrument?.upper ?? 0} cash={portfolio?.cashAvailable ?? 0}
          available={position?.available ?? 0} onPlaced={refresh} />

        <h2>Your shares</h2>
        {portfolio?.positions.length ? (
          <table>
            <thead><tr><th>Stock</th><th>Held</th><th>Paid</th><th>Gain</th></tr></thead>
            <tbody>
              {portfolio.positions.map((p) => {
                const n = p.available + p.held;
                const gain = n * (quotes[p.symbol]?.last ?? 0) - p.cost;
                return (
                  <tr key={p.symbol}>
                    <th scope="row"><button className="link" onClick={() => setSymbol(p.symbol)}>{p.symbol}</button></th>
                    <td>{n}</td>
                    <td>{inr(p.cost / n)}</td>
                    <td className={gainClass(gain)}>{signed(gain, inrShort)}</td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        ) : <p className="empty">None yet. Your cash: {inr(portfolio?.cashAvailable ?? START_CASH)}</p>}

        <h2>Waiting orders</h2>
        {open.length ? (
          <ul className="orders">
            {open.map((o) => (
              <li key={o.id}>
                <span>{o.side === 'BUY' ? 'Buy' : 'Sell'} {o.quantity - o.filledQuantity} {o.symbol} {o.price ? `at ${inr(o.price * 100)}` : 'now'}</span>
                <button className="link" onClick={() => cancel(o.id)}>Cancel</button>
              </li>
            ))}
          </ul>
        ) : <p className="empty">None. Choose “At a price” to place one, then move the market through it.</p>}

        {portfolio && portfolio.recentFills.length > 0 && (
          <>
            <h2>Your trades</h2>
            <ul className="orders">
              {portfolio.recentFills.slice(0, 8).map((f) => (
                <li key={f.tradeId + f.side}>
                  <span>{f.side === 'BUY' ? 'Bought' : 'Sold'} {f.quantity} {f.symbol} at {inr(f.pricePaise)}</span>
                  <time dateTime={f.at}>{new Date(f.at).toLocaleTimeString('en-IN', { hour: '2-digit', minute: '2-digit' })}</time>
                </li>
              ))}
            </ul>
          </>
        )}
      </aside>

      <div className="toast" role="status" data-show={!!toast}>{toast}</div>
    </div>
  );
}
