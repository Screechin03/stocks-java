import { useEffect, useMemo, useState } from 'react';
import { api, type LiveStrategy, type MyOptions, type Order, type PastBalance, type Trade, type Trigger } from '../api';
import { BarChart, Export, LineChart, Measures, type Measure } from '../charts';
import { iso, rupees } from '../csv';
import type { Candle } from '../market';
import { inr, signed } from '../money';
import {
  drawdown, mean, perYear, returns, roundTrips, scorecard, sharpe, sortino, stdev, sum, valueAtRisk, type Trip,
} from '../quant';
import { clock, duration, num, pct, signedPct } from './format';

/** How far back to look. frames: moments of your balance; seconds: candle size used to price shares then. */
const WINDOWS = {
  hour: { label: 'Last hour', ms: 3_600_000, frames: 60, seconds: 60 },
  day: { label: 'Last 7 hours', ms: 7 * 3_600_000, frames: 84, seconds: 300 },
} as const;
type Window = keyof typeof WINDOWS;
const INDEX = 'NIFTY50';

interface Data {
  trades: Trade[]; orders: Order[]; triggers: Trigger[]; options: MyOptions | null; strategies: LiveStrategy[];
  balances: PastBalance[]; prices: Record<string, Candle[]>;
}

async function load(window: Window): Promise<Data> {
  const w = WINDOWS[window];
  const to = Date.now();
  const trades: Trade[] = [];
  let next: string | null = null;
  for (let page = 0; page < 5; page++) { // the newest 500 trades are plenty to grade a way of trading
    const p: { trades: Trade[]; next: string | null } = await api.history(undefined, next, 100);
    trades.push(...p.trades);
    next = p.next;
    if (!next) break;
  }
  const [orders, triggers, options, strategies, balances] = await Promise.all([
    api.orders(), api.triggers(), api.myOptions().catch(() => null), api.strategies().catch(() => []),
    api.pastBalances(to - w.ms, to, w.frames),
  ]);
  const symbols = new Set([INDEX, ...balances.flatMap((b) => b.shares.map((s) => s.asset))]);
  const limit = Math.ceil(w.ms / 1000 / w.seconds) + 2;
  const prices = Object.fromEntries(await Promise.all([...symbols].map(async (s) => {
    const r = await fetch(`/api/market/${s}/candles?seconds=${w.seconds}&limit=${limit}`).catch(() => null);
    return [s, r?.ok ? ((await r.json()) as Candle[]) : []] as const;
  })));
  return { trades, orders, triggers, options, strategies, balances, prices };
}

/** The last close at or before a moment: what a share was worth then. */
function priceAt(candles: Candle[], ms: number) {
  let price = candles[0]?.close ?? NaN;
  for (const c of candles) {
    if (c.time * 1000 > ms) break;
    price = c.close;
  }
  return price;
}

/** Everything you owned, minus what you owe, at each moment. In paise. */
function worth(balances: PastBalance[], prices: Record<string, Candle[]>) {
  return balances.map((b) => {
    const at = Date.parse(b.at);
    const cash = b.cashAvailable + b.cashHeld + b.cashMargin;
    const shares = sum(b.shares.map((s) => (s.available + s.held - s.borrowed) * (priceAt(prices[s.asset] ?? [], at) || 0)));
    return { at, value: cash + shares };
  });
}

interface Skill { name: string; done: boolean; how: string }

function skills(d: Data, trips: Trip[]): Skill[] {
  const filled = (o: Order) => o.filledQuantity > 0;
  const card = scorecard(trips);
  const own = d.triggers.filter((t) => !t.forced);
  return [
    { name: 'Buy at the market price', done: d.orders.some((o) => o.type === 'MARKET' && o.side === 'BUY' && filled(o)), how: 'On Trade, buy without setting a price. You pay the best ask, and the spread.' },
    { name: 'Wait at your own price', done: d.orders.some((o) => o.type === 'LIMIT'), how: 'Set a price below the market. Your order waits in the book: you earn the spread instead of paying it.' },
    { name: 'Change your mind in time', done: d.orders.some((o) => o.status === 'CANCELLED'), how: 'Cancel an order that is still waiting.' },
    { name: 'Protect a position with a stop', done: own.length > 0, how: 'Add a stop below what you bought. It sells for you if the price falls there.' },
    { name: 'Let a stop or target do its job', done: own.some((t) => t.status === 'FIRED' || t.status === 'DONE'), how: 'Leave one waiting until the price reaches it.' },
    { name: 'Sell short and buy back', done: ['SHORT', 'COVER'].every((p) => d.orders.some((o) => o.purpose === p && filled(o))), how: 'Sell borrowed shares and buy them back. You profit if the price falls, and can lose without limit if it rises.' },
    { name: 'Trade an option', done: (d.options?.deals.length ?? 0) > 0, how: 'On Options, buy a call or a put. Watch how the Greeks say it will move.' },
    { name: 'Let a rule trade for you', done: d.strategies.length > 0, how: 'On Strategies, test a rule on the past, then run it live.' },
    { name: 'Trade three markets', done: new Set(d.trades.map((t) => t.symbol)).size >= 3, how: 'Different markets move differently. Diversifying lowers risk only if they do not move together.' },
    { name: 'Finish ten round trips', done: trips.length >= 10, how: 'A trip is shares bought and sold again. Ten are the least that say anything about your way of trading.' },
    { name: 'Win more than you lose over ten trips', done: trips.length >= 10 && card.profitFactor > 1, how: 'All wins divided by all losses above 1. Many small losses are fine if the wins are bigger.' },
    { name: 'Keep every loss under 2%', done: trips.length >= 5 && trips.every((t) => t.gain > -0.02), how: 'Over at least five trips. Small losses are what keep traders in the game.' },
  ];
}

export function You() {
  const [window, setWindow] = useState<Window>('hour');
  const [data, setData] = useState<Data | null>(null);
  const [problem, setProblem] = useState('');

  useEffect(() => {
    let live = true;
    setProblem('');
    const run = () => load(window).then((d) => { if (live) { setData(d); setProblem(''); } }, (e: Error) => live && setProblem(e.message));
    void run();
    const again = setInterval(() => { if (!document.hidden) void run(); }, 30_000);
    return () => { live = false; clearInterval(again); };
  }, [window]);

  const view = useMemo(() => {
    if (!data) return null;
    const fills = data.trades.map((t) => ({ symbol: t.symbol, side: t.side, quantity: t.quantity, price: t.pricePaise, at: Date.parse(t.at) }));
    const trips = roundTrips(fills);
    const all = worth(data.balances, data.prices);
    const curve = all.slice(Math.max(0, all.findIndex((c) => c.value > 0))); // before your account existed, there is nothing to measure
    const values = curve.map((c) => c.value);
    const r = returns(values);
    const index = curve.map((c) => priceAt(data.prices[INDEX] ?? [], c.at));
    const yearly = perYear(WINDOWS[window].ms / 1000 / WINDOWS[window].frames);
    return { trips, card: scorecard(trips), curve, values, r, index, yearly, dd: drawdown(values), skills: skills(data, trips) };
  }, [data, window]);

  if (problem && !data) return <p className="error">Your numbers could not be loaded: {problem}</p>;
  if (!data || !view) return <p className="empty">Adding up your trades.</p>;

  const { trips, card, curve, values, r, index, yearly, dd } = view;
  const start = values[0];
  const change = values.length > 1 ? values.at(-1)! / start - 1 : NaN;
  const indexChange = index.length > 1 ? index.at(-1)! / index[0] - 1 : NaN;
  const risk = valueAtRisk(r);
  const done = view.skills.filter((s) => s.done).length;
  const bySymbol = [...new Set(trips.map((t) => t.symbol))].map((s) => ({ s, pnl: sum(trips.filter((t) => t.symbol === s).map((t) => t.pnl)) }));
  const lastTrips = trips.slice(-40);

  const measures: Measure[] = [
    { group: 'Results', name: 'Change in what you own', value: signedPct(change), means: `${WINDOWS[window].label.toLowerCase()}, cash and shares at that moment's prices.` },
    { group: 'Results', name: 'The index', value: signedPct(indexChange), means: 'NIFTY 50 over the same time. Beating it is the test: otherwise an index fund would have done better.' },
    { group: 'Results', name: 'Profit from finished trips', value: signed(card.pnl, inr), means: 'Shares bought and sold again, first in first out. Open positions are not counted.' },
    { group: 'Risk', name: 'Volatility per year', value: pct(stdev(r) * Math.sqrt(yearly), 1), means: 'How much your wealth swings, on a yearly scale. Shares swing about 20 to 30% a year.' },
    { group: 'Risk', name: 'Sharpe ratio', value: num(sharpe(r, yearly)), means: 'Return per unit of risk, per year. Above 1 is good, above 2 rare. Over one hour it is mostly luck.' },
    { group: 'Risk', name: 'Sortino ratio', value: num(sortino(r, yearly)), means: 'Like Sharpe, but only falls count as risk.' },
    { group: 'Risk', name: 'Deepest fall', value: pct(-dd.max), means: 'From your highest point to the lowest after it. The pain you had to sit through.' },
    { group: 'Risk', name: 'Value at risk, 95%', value: pct(risk.var), means: `In 19 of 20 periods of ${duration(WINDOWS[window].ms / 1000 / WINDOWS[window].frames)}, you lost less than this.` },
    { group: 'Risk', name: 'Expected shortfall', value: pct(risk.shortfall), means: 'The average loss in the worst 1 in 20. It sees how bad the tail is; value at risk does not.' },
    { group: 'Your trades', name: 'Round trips', value: `${card.trips}`, means: 'Shares bought and sold again, or sold short and bought back.' },
    { group: 'Your trades', name: 'Win rate', value: pct(card.winRate, 0), means: 'Trips that made money. Good traders often win less than half the time.' },
    { group: 'Your trades', name: 'Average win and loss', value: `${Number.isFinite(card.averageWin) ? `+${inr(card.averageWin)}` : 'no wins'}, ${Number.isFinite(card.averageLoss) ? `\u2212${inr(card.averageLoss)}` : 'no losses'}`, means: 'What matters with the win rate: winning 40% of the time works if wins are twice the losses.' },
    { group: 'Your trades', name: 'Profit factor', value: num(card.profitFactor), means: 'All wins over all losses. Above 1 makes money; above 1.5 is a strong way of trading.' },
    { group: 'Your trades', name: 'Expectancy', value: Number.isFinite(card.expectancy) ? signed(card.expectancy, inr) : 'not yet', means: 'What one more trip is worth on average, if you keep trading like this.' },
    { group: 'Your trades', name: 'Kelly fraction', value: pct(card.kelly, 0), means: 'The share of your money these odds deserve per bet. Below 0: this way of trading loses. Professionals bet half of it at most.' },
    { group: 'Your trades', name: 'Time in a trip', value: duration(card.averageHoldSeconds), means: 'On average, from buying to selling.' },
    { group: 'Your trades', name: 'Longest losing streak', value: `${card.longestLosing}`, means: 'Losses in a row. Plan for streaks twice this long.' },
  ];

  return (
    <div className="analytics-view">
      <section className="panel progress">
        <div className="head">
          <h2>Your skills <span>{done} of {view.skills.length} practised</span></h2>
          <meter min={0} max={view.skills.length} value={done} aria-label="Skills practised" />
        </div>
        <ul className="skills">
          {view.skills.map((s) => (
            <li key={s.name} data-done={s.done || undefined}>
              <b>{s.name}</b>
              <span className="chip">{s.done ? 'Done' : 'Not yet'}</span>
              <p>{s.how}</p>
            </li>
          ))}
        </ul>
      </section>

      <section className="panel">
        <div className="head">
          <h2>What you own, against the index</h2>
          <div className="switch" role="group" aria-label="Time">
            {(Object.keys(WINDOWS) as Window[]).map((w) => (
              <button key={w} aria-pressed={w === window} onClick={() => setWindow(w)}>{WINDOWS[w].label}</button>
            ))}
          </div>
        </div>
        <p>Both start at 100. Above the dashed line, you did better than buying the index and waiting.</p>
        <LineChart label="Your wealth and the index" empty="Your wealth is measured once a minute. Trade for a few minutes and its line appears here." x={curve.map((c) => c.at)} xFormat={clock} format={(v) => v.toFixed(2)}
          series={[
            { name: 'You', tone: 'yours', values: values.map((v) => (v / start) * 100) },
            { name: 'NIFTY 50', tone: 'grey', dash: true, values: index.map((v) => (v / index[0]) * 100) },
          ]} />
        <h3>How far below your best</h3>
        <LineChart label="Drawdown" height={120} empty="The deepest fall from your best appears with the line above."  x={curve.map((c) => c.at)} xFormat={clock} format={(v) => pct(v, 1)} zero
          series={[{ name: 'Below your best', tone: 'down', area: true, values: dd.under }]} />
        <Export name="wealth" rows={() => [['time', 'worth_rupees', 'index', 'drawdown'], ...curve.map((c, i) => [iso(c.at), rupees(c.value), index[i], dd.under[i]])]} />
      </section>

      <div className="pair">
        <section className="panel">
          <h2>Your last trips <span>{lastTrips.length ? `${lastTrips.length} newest` : ''}</span></h2>
          {lastTrips.length ? (
            <BarChart label="Profit per trip" signed values={lastTrips.map((t) => t.pnl)} format={(v) => signed(v, inr)}
              labels={lastTrips.map((t) => `${t.symbol} ${t.direction === 'LONG' ? 'bought' : 'short'} ${t.quantity} at ${inr(t.openPrice)}, ${clock(t.closedAt)}`)}
              ends={['older', 'newest']} />
          ) : <p className="empty">Buy some shares and sell them again: every trip appears here.</p>}
        </section>
        <section className="panel">
          <h2>Profit by market</h2>
          {bySymbol.length ? (
            <BarChart label="Profit by market" signed values={bySymbol.map((b) => b.pnl)} labels={bySymbol.map((b) => b.s)} format={(v) => signed(v, inr)}
              ends={[bySymbol[0].s, bySymbol.at(-1)!.s]} />
          ) : <p className="empty">Nothing finished yet.</p>}
        </section>
      </div>

      <section className="panel">
        <h2>Your numbers</h2>
        <Measures name="your-numbers" items={measures} />
      </section>

      <section className="panel">
        <div className="head">
          <h2>Every trip <span>{trips.length}</span></h2>
          <Export name="trips" rows={() => [['symbol', 'direction', 'quantity', 'opened', 'open_rupees', 'closed', 'close_rupees', 'pnl_rupees', 'gain'],
            ...trips.map((t) => [t.symbol, t.direction, t.quantity, iso(t.openedAt), rupees(t.openPrice), iso(t.closedAt), rupees(t.closePrice), rupees(t.pnl), t.gain])]} />
        </div>
        {trips.length ? (
          <div className="scroll">
            <table>
              <thead><tr><th>Market</th><th>Shares</th><th>In</th><th>Out</th><th>Held</th><th>Profit</th></tr></thead>
              <tbody>
                {[...trips].reverse().slice(0, 12).map((t, i) => (
                  <tr key={i}>
                    <th scope="row">{t.symbol} {t.direction === 'SHORT' && <small>short</small>}</th>
                    <td>{t.quantity}</td><td>{inr(t.openPrice)}</td><td>{inr(t.closePrice)}</td>
                    <td>{duration((t.closedAt - t.openedAt) / 1000)}</td>
                    <td>{signed(t.pnl, inr)} <small>{signedPct(t.gain)}</small></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : <p className="empty">No finished trips yet.</p>}
        {trips.length > 12 && <p className="note">The 12 newest. Download all {trips.length} with the button.</p>}
        <p className="note">Average trip return {pct(mean(trips.map((t) => t.gain)))}, from your newest {data.trades.length} trades.</p>
      </section>
    </div>
  );
}
