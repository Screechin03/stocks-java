import { useEffect, useMemo, useState } from 'react';
import { api, type Instrument, type Portfolio } from '../api';
import { BarChart, Export, LineChart, ScatterChart } from '../charts';
import { rupees } from '../csv';
import { useMarket } from '../market';
import { inr } from '../money';
import { covariance, fan, frontier, mean, mix, perYear, riskShares, sum } from '../quant';
import { aligned, candles } from './data';
import { clock, pct } from './format';

const PERIOD = 300; // 5-minute returns
const DAY_STEPS = 75; // one trading day of 6 h 15 min
const QUANTILES = [0.05, 0.25, 0.5, 0.75, 0.95];

/**
 * Markowitz on your own markets: the cloud of all fully invested mixes, where yours sits, how much each holding
 * adds to risk, and a Monte Carlo fan of a trading day ahead. Numbers come from the last 7 hours of 5-minute
 * returns, so they describe this simulated market, not a forecast.
 */
export function PortfolioView({ instruments }: { instruments: Instrument[] }) {
  const { quotes } = useMarket();
  const [prices, setPrices] = useState<Record<string, Awaited<ReturnType<typeof candles>>> | null>(null);
  const [mine, setMine] = useState<Portfolio | null>(null);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    Promise.all(instruments.map(async (i) => [i.symbol, await candles(i.symbol, PERIOD, 84)] as const))
      .then((all) => setPrices(Object.fromEntries(all)), () => setFailed(true));
    api.portfolio().then(setMine, () => setFailed(true));
  }, [instruments]);

  const model = useMemo(() => {
    if (!prices) return null;
    const { names, returns } = aligned(prices);
    if (names.length < 2 || returns[0].length < 10) return null;
    const year = perYear(PERIOD);
    const means = returns.map(mean);
    const cov = covariance(returns);
    const yearly = (m: { ret: number; risk: number }) => ({ ret: m.ret * year, risk: m.risk * Math.sqrt(year) });
    const cloud = frontier(means, cov, 1500).map((p) => ({ ...p, ...yearly(p) }));
    const least = cloud.reduce((a, b) => (b.risk < a.risk ? b : a));
    const best = cloud.reduce((a, b) => (b.ret / b.risk > a.ret / a.risk ? b : a));
    const singles = names.map((n, i) => ({ name: n, ...yearly({ ret: means[i], risk: Math.sqrt(cov[i][i]) }) }));
    return { names, means, cov, cloud, least, best, singles, year };
  }, [prices]);

  const holding = useMemo(() => {
    if (!model || !mine) return null;
    const value = (s: string) => (quotes[s]?.last ?? 0);
    const longs = model.names.map((n) => {
      const p = mine.positions.find((x) => x.symbol === n);
      const short = mine.shorts.find((x) => x.symbol === n);
      return ((p ? p.available + p.held : 0) - (short ? short.quantity : 0)) * value(n);
    });
    const cash = mine.cashAvailable + mine.cashHeld + mine.cashMargin;
    const total = cash + sum(longs);
    if (total <= 0) return null;
    const weights = longs.map((v) => v / total);
    const m = mix(weights, model.means, model.cov);
    return { weights, total, ret: m.ret * model.year, risk: m.risk * Math.sqrt(model.year), perPeriod: m, shares: riskShares(weights, model.cov), invested: sum(weights) };
  }, [model, mine, quotes]);

  const paths = useMemo(() => holding && holding.invested > 0.001
    ? fan(holding.total, holding.perPeriod.ret, holding.perPeriod.risk, DAY_STEPS, 2000, QUANTILES) : null, [holding]);

  if (failed) return <p className="empty">Your holdings or the prices could not be loaded. Reload the page to try again.</p>;
  if (!prices || !mine) return <p className="empty">Loading 7 hours of prices for every market.</p>;
  if (!model) return <p className="empty">Needs at least an hour of prices in two markets. Leave the exchange running and come back.</p>;

  const weightsOf = (w: number[]) => model.names.map((n, i) => `${n} ${pct(w[i], 0)}`).join(', ');
  return (
    <div className="analytics-view">
      <section className="panel">
        <div className="head">
          <h2>Risk against return</h2>
          <Export name="frontier" rows={() => [['risk_per_year', 'return_per_year', ...model.names], ...model.cloud.map((p) => [p.risk, p.ret, ...p.weights])]} />
        </div>
        <p>Every grey dot is one way to split your money between these markets. The upper left edge is the efficient frontier (Markowitz, 1952): no mix gives more return for that risk. Mixing lowers risk whenever markets do not move together.</p>
        <ScatterChart label="Efficient frontier" xName="risk a year" yName="return a year" xFormat={(v) => pct(v, 0)} yFormat={(v) => pct(v, 0)} height={320}
          dots={[
            ...model.cloud.map((p) => ({ x: p.risk, y: p.ret })),
            ...model.singles.map((s) => ({ x: s.risk, y: s.ret, tone: 'ink' as const, name: `Only ${s.name}` })),
            { x: model.least.risk, y: model.least.ret, tone: 'up' as const, label: 'Least risk' },
            { x: model.best.risk, y: model.best.ret, tone: 'down' as const, label: 'Best return per risk' },
            ...(holding && holding.invested > 0.001 ? [{ x: holding.risk, y: holding.ret, tone: 'yours' as const, label: 'Your mix' }] : []),
          ]} />
        <table className="mixes">
          <tbody>
            <tr><th scope="row">Least risk</th><td>{pct(model.least.risk, 0)} risk, {pct(model.least.ret, 0)} return</td><td>{weightsOf(model.least.weights)}</td></tr>
            <tr><th scope="row">Best return per risk</th><td>{pct(model.best.risk, 0)} risk, {pct(model.best.ret, 0)} return</td><td>{weightsOf(model.best.weights)}</td></tr>
            {holding && <tr><th scope="row">Yours</th><td>{pct(holding.risk, 0)} risk, {pct(holding.ret, 0)} return</td><td>{pct(1 - holding.invested, 0)} in cash. {weightsOf(holding.weights)}</td></tr>}
          </tbody>
        </table>
        <p className="note">Scaled to a trading year from 5-minute returns of the last 7 hours, in a market that moves much faster than a real one. Read the shape, not the size. Past returns are a poor guess of future ones; risk is a better one.</p>
      </section>

      <div className="pair">
        <section className="panel">
          <h2>Where your risk comes from</h2>
          <p>Each holding's share of your total risk. A small position that swings a lot, or moves with everything else, can carry most of it.</p>
          {holding && holding.invested > 0.001 ? (
            <BarChart label="Share of risk" values={holding.shares} labels={model.names.map((n, i) => `${n}, ${pct(holding.weights[i], 1)} of your money`)}
              format={(v) => pct(v, 0)} ends={[model.names[0], model.names[model.names.length - 1]]} />
          ) : <p className="empty">You hold only cash, so there is no risk to split. Buy two markets on Trade, then come back.</p>}
        </section>
        <section className="panel">
          <div className="head">
            <h2>A trading day ahead</h2>
            {paths && <Export name="monte-carlo" rows={() => [['step_minutes', ...QUANTILES.map((q) => `p${q * 100}`)], ...paths[0].map((_, s) => [s * 5, ...paths.map((p) => rupees(p[s]))])]} />}
          </div>
          <p>2,000 random futures of what you hold now (Monte Carlo), if returns keep the size and swings they had. Half the paths end between the solid grey lines, nine in ten between the dashed ones.</p>
          {paths ? (
            <>
              <LineChart label="Wealth fan" height={200} x={paths[0].map((_, s) => Date.now() + s * PERIOD * 1000)} xFormat={(t) => clock(t)} format={(v) => inr(Math.round(v))}
                series={[
                  { name: '5%', key: '5% and 95%', tone: 'grey', dash: true, values: paths[0] },
                  { name: '25%', key: '25% and 75%', tone: 'grey', values: paths[1] },
                  { name: 'Middle', tone: 'yours', values: paths[2] },
                  { name: '75%', key: '25% and 75%', tone: 'grey', values: paths[3] },
                  { name: '95%', key: '5% and 95%', tone: 'grey', dash: true, values: paths[4] },
                ]} />
              <p className="note">One day in twenty you would end below {inr(Math.round(paths[0][DAY_STEPS]))}: a loss of {inr(Math.round(holding!.total - paths[0][DAY_STEPS]))}. That is your one-day value at risk at 95%.</p>
            </>
          ) : <p className="empty">With only cash, every future is the same. Buy something to see the fan.</p>}
        </section>
      </div>
    </div>
  );
}
