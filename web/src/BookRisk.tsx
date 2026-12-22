import type { OptionBoard, OptionPosition } from './api';
import { Export } from './charts';
import { locate } from './contracts';
import { inr, signed } from './money';
import { blackScholes, sum } from './quant';

const YEAR = 365 * 24 * 3600 * 1000;
const MOVES = [-0.05, -0.02, 0, 0.02, 0.05];
const FEARS = [1, 1.5, 2];

interface Leg { contract: string; kind: 'CALL' | 'PUT'; strike: number; expiry: number; quantity: number; vol: number }

/**
 * Your options as one book, the way a risk desk sees it. Values come from Black-Scholes with each option's own
 * volatility (sticky strike), so every number here is consistent with every other: Greeks by small bumps, the
 * stress table by full repricing, which also catches what Greeks miss for big moves.
 */
export function BookRisk({ board, positions, example, now }: {
  board: OptionBoard; positions: OptionPosition[]; example: { contract: string; units: number } | null; now: Date;
}) {
  const open = positions.filter((p) => p.state === 'OPEN' && p.quantity > 0);
  const real = open.length > 0;
  const chosen = real ? open.map((p) => ({ contract: p.contract, quantity: p.quantity })) : example ? [{ contract: example.contract, quantity: example.units }] : [];
  const legs: Leg[] = chosen.flatMap(({ contract, quantity }) => {
    const at = locate(board, contract);
    if (!at) return [];
    const kind = contract.endsWith('-C') ? 'CALL' as const : 'PUT' as const;
    const q = (kind === 'CALL' ? board.calls : board.puts)[at.y][at.x];
    return [{ contract, kind, strike: board.strikes[at.x], expiry: Date.parse(board.expiries[at.y].at), quantity, vol: q.vol }];
  });
  if (!legs.length) return null;

  /** The whole book's value, in paise, if the index were `spot`, fear `fear` times today's and `later` ms had passed. */
  const value = (spot: number, fear = 1, later = 0) => sum(legs.map((l) =>
    l.quantity * blackScholes(l.kind, spot, l.strike, Math.max(0, (l.expiry - now.getTime() - later) / YEAR), board.rate, l.vol * fear)));
  const s = board.spotPaise;
  const point = 100; // one index point, in paise
  const v0 = value(s);
  const delta = (value(s + point) - value(s - point)) / 2;
  const gamma = value(s + point) - 2 * v0 + value(s - point);
  const hour = Math.min(3_600_000, Math.min(...legs.map((l) => l.expiry - now.getTime())) / 2);
  const thetaHour = hour > 0 ? ((value(s, 1, hour) - v0) * 3_600_000) / hour : 0;
  const vega = (value(s, 1 + 0.01 / Math.max(...legs.map((l) => l.vol))) - v0); // about one volatility point
  const stress = FEARS.map((f) => MOVES.map((m) => value(s * (1 + m), f) - v0));

  return (
    <div className="panel book">
      <div className="head">
        <h2>{real ? 'Your options as one book' : 'If you bought these'} <span>{real ? `${legs.length} open` : `${example?.units} units of the chosen option`}</span></h2>
        <Export name="option-stress" rows={() => [['fear', ...MOVES.map((m) => `index ${m * 100}%`)], ...FEARS.map((f, i) => [`${f}x`, ...stress[i].map((v) => (v / 100).toFixed(2))])]} />
      </div>
      <p>A risk desk adds every position into a few numbers, then asks what happens in a bad hour. Worth now: {inr(v0)}.</p>
      <dl className="greeks-book">
        <div><dt>Delta</dt><dd>{signed(delta, inr)}</dd><p>per index point. Like holding {Math.round(delta / point)} units of the index.</p></div>
        <div><dt>Gamma</dt><dd>{signed(gamma, inr)}</dd><p>how delta changes per point. Positive: moves either way help you.</p></div>
        <div><dt>Theta</dt><dd>{signed(thetaHour, inr)}</dd><p>per hour, if nothing moves. Time is what option buyers pay for.</p></div>
        <div><dt>Vega</dt><dd>{signed(vega, inr)}</dd><p>per volatility point. Fear makes this grow.</p></div>
      </dl>
      <h3>Stress test <span>gain or loss at once</span></h3>
      <div className="scroll">
        <table>
          <thead><tr><th>Fear</th>{MOVES.map((m) => <th key={m}>Index {m > 0 ? '+' : m < 0 ? '\u2212' : ''}{Math.abs(m * 100)}%</th>)}</tr></thead>
          <tbody>
            {FEARS.map((f, i) => (
              <tr key={f}>
                <th scope="row">{f === 1 ? 'As now' : `${f} times`}</th>
                {stress[i].map((v, j) => <td key={j} className={Math.abs(v) >= Math.abs(v0) * 0.5 && v < 0 ? 'bad' : undefined}>{signed(Math.round(v), inr)}</td>)}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <p className="note">Fear multiplies every option's volatility, as the economy's fear dial does in the Lab. Losses of half the book or more are shaded and bold: they are what margin calls are made of.</p>
    </div>
  );
}
