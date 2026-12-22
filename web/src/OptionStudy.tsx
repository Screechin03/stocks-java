import type { OptionBoard, OptionPosition } from './api';
import { BookRisk } from './BookRisk';
import { Export, LineChart } from './charts';
import { iso, rupees } from './csv';
import { inr, signed } from './money';

const YEAR = 365 * 24 * 3600 * 1000; // as the options service counts time

/**
 * The same board, read the way an options desk reads it: what the chosen option pays at the end, how volatility
 * changes with the strike (the smile), and the chain of one expiry with put-call parity checked line by line.
 */
export function OptionStudy({ board, contract, expiry, units, now, positions }: {
  board: OptionBoard; contract: string | null; expiry: number; units: number; now: Date; positions: OptionPosition[];
}) {
  const grid = contract?.endsWith('-P') ? board.puts : board.calls;
  const chosen = contract ? grid[expiry]?.find((q) => q.contract === contract) : undefined;
  const k = chosen ? grid[expiry].indexOf(chosen) : -1;
  const strike = board.strikes[k];
  const call = contract?.endsWith('-C');
  const premium = chosen?.ask ?? 0;
  const levels = Array.from({ length: 41 }, (_, i) => Math.round(board.strikes[0] + ((board.strikes.at(-1)! - board.strikes[0]) * i) / 40));
  const payoff = levels.map((s) => (Math.max(0, call ? s - strike : strike - s) - premium) * units);
  const breakEven = call ? strike + premium : strike - premium;
  const years = Math.max(0, (Date.parse(board.expiries[expiry].at) - now.getTime()) / YEAR);
  const discount = Math.exp(-board.rate * years);
  const shown = board.expiries.slice(0, 3);
  const name = (i: number) => `ends ${new Date(board.expiries[i].at).toLocaleString('en-IN', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit', hour12: false })}`;

  return (
    <section className="study">
      <div className="panel">
        <h2>What it pays at the end <span>{units} units</span></h2>
        {chosen ? (
          <>
            <p>Bought at {inr(premium)} a unit. It makes money beyond {inr(breakEven)}: the strike {call ? 'plus' : 'minus'} what you paid. The most you can lose is the price.</p>
            <LineChart label="Payoff at expiry" height={180} x={levels} xFormat={(v) => inr(v)} format={(v) => signed(v, inr)} zero
              series={[{ name: 'Profit at the end', tone: 'ink', values: payoff }]} />
          </>
        ) : <p className="empty">Choose an option on the board.</p>}
      </div>
      <div className="panel">
        <h2>The volatility smile</h2>
        <p>The volatility each strike is priced with. Far below the index it is higher: people pay extra for crash protection. A flat line would be Black and Scholes' world.</p>
        <LineChart label="Volatility by strike" height={180} x={board.strikes} xFormat={(v) => inr(v)} format={(v) => `${(v * 100).toFixed(1)}%`}
          series={shown.map((_, i) => ({ name: name(i), tone: i === 0 ? 'ink' as const : 'grey' as const, dash: i === 2, values: board.calls[i].map((q) => q.vol) }))} />
      </div>
      <BookRisk board={board} positions={positions} example={contract ? { contract, units } : null} now={now} />
      <div className="panel chain">
        <div className="head">
          <h2>The chain, {name(expiry)}</h2>
          <Export name="option-board" rows={() => [['expiry', 'strike_rupees', 'kind', 'bid', 'ask', 'mid', 'vol', 'delta', 'gamma', 'theta_per_day', 'vega_per_point'],
            ...board.expiries.flatMap((e, y) => board.strikes.flatMap((s, x) => (['CALL', 'PUT'] as const).map((kind) => {
              const q = (kind === 'CALL' ? board.calls : board.puts)[y][x];
              return [iso(e.at), rupees(s), kind, rupees(q.bid), rupees(q.ask), rupees(q.mid), q.vol, q.greeks.delta, q.greeks.gamma, q.greeks.thetaPerDay, q.greeks.vegaPerPoint];
            })))]} />
        </div>
        <p>
          Put-call parity: a call minus a put at the same strike must equal the index minus the strike's present value, S minus K times e to the
          minus rT. If it did not, buying one side and selling the other would be free money. Here r is {(board.rate * 100).toFixed(2)}%.
        </p>
        <div className="scroll">
          <table>
            <thead><tr><th>Strike</th><th>Call bid</th><th>Call ask</th><th>Call delta</th><th>Put bid</th><th>Put ask</th><th>Put delta</th><th>Volatility</th><th>Call minus put</th><th>Parity says</th></tr></thead>
            <tbody>
              {board.strikes.map((s, x) => {
                const c = board.calls[expiry][x];
                const p = board.puts[expiry][x];
                return (
                  <tr key={s} data-on={x === k || undefined}>
                    <th scope="row">{inr(s)}</th>
                    <td>{inr(c.bid)}</td><td>{inr(c.ask)}</td><td>{c.greeks.delta.toFixed(2)}</td>
                    <td>{inr(p.bid)}</td><td>{inr(p.ask)}</td><td>{p.greeks.delta.toFixed(2)}</td>
                    <td>{(c.vol * 100).toFixed(1)}%</td>
                    <td>{signed(c.mid - p.mid, inr)}</td><td>{signed(Math.round(board.spotPaise - s * discount), inr)}</td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      </div>
    </section>
  );
}
