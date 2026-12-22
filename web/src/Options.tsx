import { useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from 'react';
import { api, ApiError, type Deal, type MyOptions, type OptionBoard, type OptionPosition, type Quote, type Scenarios } from './api';
import { useLatest } from './latest';
import { inr, inrShort, signed } from './money';
import {
  locate, optionWords, parseContract, priceFor, saysWords, sensitivities, settle, levelWords, timeLeft, whenShort, whenWords,
  type OptionKind,
} from './contracts';
import { Export } from './charts';
import { rupees } from './csv';
import { OptionStudy } from './OptionStudy';
import { notify } from './notify';
import { Landscape, type Place } from './stage/Landscape';

type View = 'prices' | 'whatif';
type Side = 'BUY' | 'SELL';
const MOST = 10_000; // units in one deal, as in the options service
const clock = new Intl.DateTimeFormat('en-IN', { timeZone: 'Asia/Kolkata', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });

export function Options() {
  const [board, setBoard] = useState<OptionBoard | null>(null);
  const [boardError, setBoardError] = useState('');
  const [mine, setMine] = useState<MyOptions | null>(null);
  const [mineError, setMineError] = useState('');
  const [cash, setCash] = useState<number | null>(null);
  const [kind, setKind] = useState<OptionKind>('CALL');
  const [chosen, setChosen] = useState<string | null>(null);
  const [view, setView] = useState<View>('prices');
  const [look, setLook] = useState<Place | null>(null);
  const [side, setSide] = useState<Side>('BUY');
  const [units, setUnits] = useState('10');
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState('');
  const [news, setNews] = useState('');
  const request = useRef<string | null>(null);
  const ticket = useRef<HTMLFormElement>(null);
  const reload = useRef<() => void>(() => {});

  useEffect(() => { // the index moves every second, so do the prices
    let stop = false;
    let again: ReturnType<typeof setTimeout>;
    const load = () => {
      clearTimeout(again);
      api.optionBoard().then(
        (b) => { if (!stop) { setBoard(b); setBoardError(''); } },
        (e: Error) => { if (!stop) setBoardError(e.message); },
      ).finally(() => { if (!stop) again = setTimeout(load, document.hidden ? 6000 : 1000); }); // as often as the service reads the index
    };
    reload.current = load;
    load();
    return () => { stop = true; clearTimeout(again); };
  }, []);

  const refreshMine = useCallback(() => Promise.all([api.myOptions(), api.portfolio()]).then(
    ([m, p]) => { setMine(m); setCash(p.cashAvailable); setMineError(''); },
    (e: Error) => setMineError(e.message),
  ), []);
  useEffect(() => {
    void refreshMine();
    const again = setInterval(() => { if (!document.hidden) void refreshMine(); }, 3000);
    return () => clearInterval(again);
  }, [refreshMine]);

  const now = new Date();
  const quote = board ? settle(board, kind, chosen) : null;
  const name = quote?.contract ?? null;
  const contract = name ? parseContract(name) : null;
  const at = board && name ? locate(board, name) : null;
  const held = mine?.positions.find((p) => p.contract === name && (p.state === 'OPEN' || p.state === 'CLOSED'));
  const count = Math.floor(Number(units));
  const valid = count >= 1 && count <= MOST;
  const price = quote ? priceFor(quote, side) : 0;
  const closed = !!contract && !!board && contract.expiry.getTime() - board.closesBeforeSeconds * 1000 <= now.getTime();
  const unwanted = side === 'SELL' && !!held && !!quote && quote.bid === 0; // far from its level, little time: nobody pays for it
  const most = side === 'SELL' ? held?.quantity ?? 0 : quote && cash !== null && quote.ask > 0 ? Math.min(MOST, Math.floor(cash / quote.ask)) : 0;

  useEffect(() => { request.current = null; }, [name, side, count]); // another deal: another request
  useEffect(() => { setLook(null); }, [name]);
  useEffect(() => { setNews(''); setProblem(''); }, [name, side]);

  const scenarios = useLatest<Scenarios>(view === 'whatif' && name ? () => api.optionScenarios(name) : null, 60, [view, name]);

  const pickOnBoard = useCallback((p: Place) => {
    if (!board) return;
    setChosen((kind === 'CALL' ? board.calls : board.puts)[p.y][p.x].contract);
  }, [board, kind]);

  function sellFromList(p: OptionPosition) {
    const c = parseContract(p.contract)!;
    setKind(c.kind);
    setChosen(p.contract);
    setSide('SELL');
    setUnits(String(p.quantity));
    ticket.current?.scrollIntoView({ behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth', block: 'nearest' });
    ticket.current?.querySelector<HTMLInputElement>('input')?.focus({ preventScroll: true });
  }

  async function trade(e: FormEvent) {
    e.preventDefault();
    if (!quote || !valid) return;
    request.current ??= crypto.randomUUID(); // kept until a clear answer, so pressing again can never make a second deal
    setBusy(true);
    setProblem('');
    setNews('');
    try {
      const d = await api.deal({ requestId: request.current, contract: quote.contract, side, quantity: count, seenPaise: price });
      request.current = null;
      setNews(d.status === 'DONE'
        ? `${side === 'BUY' ? 'Bought' : 'Sold'} ${count} at ${inr(d.pricePaise)} each.`
        : 'Sent. The ledger hasn\u2019t confirmed it yet; it will show under Your options in a moment.');
      notify(d.status === 'DONE' ? `${side === 'BUY' ? 'Bought' : 'Sold'} ${count} ${quote.contract} at ${inr(d.pricePaise)} each.` : `Deal sent for ${count} ${quote.contract}. Waiting for the ledger.`);
      void refreshMine();
    } catch (err) {
      const answer = err instanceof ApiError ? err : null;
      if (answer && answer.status >= 400 && answer.status < 500) request.current = null;
      const moved = answer?.status === 409 ? (answer.body?.quote as Quote | undefined) : undefined;
      if (moved) {
        setProblem(`The price moved to ${inr(priceFor(moved, side))}. Press again to ${side === 'BUY' ? 'buy' : 'sell'} at it.`);
        reload.current();
      } else {
        setProblem(answer?.status === 422 && side === 'BUY' && /cash/i.test(answer.message)
          ? `Not enough free cash for ${count} at ${inr(price)}.` : (err as Error).message);
      }
      void refreshMine();
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="lab options">
      <section className="terrain" aria-label={view === 'prices' ? 'Every option, priced now' : 'What it could be worth'}>
        <div className="about">
          <div className="switch" role="group" aria-label="Show">
            <button type="button" aria-pressed={view === 'prices'} onClick={() => setView('prices')}>All prices</button>
            <button type="button" aria-pressed={view === 'whatif'} onClick={() => setView('whatif')} disabled={!quote}>What if</button>
          </div>
          {view === 'prices' ? (
            <>
              <h2>Every NIFTY50 {kind === 'CALL' ? 'call' : 'put'}, priced now</h2>
              <p>Across: the level it pays {kind === 'CALL' ? 'above' : 'below'}. Front to back: when it ends. Taller costs more. Practice prices from a model, not from a real options market.</p>
            </>
          ) : (
            <>
              <h2>{held ? `What your ${held.quantity} could be worth` : `What ${valid ? count : 10} could be worth if you buy now`}</h2>
              <p>Across: where NIFTY50 might be. Front to back: from now to the end. Compared with {quote ? inr(held ? Math.round(held.costPaise / held.quantity) : quote.ask) : 'the price'} each, what you {held ? 'paid' : 'would pay'}.</p>
            </>
          )}
        </div>
        {view === 'prices'
          ? <PriceBoard board={board} kind={kind} at={at} onPick={pickOnBoard} now={now} />
          : <WhatIf scenarios={scenarios.value?.contract === name ? scenarios.value : null} basis={quote ? (held ? held.costPaise / held.quantity : quote.ask) : 0}
              units={held ? held.quantity : valid ? count : 10} look={look} onLook={setLook} now={now} />}
        {view === 'prices' && !board && <p className={boardError ? 'waiting error' : 'waiting'} role={boardError ? 'alert' : undefined}>{boardError || 'Pricing every option'}</p>}
        {view === 'whatif' && !scenarios.value && <p className={scenarios.error ? 'waiting error' : 'waiting'}>{scenarios.error || 'Working out every price and day'}</p>}
        {view === 'prices'
          ? <p className="key"><span><i className="up" /> one option, taller costs more</span> <span><i className="yours" /> your choice</span></p>
          : <p className="key"><span><i className="up" /> gain</span> <span><i className="down" /> loss</span> <span><i className="yours" /> the moment you look at</span></p>}
      </section>

      <aside>
        <form className="ticket" data-side={side} onSubmit={trade} ref={ticket} aria-label="Trade this option">
          <div className="switch" role="group" aria-label="Kind">
            <button type="button" aria-pressed={kind === 'CALL'} onClick={() => setKind('CALL')}>Calls</button>
            <button type="button" aria-pressed={kind === 'PUT'} onClick={() => setKind('PUT')}>Puts</button>
          </div>
          {contract && board && quote ? (
            <>
              <div className="chosen">
                <h2>{optionWords(contract)}</h2>
                <p className="says">{saysWords(contract, board.spotPaise, now)}</p>
              </div>
              <dl className="greeks" aria-label={`For ${valid ? count : 1} units`}>
                {sensitivities(quote.greeks, valid ? count : 1, contract.expiry, now).map((s) => (
                  <div key={s.what}><dt>{s.what}</dt><dd>{s.words}</dd></div>
                ))}
              </dl>
            </>
          ) : <p className="empty">{boardError || 'Pricing every option'}</p>}
          <div className="switch" role="group" aria-label="Buy or sell">
            <button type="button" aria-pressed={side === 'BUY'} onClick={() => setSide('BUY')}>Buy</button>
            <button type="button" aria-pressed={side === 'SELL'} onClick={() => setSide('SELL')}>Sell</button>
          </div>
          <div className="field">
            <label htmlFor="units">Units</label>
            <button type="button" className="link" disabled={most < 1} onClick={() => setUnits(String(most))}>Up to {most.toLocaleString('en-IN')}</button>
            <input id="units" inputMode="numeric" type="number" min={1} max={MOST} step={1} required value={units} onChange={(e) => setUnits(e.target.value)}
              aria-invalid={!valid} aria-describedby="units-hint" />
          </div>
          <p className="empty" id="units-hint">
            {!valid ? `Between 1 and ${MOST.toLocaleString('en-IN')} units.`
              : closed ? `Trading in this one has closed. It pays out at ${contract ? clock.format(contract.expiry) : 'the end'}.`
                : side === 'SELL' && !held ? 'You can sell only options you own. Buy some first.'
                  : unwanted ? 'Nobody pays anything for this one now: it is far from its level with little time left. Keep it, it pays if NIFTY50 gets there.'
                  : side === 'BUY' ? `${inr(price)} each now. The most you can lose is what you pay.`
                    : `${inr(price)} each now. You paid ${inr(Math.round(held!.costPaise / held!.quantity))}, so that is ${signed(count * price - Math.round(held!.costPaise * count / held!.quantity))}.`}
          </p>
          {problem && <p className="error" role="alert">{problem}</p>}
          {news && <p className="notice" role="status">{news}</p>}
          <button className="primary" disabled={busy || !quote || !valid || closed || (side === 'SELL' && !held) || unwanted}>
            {busy ? (side === 'BUY' ? 'Buying' : 'Selling') : `${side === 'BUY' ? 'Buy' : 'Sell'} ${valid ? count : ''} for ${inr((valid ? count : 0) * price)}`}
          </button>
        </form>
      </aside>

      {board && <OptionStudy board={board} contract={name} expiry={at?.y ?? 0} units={valid ? count : 1} now={now} positions={mine?.positions ?? []} />}

      <Holdings mine={mine} error={mineError} now={now} onSell={sellFromList} onShow={(c) => { const k = parseContract(c)!.kind; setKind(k); setChosen(c); setView('prices'); }} />
    </main>
  );
}

function PriceBoard({ board, kind, at, onPick, now }: { board: OptionBoard | null; kind: OptionKind; at: Place | null; onPick: (p: Place) => void; now: Date }) {
  const values = useMemo(() => {
    const grid = board ? (kind === 'CALL' ? board.calls : board.puts) : [];
    return board ? board.strikes.map((_, k) => grid.map((row) => row[k].ask)) : [];
  }, [board, kind]);
  const xs = board?.strikes.map(levelWords) ?? [];
  const ys = board?.expiries.map((e) => {
    const t = new Date(e.at);
    const short = whenShort(t, now);
    return short.includes(':') ? `Today ${short}` : short;
  }) ?? [];
  const way = kind === 'CALL' ? 'Above' : 'Below';
  return (
    <Landscape values={values} level={null} at={at ?? { x: 10, y: 1 }} onPick={onPick} text={inr}
      names={[`Pays ${way.toLowerCase()}`, 'Ends']} xs={xs} ys={ys}
      where={(p) => `${way} ${xs[p.x]}, ends ${board ? whenWords(new Date(board.expiries[p.y].at), now) : ''}`} />
  );
}

function WhatIf({ scenarios, basis, units, look, onLook, now }: {
  scenarios: Scenarios | null; basis: number; units: number; look: Place | null; onLook: (p: Place) => void; now: Date;
}) {
  const values = useMemo(() => scenarios ? scenarios.prices.map((_, p) => scenarios.values.map((row) => Math.round((row[p] - basis) * units))) : [], [scenarios, basis, units]);
  const xs = scenarios?.prices.map(levelWords) ?? [];
  const last = (scenarios?.times.length ?? 1) - 1;
  const ys = scenarios?.times.map((t, i) => (i === 0 ? 'Now' : i === last ? 'The end' : whenShort(new Date(t), now))) ?? [];
  const middle = Math.floor(xs.length / 2);
  return (
    <Landscape values={values} level={scenarios ? 0 : null} levelLabel="No gain or loss" at={look ?? { x: middle, y: 0 }} onPick={onLook}
      text={(v) => signed(v, inrShort)} names={['NIFTY50 at', 'When']} xs={xs} ys={ys}
      where={(p) => `NIFTY50 at ${xs[p.x]}, ${p.y === 0 ? 'now' : p.y === last ? 'at the end' : whenWords(new Date(scenarios!.times[p.y]), now)}`} />
  );
}

function Holdings({ mine, error, now, onSell, onShow }: {
  mine: MyOptions | null; error: string; now: Date; onSell: (p: OptionPosition) => void; onShow: (contract: string) => void;
}) {
  return (
    <section className="held">
      <div>
        <h2>Your options</h2>
        {!mine ? <p className={error ? 'error' : 'empty'}>{error || 'Asking for your options'}</p>
          : mine.positions.length === 0 ? <p className="empty">None yet. Choose a block on the board and buy a few.</p> : (
            <ul>{mine.positions.map((p) => <Held key={p.contract} p={p} now={now} onSell={onSell} onShow={onShow} />)}</ul>
          )}
      </div>
      <div>
        <h3>Your last deals</h3>
        {mine && mine.deals.length > 0 && <Export name="option-deals" what="all deals" rows={() => [['time', 'contract', 'side', 'quantity', 'price_rupees', 'status', 'reason'],
          ...mine.deals.map((d) => [d.createdAt, d.contract, d.side, d.quantity, rupees(d.pricePaise), d.status, d.reason ?? ''])]} />}
        {!mine ? null : mine.deals.length === 0 ? <p className="empty">Nothing yet.</p> : (
          <ul className="deals">{mine.deals.slice(0, 8).map((d) => <DealLine key={d.id} d={d} now={now} />)}</ul>
        )}
        <h3>How options work here</h3>
        <p className="empty">A call pays when NIFTY50 ends above its level, a put when it ends below. You can lose at most what you pay, and sell back any time until a minute before the end. Then the exchange pays out at the first NIFTY50 price after it.</p>
      </div>
    </section>
  );
}

function Held({ p, now, onSell, onShow }: { p: OptionPosition; now: Date; onSell: (p: OptionPosition) => void; onShow: (contract: string) => void }) {
  const c = parseContract(p.contract)!;
  const gain = p.valuePaise === null ? null : p.valuePaise - p.costPaise;
  const status = p.state === 'OPEN' ? `Ends ${whenWords(c.expiry, now)}, in ${timeLeft(c.expiry, now)}`
    : p.state === 'CLOSED' ? `Closed for trading, ends at ${clock.format(c.expiry)}`
      : p.state === 'EXPIRED' ? 'Ended. Paying out in a moment'
        : `Paid out at NIFTY50 ${levelWords(p.settlePaise ?? 0)}`;
  return (
    <li>
      <div>
        <button type="button" className="link" onClick={() => onShow(p.contract)}>{optionWords(c)}</button>
        <span>{status}</span>
      </div>
      <div>{p.quantity.toLocaleString('en-IN')} units<span>Paid {inr(p.costPaise)}</span></div>
      <div className="sum">
        {p.valuePaise === null ? 'No price right now' : `${p.state === 'PAID' ? 'Got' : 'Worth'} ${inr(p.valuePaise)}`}
        {gain !== null && <span>{signed(gain)}</span>}
      </div>
      {p.state === 'OPEN' ? <button type="button" className="quiet" onClick={() => onSell(p)}>Sell all {p.quantity.toLocaleString('en-IN')}</button> : <span />}
    </li>
  );
}

function DealLine({ d, now }: { d: Deal; now: Date }) {
  const c = parseContract(d.contract);
  const verb = d.status === 'DONE' ? (d.side === 'BUY' ? 'Bought' : 'Sold')
    : d.status === 'PENDING' ? (d.side === 'BUY' ? 'Buying' : 'Selling') : (d.side === 'BUY' ? 'Couldn\u2019t buy' : 'Couldn\u2019t sell');
  const what = `${verb} ${d.quantity.toLocaleString('en-IN')} ${c ? optionWords(c) : d.contract}`;
  return (
    <li>
      <span>{what} at {inr(d.pricePaise)}{d.status === 'REFUSED' && <small className="error">{d.reason ? d.reason[0].toUpperCase() + d.reason.slice(1) : 'Refused'}</small>}
        {d.status === 'PENDING' && <small>Waiting for the ledger</small>}</span>
      <time dateTime={d.createdAt}>{whenShort(new Date(d.createdAt), now)}</time>
    </li>
  );
}
