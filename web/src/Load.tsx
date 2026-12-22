import { useState, type PointerEvent } from 'react';
import { ms, niceCeil } from './numbers';

export interface Step { rate: number; accepted: number; totalP50: number; totalP99: number; keepsUp: boolean }
export interface LoadTest { at: string; booksOk: boolean; steps: Step[] }

type Measure = 'totalP50' | 'totalP99';
const time = (milli: number) => ms(milli * 1000);

/** More orders, longer waits: the first version and today's in one picture. Filled = it keeps up, ring = orders pile up. */
export function Load({ now, first, today }: { now: LoadTest; first: LoadTest; today: number }) {
  const [measure, setMeasure] = useState<Measure>('totalP50');
  const [near, setNear] = useState<string | null>(null);
  const known = (steps: Step[]) => steps.filter((s) => s[measure] >= 0);
  const lines = [
    { name: 'First version', kind: 'first', steps: known(first.steps) },
    { name: 'Now', kind: 'now', steps: known(now.steps) },
  ];
  const all = lines.flatMap((l) => l.steps.map((s) => ({ ...s, ...l, key: `${l.kind}${s.rate}` })));
  const right = Math.ceil((Math.max(...all.map((s) => s.rate)) * 1.08) / 50) * 50;
  const top = niceCeil(Math.max(...all.map((s) => s[measure])));
  const x = (rate: number) => (rate / right) * 100;
  const y = (milli: number) => 100 - (milli / top) * 100;
  const shown = all.find((s) => s.key === near);

  const point = (e: PointerEvent<HTMLDivElement>) => {
    const box = e.currentTarget.getBoundingClientRect();
    const away = (s: (typeof all)[number]) =>
      Math.hypot((x(s.rate) / 100) * box.width - (e.clientX - box.left), (y(s[measure]) / 100) * box.height - (e.clientY - box.top));
    setNear(all.reduce((a, b) => (away(b) < away(a) ? b : a)).key);
  };

  return (
    <>
      <div className="tools">
        <p className="key"><span><i className="now" /> now</span> <span><i className="first" /> first version</span> <span><i className="ring" /> orders pile up</span></p>
        <div className="switch" role="group" aria-label="Which orders">
          <button aria-pressed={measure === 'totalP50'} onClick={() => setMeasure('totalP50')}>Typical order</button>
          <button aria-pressed={measure === 'totalP99'} onClick={() => setMeasure('totalP99')}>Slowest of 100</button>
        </div>
      </div>
      <figure className="curve" role="img" aria-label="Time per order against orders per second. The numbers are in the table below.">
        <div className="axis" aria-hidden="true"><span>{time(top)}</span><span>{time(top / 2)}</span><span>0</span></div>
        <div className="plot" aria-hidden="true" onPointerMove={point} onPointerLeave={() => setNear(null)}>
          <svg viewBox="0 0 100 100" preserveAspectRatio="none">
            {lines.map((l) => <polyline key={l.kind} className={l.kind} points={l.steps.map((s) => `${x(s.rate)},${y(s[measure])}`).join(' ')} />)}
          </svg>
          {today > 0 && <span className="today" style={{ left: `${x(today)}%` }}><em>right now, {Math.round(today)}</em></span>}
          {all.map((s) => (
            <i key={s.key} className={s.kind} data-piles={!s.keepsUp || undefined} data-on={s.key === near || undefined}
              style={{ left: `${x(s.rate)}%`, top: `${y(s[measure])}%` }} />
          ))}
          {shown && (
            <p style={{ left: `${x(shown.rate)}%`, top: `${y(shown[measure])}%` }} data-side={shown.rate > right / 2 ? 'left' : 'right'} data-low={y(shown[measure]) > 60 || undefined}>
              <b>{time(shown[measure])}</b> at {shown.rate} orders per second<br />
              <span>{shown.name}, {shown.keepsUp ? 'keeps up' : 'orders pile up'}</span>
            </p>
          )}
        </div>
        <div className="time" aria-hidden="true"><span>0</span><span>orders per second</span><span>{right}</span></div>
      </figure>
      <details>
        <summary>Show all numbers</summary>
        <table>
          <thead><tr><th>Orders per second</th><th>Half done within</th><th>99 of 100 within</th><th>Keeps up</th></tr></thead>
          <tbody>
            <Rows title="First version" steps={first.steps} />
            <Rows title="Now" steps={now.steps} />
          </tbody>
        </table>
      </details>
    </>
  );
}

function Rows({ title, steps }: { title: string; steps: Step[] }) {
  return (
    <>
      <tr className="group"><th colSpan={4} scope="colgroup">{title}</th></tr>
      {steps.map((s) => (
        <tr key={s.rate}>
          <th scope="row">{s.rate}</th>
          <td>{s.totalP50 < 0 ? 'No answer' : time(s.totalP50)}</td>
          <td>{s.totalP99 < 0 ? 'No answer' : time(s.totalP99)}</td>
          <td><span className={`chip ${s.keepsUp ? 'up' : 'down'}`}>{s.keepsUp ? 'Yes' : 'No'}</span></td>
        </tr>
      ))}
    </>
  );
}
