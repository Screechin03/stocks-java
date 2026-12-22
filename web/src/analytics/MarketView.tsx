import { useEffect, useMemo, useState } from 'react';
import type { Instrument } from '../api';
import { BarChart, DepthChart, Export, Heatmap, LineChart, Measures, type Measure } from '../charts';
import { iso, rupees } from '../csv';
import { useMarket, type Candle } from '../market';
import { inr } from '../money';
import {
  amihud, autocorrelation, beta, bookShape, correlation, cumulative, histogram, jarqueBera, kurtosis, mean, perYear,
  regression, returns, rollSpread, skewness, stdev, valueAtRisk, varianceRatio,
} from '../quant';
import { bps, clock, clockSeconds, num, pct } from './format';
import { buckets, useSamples } from './record';

const SIZES = { 5: '5 seconds', 60: '1 minute', 300: '5 minutes' } as const;
type Size = keyof typeof SIZES;
const LIMIT = { 5: 720, 60: 420, 300: 84 } as const; // an hour of 5-second candles, 7 hours of the others
const LAGS = 12;

async function candles(symbol: string, seconds: number, limit: number) {
  const r = await fetch(`/api/market/${symbol}/candles?seconds=${seconds}&limit=${limit}`).catch(() => null);
  return r?.ok ? ((await r.json()) as Candle[]) : [];
}

/** Returns of every market at the same moments, for correlations: only times all of them traded. */
function aligned(all: Record<string, Candle[]>) {
  const names = Object.keys(all).filter((s) => all[s].length > 10);
  const maps = names.map((s) => new Map(all[s].map((c) => [c.time, c.close])));
  const times = [...(maps[0]?.keys() ?? [])].filter((t) => maps.every((m) => m.has(t))).sort((a, b) => a - b);
  return { names, returns: maps.map((m) => returns(times.map((t) => m.get(t)!))) };
}

export function MarketView({ instruments }: { instruments: Instrument[] }) {
  const [symbol, setSymbol] = useState(() => sessionStorage.getItem('analytics.symbol') ?? 'TCS');
  const [size, setSize] = useState<Size>(60);
  const [bars, setBars] = useState<Candle[] | null>(null);
  const [every, setEvery] = useState<Record<string, Candle[]>>({});
  const { quotes } = useMarket();
  const samples = useSamples(symbol);
  const quote = quotes[symbol];

  useEffect(() => sessionStorage.setItem('analytics.symbol', symbol), [symbol]);
  useEffect(() => {
    let live = true;
    const run = () => candles(symbol, size, LIMIT[size]).then((c) => live && setBars(c));
    setBars(null);
    void run();
    const again = setInterval(() => { if (!document.hidden) void run(); }, Math.max(5, size) * 1000);
    return () => { live = false; clearInterval(again); };
  }, [symbol, size]);
  useEffect(() => {
    let live = true;
    void Promise.all(instruments.map(async (i) => [i.symbol, await candles(i.symbol, 60, 420)] as const))
      .then((list) => live && setEvery(Object.fromEntries(list)));
    return () => { live = false; };
  }, [instruments]);

  const stats = useMemo(() => {
    if (!bars || bars.length < 3) return null;
    const close = bars.map((c) => c.close);
    const r = returns(close);
    let paid = 0;
    let volume = 0;
    const vwap = bars.map((c) => {
      paid += ((c.high + c.low + c.close) / 3) * c.volume;
      volume += c.volume;
      return volume ? paid / volume : c.close;
    });
    const sma = close.map((_, i) => (i >= 19 ? mean(close.slice(i - 19, i + 1)) : null));
    const rolling = close.map((_, i) => (i >= 20 ? stdev(r.slice(i - 20, i)) * Math.sqrt(perYear(size)) : null));
    const yearly = perYear(size);
    const turnover = bars.slice(1).map((c) => (c.close * c.volume) / 100); // rupees
    return {
      close, r, vwap, sma, rolling, yearly, turnover,
      acf: Array.from({ length: LAGS }, (_, k) => autocorrelation(r, k + 1)),
      hist: histogram(r, 24),
      roll: rollSpread(close),
    };
  }, [bars, size]);

  const { names, returns: all } = useMemo(() => aligned(every), [every]);
  const matrix = names.map((_, i) => names.map((__, j) => correlation(all[i], all[j])));
  const book = quote ? bookShape(quote.bids, quote.asks) : null;
  const flow = buckets(samples, 5);
  const lambda = flow.length > 8 ? regression(flow.map((b) => b.flow), flow.map((b) => b.move)) : null;
  const instrument = instruments.find((i) => i.symbol === symbol);
  const indexReturns = all[names.indexOf('NIFTY50')];
  const mine = all[names.indexOf(symbol)];

  /** Candles are drawn evenly, one after another: a pause in trading shows no empty stretch. */
  const at = (i: number) => (bars?.[i] ? clock(bars[i].time * 1000) : '');

  const measures: Measure[] = stats ? [
    { group: 'Price', name: 'Last price', value: quote ? inr(quote.last) : 'not yet', means: instrument?.source ? `Follows ${instrument.source}.` : 'Our own market: you can move it in the Lab.' },
    { group: 'Price', name: 'Above or below VWAP', value: pct(stats.close.at(-1)! / stats.vwap.at(-1)! - 1), means: 'VWAP is the average price paid per share. Big funds judge their traders by it: buying below VWAP is a good fill.' },
    { group: 'Returns', name: 'Volatility per year', value: pct(stdev(stats.r) * Math.sqrt(stats.yearly), 1), means: `From ${SIZES[size]} returns, scaled by the square root of time: risk grows with the square root, not in proportion.` },
    { group: 'Returns', name: 'Average return per candle', value: pct(mean(stats.r), 4), means: 'Usually tiny next to the volatility: that is why prices look random over short times.' },
    { group: 'Shape', name: 'Skewness', value: num(skewness(stats.r)), means: 'Below 0: falls are rarer but bigger than rises. Share prices usually lean that way.' },
    { group: 'Shape', name: 'Excess kurtosis', value: num(kurtosis(stats.r)), means: 'Above 0: fat tails. Big moves happen far more often than the bell curve promises.' },
    { group: 'Shape', name: 'Jarque-Bera', value: num(jarqueBera(stats.r), 1), means: 'Above 5.99: the returns are not normal, at 95% confidence. Models that assume normal returns underestimate crashes.' },
    { group: 'Memory', name: 'Autocorrelation, lag 1', value: num(stats.acf[0]), means: 'Below 0: moves tend to reverse, often the bounce between bid and ask. Above 0: they continue.' },
    { group: 'Memory', name: 'Variance ratio, 5 candles', value: num(varianceRatio(stats.r, 5)), means: '1 is a random walk. Above 1: trends (momentum traders win). Below 1: reversals (mean reversion wins).' },
    { group: 'Risk', name: 'Value at risk, 95%', value: pct(valueAtRisk(stats.r).var, 3), means: `The loss over ${SIZES[size]} that 19 of 20 candles stayed within.` },
    { group: 'Risk', name: 'Beta to NIFTY 50', value: mine && indexReturns && symbol !== 'NIFTY50' ? num(beta(mine, indexReturns)) : 'not yet', means: '1.5 = moves 1.5% when the index moves 1%. Above 1: more risk than the market.' },
    { group: 'Liquidity', name: 'Spread now', value: book ? `${inr(book.spread)}, ${bps(book.spreadBps)}` : 'not yet', means: 'What a round trip costs you at market prices. 1 bp = 0.01%. Large shares in India trade at 1 to 5 bp.' },
    { group: 'Liquidity', name: 'Roll spread estimate', value: stats.roll ? inr(stats.roll) : 'no bounce', means: 'The spread guessed from trade prices alone, the way researchers do when quotes are missing.' },
    { group: 'Liquidity', name: 'Amihud illiquidity', value: pct(amihud(stats.r, stats.turnover) * 1e7, 2), means: 'The average price move per ₹1 crore traded. Higher: thinner market, your orders move the price more.' },
    { group: 'Liquidity', name: "Kyle's lambda", value: lambda ? `${num(lambda.slope * 1e6, 2)} bp per 100 shares` : 'recording', means: 'How far the price moves per net share bought, from the flow recorded on this page. The cost of being noticed.' },
    { group: 'Book now', name: 'Order book imbalance', value: book ? num(book.imbalance) : 'not yet', means: '+1: only buyers waiting near the price, −1: only sellers. A strong short-term signal HFT firms trade on.' },
    { group: 'Book now', name: 'Microprice', value: book ? inr(book.microprice) : 'not yet', means: 'The middle price, leaned towards the thinner side. A better guess of the next price than the middle.' },
  ] : [];

  return (
    <div className="analytics-view">
      <div className="tools">
        <label>Market
          <select value={symbol} onChange={(e) => setSymbol(e.target.value)}>
            {instruments.map((i) => <option key={i.symbol} value={i.symbol}>{i.name ?? i.symbol}</option>)}
          </select>
        </label>
        <div className="switch" role="group" aria-label="Candle size">
          {(Object.keys(SIZES).map(Number) as Size[]).map((s) => <button key={s} aria-pressed={s === size} onClick={() => setSize(s)}>{SIZES[s]}</button>)}
        </div>
      </div>

      {!stats ? <p className="empty">{bars ? 'This market has hardly traded yet.' : 'Loading prices.'}</p> : (
        <>
          <section className="panel">
            <div className="head">
              <h2>Price, VWAP and the 20 candle average</h2>
              <Export name={`${symbol}-candles-${size}s`} rows={() => [['time', 'open', 'high', 'low', 'close', 'volume', 'vwap'],
                ...bars!.map((c, i) => [iso(c.time * 1000), rupees(c.open), rupees(c.high), rupees(c.low), rupees(c.close), c.volume, rupees(stats.vwap[i])])]} />
            </div>
            <LineChart label={`${symbol} price`} x={bars!.map((_, i) => i)} xFormat={at} format={(v) => inr(v)}
              series={[
                { name: 'Price', tone: 'ink', values: stats.close },
                { name: 'VWAP', tone: 'grey', dash: true, values: stats.vwap },
                { name: '20 candle average', tone: 'grey', values: stats.sma },
              ]} />
          </section>

          <div className="pair">
            <section className="panel">
              <h2>How returns are spread</h2>
              <p>Bars: what happened. Line: what a normal distribution with the same mean and volatility would expect. Look at the edges.</p>
              <BarChart label="Distribution of returns" values={stats.hist.map((h) => h.count)} expected={stats.hist.map((h) => h.normal)} expectedName="normal"
                labels={stats.hist.map((h) => `${pct(h.from, 3)} to ${pct(h.to, 3)}`)} format={(v) => v.toFixed(0)}
                ends={[pct(stats.hist[0].from, 2), pct(stats.hist.at(-1)!.to, 2)]} />
            </section>
            <section className="panel">
              <h2>Does a move predict the next one</h2>
              <p>Autocorrelation at lags 1 to {LAGS}. Bars beyond the dashed lines are unlikely to be chance.</p>
              <BarChart label="Autocorrelation" signed values={stats.acf} labels={stats.acf.map((_, k) => `Lag ${k + 1}`)} format={(v) => num(v)}
                guides={[{ value: 1.96 / Math.sqrt(stats.r.length), label: '95%' }, { value: -1.96 / Math.sqrt(stats.r.length), label: '' }]}
                ends={['1 candle', `${LAGS} candles`]} />
            </section>
          </div>

          <div className="pair">
            <section className="panel">
              <h2>Volatility as it changes</h2>
              <p>Over the last 20 candles, per year. Calm and wild spells cluster: that is volatility clustering, the reason for GARCH models.</p>
              <LineChart label="Rolling volatility" height={160} x={bars!.map((_, i) => i)} xFormat={at} format={(v) => pct(v, 0)} zero
                series={[{ name: 'Volatility', tone: 'ink', values: stats.rolling }]} />
            </section>
            <section className="panel">
              <h2>Shares waiting now</h2>
              <p>Added up from the best price outwards. A steep wall stops the price; a thin side lets it run.</p>
              <DepthChart label="Order book depth" bids={cumulative(quote?.bids ?? [])} asks={cumulative(quote?.asks ?? [])} format={(p) => inr(p)} />
            </section>
          </div>
        </>
      )}

      <section className="panel">
        <div className="head">
          <h2>Recorded while you watch <span>{samples.length ? `${samples.length} seconds` : 'starting'}</span></h2>
          <Export name={`${symbol}-recording`} rows={() => [['time', 'last', 'mid', 'spread_bps', 'microprice', 'imbalance', 'bid_depth', 'ask_depth', 'bought', 'sold'],
            ...samples.map((s) => [iso(s.at), rupees(s.last), rupees(s.mid), s.spreadBps, rupees(s.microprice), s.imbalance, s.wanted, s.offered, s.bought, s.sold])]} />
        </div>
        <p>The exchange only sends the latest book. This page writes down a sample every second, for 20 minutes, so you can see the spread and the flow change.</p>
        <div className="pair">
          <div>
            <h3>Spread, in basis points</h3>
            <LineChart label="Spread over time" height={140} x={samples.map((s) => s.at)} xFormat={clockSeconds} format={(v) => num(v, 1)} zero
              series={[{ name: 'Spread', tone: 'ink', values: samples.map((s) => s.spreadBps) }]} />
          </div>
          <div>
            <h3>Order book imbalance</h3>
            <LineChart label="Imbalance over time" height={140} x={samples.map((s) => s.at)} xFormat={clockSeconds} format={(v) => num(v)}
              series={[{ name: 'Imbalance', tone: 'ink', values: samples.map((s) => s.imbalance) }]} />
          </div>
          <div>
            <h3>Net shares bought per 5 seconds</h3>
            <BarChart label="Order flow" signed height={140} values={flow.map((b) => b.flow)} labels={flow.map((b) => clockSeconds(b.at))} format={(v) => num(v, 0)} />
          </div>
          <div>
            <h3>Price move against flow <span>{lambda ? `fit explains ${pct(lambda.r2, 0)}` : ''}</span></h3>
            <p className="note">
              {lambda ? `Every 100 net shares bought moved the price ${num(lambda.slope * 1e6, 2)} bp. That is Kyle's lambda: market makers widen the price when they fear informed traders.`
                : 'Needs about a minute of recording.'}
            </p>
          </div>
        </div>
      </section>

      <section className="panel">
        <div className="head">
          <h2>Which markets move together</h2>
          <Export name="correlations" rows={() => [['', ...names], ...names.map((n, i) => [n, ...matrix[i]])]} />
        </div>
        <p>Correlation of 1 minute returns over the last 7 hours. White: together, dark: opposite. Two markets near 1 are one bet, not two.</p>
        {names.length > 1 ? <Heatmap names={names} values={matrix} format={(v) => num(v)} label="Correlation of returns" />
          : <p className="empty">Loading every market.</p>}
      </section>

      <section className="panel">
        <h2>The numbers, and what they mean</h2>
        {stats ? <Measures name={`${symbol}-measures`} items={measures} /> : <p className="empty">Waiting for prices.</p>}
      </section>
    </div>
  );
}
