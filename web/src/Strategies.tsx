import { useCallback, useEffect, useMemo, useRef, useState, type CSSProperties, type FormEvent } from 'react';
import { api, type Backtest, type Instrument, type Landscape as Terrain, type LiveStrategy, type Period } from './api';
import { CourseChart } from './CourseChart';
import { market, useMarket } from './market';
import { useLatest } from './latest';
import { inr, inrShort, signed } from './money';
import { allowed, describe, PERIODS, ruleAt, RULES, type Kind, type Spot } from './rules';
import { Landscape } from './stage/Landscape';

const STEPS = [{ s: 5, label: '5 s' }, { s: 30, label: '30 s' }, { s: 120, label: '2 min' }];
const ALSO = ['RELIANCE', 'TCS', 'INFY', 'HDFCBANK'];
const pct = (f: number) => `${f > 0 ? '+' : f < 0 ? '\u2212' : ''}${Math.abs(f * 100).toFixed(1)}%`;
const day = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short', year: 'numeric' });
const moment = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short', hour: 'numeric', minute: '2-digit' });
const clock = new Intl.DateTimeFormat('en-IN', { hour: 'numeric', minute: '2-digit', second: '2-digit' });

export function Strategies() {
  const [instruments, setInstruments] = useState<Instrument[]>([]);
  const [symbol, setSymbol] = useState('');
  const [period, setPeriod] = useState<Period>('FIVE_YEARS');
  const [kind, setKind] = useState<Kind>('CROSSOVER');
  const [spots, setSpots] = useState<Record<Kind, Spot>>({ CROSSOVER: RULES.CROSSOVER.start, DIP: RULES.DIP.start, BREAKOUT: RULES.BREAKOUT.start });
  const [money, setMoney] = useState('500000');
  const [seconds, setSeconds] = useState(5);
  const [problem, setProblem] = useState('');
  const [starting, setStarting] = useState(false);
  const [live, setLive] = useState<LiveStrategy[] | null>(null);
  const running = useRef<HTMLElement>(null);

  const info = RULES[kind];
  const spot = spots[kind];
  const rule = useMemo(() => ruleAt(kind, spot), [kind, spot]);
  const budgetPaise = Math.round(Number(money) * 100) || 0;
  const enough = budgetPaise >= 10_000_00 && budgetPaise <= 1_00_00_000_00;
  const unit = PERIODS[period].unit;

  const move = useCallback((to: Spot, moved: 'x' | 'y' = 'x') => setSpots((s) => ({ ...s, [kind]: allowed(kind, to, moved) })), [kind]);

  useEffect(() => {
    let again: ReturnType<typeof setTimeout>;
    const load = () => api.instruments().then((list) => {
      const known = list.filter((i) => i.source || ALSO.includes(i.symbol));
      setInstruments(known);
      setSymbol((s) => s || (known.find((i) => i.source) ?? known[0])?.symbol || '');
    }).catch((e: Error) => { setProblem(e.message); again = setTimeout(load, 3000); });
    void load();
    return () => clearTimeout(again);
  }, []);

  const refresh = useCallback(() => api.strategies().then(setLive).catch(() => {}), []);
  useEffect(() => {
    void refresh();
    const again = setInterval(() => { if (!document.hidden) void refresh(); }, 2000);
    return () => clearInterval(again);
  }, [refresh]);

  const ready = !!symbol && enough;
  const terrain = useLatest<Terrain>(ready ? () => api.landscape({ symbol, period, rule: kind, budgetPaise }) : null, 200, [symbol, period, kind, budgetPaise, ready]);
  const test = useLatest<Backtest>(ready ? () => api.backtest({ symbol, period, rule, budgetPaise }) : null, 90, [symbol, period, rule, budgetPaise, ready]);

  const gains = terrain.value?.gains.flat().filter((g): g is number => g !== null) ?? [];
  const better = terrain.value ? gains.filter((g) => g > terrain.value!.held).length : 0;

  async function start(e: FormEvent) {
    e.preventDefault();
    setStarting(true);
    setProblem('');
    try {
      await api.startStrategy({ symbol, rule, seconds, budgetPaise });
      await refresh();
      running.current?.scrollIntoView({ behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth', block: 'start' });
    } catch (err) {
      setProblem((err as Error).message);
    } finally {
      setStarting(false);
    }
  }

  const slider = (axis: 'x' | 'y') => {
    const list = axis === 'x' ? info.xs : info.ys;
    const value = list[spot[axis]];
    const words = `${value}${info.suffix[axis === 'x' ? 0 : 1]}${axis === 'y' && kind === 'DIP' ? '' : ` ${unit}`}`;
    return (
      <label>
        <span>{info[axis]} <b>{words}</b></span>
        <input type="range" min={0} max={list.length - 1} step={1} value={spot[axis]} aria-valuetext={words}
          style={{ '--at': `${(spot[axis] / (list.length - 1)) * 100}%` } as CSSProperties}
          onChange={(e) => move({ ...spot, [axis]: Number(e.target.value) }, axis)} />
      </label>
    );
  };

  return (
    <main className="lab">
      <section className="terrain" aria-label="The result of every setting">
        <div className="about">
          <h2>Every setting of this rule, tried on {period === 'FIVE_YEARS' ? '5 years' : period === 'ONE_YEAR' ? '1 year' : '1 month'} of {symbol || 'prices'}</h2>
          <p>{terrain.value
            ? better === 0 ? `Taller is better. None of the ${gains.length} settings beats just holding.`
              : `Taller is better. ${better} of ${gains.length} settings beat${better === 1 ? 's' : ''} just holding.`
            : 'Taller is better. Click a block to use its setting.'}</p>
        </div>
        <Landscape values={terrain.value?.gains ?? []} level={terrain.value?.held ?? null} at={spot} onPick={move} text={pct}
          names={[info.x, info.y]} xs={info.xs.map((v) => `${v}`)} ys={info.ys.map((v) => `${v}${info.suffix[1]}`)} />
        {terrain.error && !terrain.value && <p className="waiting" role="alert">{terrain.error}</p>}
        {!terrain.value && !terrain.error && <p className="waiting">Fetching past prices</p>}
        <p className="key"><span><i className="up" /> made money</span> <span><i className="down" /> lost money</span> <span><i className="yours" /> your setting</span></p>
      </section>

      <aside>
        <form className="ticket" onSubmit={start} aria-label="Your rule">
          <div className="switch" role="group" aria-label="Rule">
            {(Object.keys(RULES) as Kind[]).map((k) => <button key={k} type="button" aria-pressed={k === kind} onClick={() => setKind(k)}>{RULES[k].name}</button>)}
          </div>
          <p className="says">{info.says(info.xs[spot.x], info.ys[spot.y], unit)}</p>
          {slider('x')}
          {slider('y')}
          <div className="pair">
            <label><span>Market</span>
              <select value={symbol} onChange={(e) => setSymbol(e.target.value)}>
                {instruments.map((i) => <option key={i.symbol} value={i.symbol}>{i.name ?? i.symbol}</option>)}
              </select>
            </label>
            <label><span>Past prices</span>
              <select value={period} onChange={(e) => setPeriod(e.target.value as Period)}>
                {(Object.keys(PERIODS) as Period[]).map((p) => <option key={p} value={p}>{PERIODS[p].name}</option>)}
              </select>
            </label>
          </div>
          <label><span>Rupees to use</span>
            <input type="number" inputMode="numeric" min={10000} max={10000000} step={1000} required value={money} onChange={(e) => setMoney(e.target.value)} aria-invalid={!enough} aria-describedby="money-hint" />
            {!enough && <small id="money-hint" className="error">Between ₹10,000 and ₹1 crore</small>}
          </label>
          <div className="live">
            <span id="step">One step, when it trades live</span>
            <div className="switch" role="group" aria-labelledby="step">
              {STEPS.map((x) => <button key={x.s} type="button" aria-pressed={x.s === seconds} onClick={() => setSeconds(x.s)}>{x.label}</button>)}
            </div>
          </div>
          {problem && <p className="error" role="alert">{problem}</p>}
          <button className="primary" disabled={starting || !ready}>{starting ? 'Starting' : `Trade ${symbol} live with it`}</button>
        </form>
      </aside>

      {test.value ? <Outcome test={test.value} budget={budgetPaise} period={period} error={test.error} busy={test.busy} />
        : <section className="outcome"><p className={test.error ? 'error' : 'empty'}>{test.error || 'Running your rule through the past'}</p></section>}

      <section className="running" ref={running}>
        <h2>Trading live</h2>
        {live === null ? <p className="empty">Asking for your strategies</p>
          : live.length === 0 ? <p className="empty">Nothing yet. Choose a setting above and let it trade. It uses its own budget and leaves your other shares alone.</p>
            : <ul>{live.map((s) => <Live key={s.id} s={s} onStopped={refresh} />)}</ul>}
      </section>
    </main>
  );
}

function Outcome({ test, budget, period, error, busy }: { test: Backtest; budget: number; period: Period; error: string; busy: boolean }) {
  const [all, setAll] = useState(false);
  const { course, rounds, parts } = test;
  const end = course.worth[course.worth.length - 1];
  const done = rounds.filter((r) => r.gain !== null);
  const won = done.filter((r) => r.gain! > 0).length;
  const format = period === 'FIVE_YEARS' ? day : moment;
  const shown = [...rounds].reverse().slice(0, all ? undefined : 5);
  const [before, after] = parts;
  const fadedAway = before.gain > before.heldGain && after.gain < after.heldGain;
  return (
    <section className="outcome" aria-busy={busy}>
      <h2>{inrShort(budget)} became {inrShort(end)}</h2>
      <p>
        Just holding made it {inrShort(course.held[course.held.length - 1])}.{' '}
        {done.length ? `${won} of ${done.length} round trips made money, and costs took ${inrShort(test.costsPaise)}. ` : 'The rule never bought and sold. '}
        At the worst moment {(test.worst * 100).toFixed(0)}% was gone.
      </p>
      {error && <p className="error" role="alert">{error}</p>}
      <CourseChart course={course} rounds={rounds} daily={period === 'FIVE_YEARS'} split={after.from} />

      <div className="proof">
        <div>
          <h3>Would it have kept working?</h3>
          <p>{fadedAway
            ? 'It beat holding in the first part and lost to it afterwards. That often means the setting was luck.'
            : 'Choose a setting by the first part only, then look at the second. That part is as close to the future as the past can get.'}</p>
          <table>
            <thead><tr><th>Time</th><th>Your rule</th><th>Just holding</th></tr></thead>
            <tbody>
              {parts.map((p) => (
                <tr key={p.from}><th scope="row">{day.format(p.from * 1000)} to {day.format(p.to * 1000)}</th><td>{pct(p.gain)}</td><td>{pct(p.heldGain)}</td></tr>
              ))}
            </tbody>
          </table>
        </div>
        <div>
          <h3>Its trades</h3>
          {rounds.length === 0 ? <p className="empty">None. The price never did what this rule waits for.</p> : (
            <>
              <table>
                <thead><tr><th>Bought</th><th>Sold</th><th>Gain</th></tr></thead>
                <tbody>
                  {shown.map((r) => (
                    <tr key={r.boughtAt}>
                      <th scope="row">{format.format(r.boughtAt * 1000)}<small>{r.shares} at {inr(r.buyPrice)}</small></th>
                      <td>{r.soldAt === null ? 'Still there' : <>{format.format(r.soldAt * 1000)}<small>at {inr(r.sellPrice!)}</small></>}</td>
                      <td>{r.gain === null ? '' : <span className={`chip ${r.gain > 0 ? 'up' : 'down'}`}>{signed(r.gain, inrShort)}</span>}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
              {rounds.length > 5 && <button className="link" onClick={() => setAll(!all)}>{all ? 'Show the last 5' : `Show all ${rounds.length}`}</button>}
            </>
          )}
        </div>
      </div>
    </section>
  );
}

function Live({ s, onStopped }: { s: LiveStrategy; onStopped: () => Promise<void> }) {
  const { quotes } = useMarket();
  const [busy, setBusy] = useState(false);
  const last = quotes[s.symbol]?.last ?? 0;
  useEffect(() => { if (s.quantity && !last) void market.loadHistory(s.symbol); }, [s.quantity, s.symbol, last]);
  const worth = s.cashPaise + s.quantity * last;
  const gain = worth - s.budgetPaise;
  const newest = s.decisions[0];
  const stop = async () => {
    setBusy(true);
    await api.stopStrategy(s.id).catch(() => {}); // already stopped: the list will show it
    await onStopped();
    setBusy(false);
  };
  return (
    <li>
      <div>
        <b>{s.symbol}</b>
        <span>{describe(s.rule)}, every {s.seconds < 60 ? `${s.seconds} seconds` : `${s.seconds / 60} minutes`}</span>
      </div>
      <p>
        {s.status === 'FAILED' ? <span className="error">Stopped: {s.reason}</span>
          : s.status === 'STOPPED' ? `Stopped.${s.quantity ? ` You keep its ${s.quantity} shares.` : ''}`
            : s.quantity ? `Owns ${s.quantity} shares` : 'Waiting for its moment'}
        {newest && <small>{newest.filled === null ? 'Order on its way' : newest.filled === 0 ? `Could not ${newest.side === 'BUY' ? 'buy' : 'sell'}`
          : `${newest.side === 'BUY' ? 'Bought' : 'Sold'} ${newest.filled} at ${inr(newest.value! / newest.filled)}`}, {clock.format(new Date(newest.at))}</small>}
      </p>
      <p className="sum">{s.quantity && !last ? 'Asking for the price' : <>{inr(worth)}<span className={`chip ${gain > 0 ? 'up' : gain < 0 ? 'down' : ''}`}>{signed(gain)}</span></>}</p>
      {s.status === 'RUNNING' && <button className="quiet" disabled={busy} onClick={stop}>{busy ? 'Stopping' : 'Stop it'}</button>}
    </li>
  );
}
