import { useState, type PointerEvent, type ReactNode } from 'react';
import { download, type Cell } from './csv';

/**
 * Small charts drawn with SVG and plain HTML labels, in the page's own inks: ink and grey for series, white and
 * graphite for up and down, amber only for what is yours. Every chart reads out its numbers under the pointer.
 */
export type Tone = 'ink' | 'grey' | 'yours' | 'up' | 'down';

/** One to three round values that span the numbers, for an axis that people can read. */
export function niceScale(low: number, high: number) {
  if (!Number.isFinite(low) || !Number.isFinite(high)) return { low: 0, high: 1 };
  if (low === high) {
    const pad = Math.abs(low) * 0.01 || 1;
    return { low: low - pad, high: high + pad };
  }
  const step = 10 ** Math.floor(Math.log10((high - low) / 2));
  const nice = [1, 2, 2.5, 5, 10].map((m) => m * step).find((s) => (high - low) / s <= 4) ?? step * 10;
  return { low: Math.floor(low / nice) * nice, high: Math.ceil(high / nice) * nice };
}

export interface Series { name: string; values: (number | null)[]; tone: Tone; dash?: boolean; area?: boolean; /** name in the legend when several lines share one (a band's two edges) */ key?: string }

interface LineProps {
  x: number[];
  series: Series[];
  format: (v: number) => string;
  xFormat: (x: number) => string;
  height?: number;
  /** keep 0 in view: for sizes and gains, so a small change doesn't look huge */
  zero?: boolean;
  /** horizontal guide lines, quieter than the data */
  guides?: { value: number; label: string }[];
  label: string;
  /** what to say while there are too few numbers */
  empty?: string;
}

/** Lines over time or over any x. A legend appears for two series or more. */
export function LineChart({ x, series, format, xFormat, height = 220, zero, guides = [], label, empty }: LineProps) {
  const [at, setAt] = useState<number | null>(null);
  const data = series.flatMap((s) => s.values.filter((v): v is number => v !== null && Number.isFinite(v)));
  if (x.length < 2 || data.length < 2) return <Empty height={height} label={label} text={empty} />;
  const all = data.concat(guides.map((g) => g.value), zero ? [0] : []);
  const { low, high } = niceScale(Math.min(...all), Math.max(...all));
  const x0 = x[0];
  const x1 = x.at(-1)!;
  const px = (v: number) => ((v - x0) / (x1 - x0 || 1)) * 100;
  const py = (v: number) => 100 - ((v - low) / (high - low)) * 100;
  const path = (values: (number | null)[]) => {
    let d = '';
    let pen = false;
    values.forEach((v, i) => {
      if (v === null || !Number.isFinite(v)) { pen = false; return; }
      d += `${pen ? 'L' : 'M'}${px(x[i]).toFixed(2)},${py(v).toFixed(2)}`;
      pen = true;
    });
    return d;
  };
  const point = (e: PointerEvent<HTMLDivElement>) => {
    const box = e.currentTarget.getBoundingClientRect();
    const want = x0 + ((e.clientX - box.left) / box.width) * (x1 - x0);
    let best = 0;
    x.forEach((v, i) => { if (Math.abs(v - want) < Math.abs(x[best] - want)) best = i; });
    setAt(best);
  };
  return (
    <figure className="chart" aria-label={label}>
      {series.length > 1 && <Legend items={[...new Map(series.map((s) => [s.key ?? s.name, { ...s, name: s.key ?? s.name }])).values()]} />}
      <div className="frame">
        <div className="axis" aria-hidden="true"><span>{format(high)}</span><span>{format((high + low) / 2)}</span><span>{format(low)}</span></div>
        <div className="plot" style={{ height }} onPointerMove={point} onPointerLeave={() => setAt(null)} aria-hidden="true">
          <svg viewBox="0 0 100 100" preserveAspectRatio="none">
            {low < 0 && high > 0 && <line className="zero" x1="0" x2="100" y1={py(0)} y2={py(0)} />}
            {guides.map((g) => <line key={g.label} className="guide" x1="0" x2="100" y1={py(g.value)} y2={py(g.value)} />)}
            {series.filter((s) => s.area).map((s) => (
              <path key={`a${s.name}`} className={`area ${s.tone}`} d={`${path(s.values)}L${px(x1)},${py(Math.max(low, 0))}L${px(x0)},${py(Math.max(low, 0))}Z`} />
            ))}
            {series.map((s) => <path key={s.name} className={`${s.tone}${s.dash ? ' dash' : ''}`} d={path(s.values)} />)}
            {at !== null && <line className="cross" x1={px(x[at])} x2={px(x[at])} y1="0" y2="100" />}
          </svg>
          {guides.map((g) => <em key={g.label} style={{ top: `${py(g.value)}%` }}>{g.label}</em>)}
          {at !== null && series.map((s) => s.values[at] !== null && Number.isFinite(s.values[at]) && (
            <i key={s.name} className={s.tone} style={{ left: `${px(x[at])}%`, top: `${py(s.values[at]!)}%` }} />
          ))}
          {at !== null && (
            <Tip left={px(x[at])}>
              <b>{xFormat(x[at])}</b>
              {series.map((s) => <span key={s.name}>{series.length > 1 && <>{s.name} </>}{s.values[at] === null || !Number.isFinite(s.values[at]) ? 'none' : format(s.values[at]!)}</span>)}
            </Tip>
          )}
        </div>
        <div className="time" aria-hidden="true"><span>{xFormat(x0)}</span><span>{xFormat(x1)}</span></div>
      </div>
    </figure>
  );
}

interface BarProps {
  labels: string[];
  values: number[];
  format: (v: number) => string;
  /** white above zero, graphite below: gains and losses, buyers and sellers */
  signed?: boolean;
  tone?: Tone;
  /** a quiet second value per bar, drawn as a line: what a model expects */
  expected?: number[];
  expectedName?: string;
  guides?: { value: number; label: string }[];
  height?: number;
  label: string;
  /** the words under the first and the last bar */
  ends?: [string, string];
}

export function BarChart({ labels, values, format, signed, tone = 'ink', expected, expectedName, guides = [], height = 180, label, ends }: BarProps) {
  const [at, setAt] = useState<number | null>(null);
  if (!values.length) return <Empty height={height} label={label} />;
  const all = [...values, ...(expected ?? []), ...guides.map((g) => g.value), 0];
  const { low, high } = niceScale(Math.min(...all), Math.max(...all));
  const py = (v: number) => 100 - ((v - low) / (high - low)) * 100;
  const width = 100 / Math.max(values.length, 8); // a few bars stay bars, not walls
  const offset = (100 - width * values.length) / 2;
  return (
    <figure className="chart" aria-label={label}>
      {expected && <Legend items={[{ name: 'measured', tone: signed ? 'up' : tone }, { name: expectedName ?? 'expected', tone: 'grey', dash: true }]} />}
      <div className="frame">
        <div className="axis" aria-hidden="true"><span>{format(high)}</span><span>{format((high + low) / 2)}</span><span>{format(low)}</span></div>
        <div className="plot bars" style={{ height }} aria-hidden="true" onPointerLeave={() => setAt(null)}
          onPointerMove={(e) => {
            const box = e.currentTarget.getBoundingClientRect();
            setAt(Math.max(0, Math.min(values.length - 1, Math.floor(((((e.clientX - box.left) / box.width) * 100) - offset) / width))));
          }}>
          {low < 0 && <b className="zero" style={{ top: `${py(0)}%` }} />}
          {guides.map((g) => <b key={g.label} className="guide" style={{ top: `${py(g.value)}%` }} />)}
          {values.map((v, i) => (
            <s key={i} className={signed ? (v >= 0 ? 'up' : 'down') : tone} data-on={i === at || undefined}
              style={{ left: `calc(${offset + i * width}% + 1px)`, width: `calc(${width}% - 2px)`, top: `${py(Math.max(v, 0))}%`, height: `${Math.abs(py(v) - py(0))}%` }} />
          ))}
          {expected && (
            <svg viewBox="0 0 100 100" preserveAspectRatio="none">
              <path className="grey dash" d={expected.map((v, i) => `${i ? 'L' : 'M'}${offset + (i + 0.5) * width},${py(v)}`).join('')} />
            </svg>
          )}
          {guides.map((g) => <em key={g.label} style={{ top: `${py(g.value)}%` }}>{g.label}</em>)}
          {at !== null && (
            <Tip left={offset + (at + 0.5) * width}>
              <b>{labels[at]}</b><span>{format(values[at])}</span>
              {expected && <span>{expectedName ?? 'expected'} {format(expected[at])}</span>}
            </Tip>
          )}
        </div>
        <div className="time" aria-hidden="true"><span>{ends?.[0] ?? labels[0]}</span><span>{ends?.[1] ?? labels.at(-1)}</span></div>
      </div>
    </figure>
  );
}

/** A square of numbers from -1 to 1: white for together, graphite for opposite, grey for unrelated. */
export function Heatmap({ names, values, format, label }: { names: string[]; values: number[][]; format: (v: number) => string; label: string }) {
  const shade = (v: number) => {
    if (!Number.isFinite(v)) return { background: 'var(--well)' };
    const t = Math.max(-1, Math.min(1, v));
    const grey = [180, 185, 179];
    const end = t > 0 ? [251, 251, 247] : [43, 46, 44];
    const mix = grey.map((g, i) => Math.round(g + (end[i] - g) * Math.abs(t)));
    return { background: `rgb(${mix.join(' ')})`, color: t < -0.45 ? 'var(--white)' : 'var(--ink)' };
  };
  return (
    <figure className="heat" aria-label={label}>
      <table>
        <thead><tr><th />{names.map((n) => <th key={n} scope="col">{n}</th>)}</tr></thead>
        <tbody>
          {names.map((row, i) => (
            <tr key={row}><th scope="row">{row}</th>{names.map((col, j) => <td key={col} style={shade(values[i][j])}>{Number.isFinite(values[i][j]) ? format(values[i][j]) : ''}</td>)}</tr>
          ))}
        </tbody>
      </table>
    </figure>
  );
}

/** Shares waiting, added up from the best price outwards: buyers on the left, sellers on the right. */
export function DepthChart({ bids, asks, format, label }: {
  bids: { price: number; quantity: number }[]; asks: { price: number; quantity: number }[]; format: (p: number) => string; label: string;
}) {
  const [at, setAt] = useState<{ side: string; price: number; quantity: number; left: number } | null>(null);
  if (!bids.length || !asks.length) return <Empty height={200} label={label} />;
  const lowest = bids.at(-1)!.price;
  const highest = asks.at(-1)!.price;
  const most = Math.max(bids.at(-1)!.quantity, asks.at(-1)!.quantity);
  const px = (p: number) => ((p - lowest) / (highest - lowest || 1)) * 100;
  const py = (q: number) => 100 - (q / most) * 100;
  // from the best price outwards: across to the next price, then up by the shares waiting there
  const steps = (side: typeof bids) => side.map((l, i) => `${i ? 'H' : 'M'}${px(l.price)}${i ? '' : ',100'}V${py(l.quantity)}`).join('');
  const all = [...bids.map((l) => ({ ...l, side: 'Buyers' })), ...asks.map((l) => ({ ...l, side: 'Sellers' }))];
  return (
    <figure className="chart" aria-label={label}>
      <Legend items={[{ name: 'buyers waiting', tone: 'up' }, { name: 'sellers waiting', tone: 'down' }]} />
      <div className="frame">
        <div className="axis" aria-hidden="true"><span>{most}</span><span>{Math.round(most / 2)}</span><span>0</span></div>
        <div className="plot" style={{ height: 200 }} aria-hidden="true" onPointerLeave={() => setAt(null)}
          onPointerMove={(e) => {
            const box = e.currentTarget.getBoundingClientRect();
            const price = lowest + ((e.clientX - box.left) / box.width) * (highest - lowest);
            const near = all.reduce((a, b) => (Math.abs(b.price - price) < Math.abs(a.price - price) ? b : a));
            setAt({ ...near, left: px(near.price) });
          }}>
          <svg viewBox="0 0 100 100" preserveAspectRatio="none">
            <path className="area up" d={`${steps(bids)}V100Z`} /><path className="ink" d={steps(bids)} />
            <path className="area down" d={`${steps(asks)}V100Z`} /><path className="ink" d={steps(asks)} />
          </svg>
          {at && <Tip left={at.left}><b>{format(at.price)}</b><span>{at.side}: {at.quantity} shares up to here</span></Tip>}
        </div>
        <div className="time" aria-hidden="true"><span>{format(lowest)}</span><span>{format((lowest + highest) / 2)}</span><span>{format(highest)}</span></div>
      </div>
    </figure>
  );
}

function Tip({ left, children }: { left: number; children: ReactNode }) {
  return <p className="tip" style={{ left: `${left}%` }} data-side={left > 55 ? 'left' : 'right'}>{children}</p>;
}

export function Legend({ items }: { items: { name: string; tone: Tone; dash?: boolean }[] }) {
  return (
    <p className="key legend">
      {items.map((s) => <span key={s.name}><i className={`${s.tone}${s.dash ? ' dash' : ''}`} /> {s.name}</span>)}
    </p>
  );
}

function Empty({ height, label, text }: { height: number; label: string; text?: string }) {
  return <p className="chart-empty" style={{ height }}>{text ?? `${label}: not enough numbers yet.`}</p>;
}

/** The button under every table and chart that has numbers worth keeping. */
export function Export({ name, rows, what = 'CSV' }: { name: string; rows: () => Cell[][]; what?: string }) {
  return <button type="button" className="quiet export" onClick={() => download(name, rows())}>Download {what}</button>;
}

/** A number, what it is, and what it tells you: the way this app explains every measure. */
export interface Measure { name: string; value: string; means: string; group?: string }

export function Measures({ items, name }: { items: Measure[]; name: string }) {
  let group = '';
  return (
    <div className="measures">
      <div className="scroll">
      <table>
        <thead><tr><th>Measure</th><th>Now</th><th>What it tells you</th></tr></thead>
        <tbody>
          {items.flatMap((m) => {
            const rows = [];
            if (m.group && m.group !== group) {
              group = m.group;
              rows.push(<tr key={`g${m.group}`} className="group"><th colSpan={3} scope="colgroup">{m.group}</th></tr>);
            }
            rows.push(<tr key={m.name}><th scope="row">{m.name}</th><td>{m.value}</td><td>{m.means}</td></tr>);
            return rows;
          })}
        </tbody>
      </table>
      </div>
      <Export name={name} rows={() => [['group', 'measure', 'value', 'meaning'], ...items.map((m) => [m.group ?? '', m.name, m.value, m.means])]} />
    </div>
  );
}

export interface Dot { x: number; y: number; tone?: Tone; label?: string; /** named in the tooltip only */ name?: string }

/** Points against two measures, e.g. risk and return. Marked points are drawn on top, larger, and named. */
export function ScatterChart({ dots, xFormat, yFormat, xName, yName, line, height = 260, label }: {
  dots: Dot[]; xFormat: (v: number) => string; yFormat: (v: number) => string; xName: string; yName: string;
  /** a straight line y = a + b x across the chart, e.g. a fitted regression */
  line?: { a: number; b: number; name: string };
  height?: number; label: string;
}) {
  const [at, setAt] = useState<Dot | null>(null);
  const finite = dots.filter((d) => Number.isFinite(d.x) && Number.isFinite(d.y));
  if (finite.length < 3) return <Empty height={height} label={label} />;
  const xs = niceScale(Math.min(...finite.map((d) => d.x)), Math.max(...finite.map((d) => d.x)));
  const ys = niceScale(Math.min(...finite.map((d) => d.y)), Math.max(...finite.map((d) => d.y)));
  const px = (v: number) => ((v - xs.low) / (xs.high - xs.low)) * 100;
  const py = (v: number) => 100 - ((v - ys.low) / (ys.high - ys.low)) * 100;
  const marked = finite.filter((d) => d.label);
  return (
    <figure className="chart" aria-label={label}>
      {(marked.length > 0 || line) && <Legend items={[...marked.map((d) => ({ name: d.label!, tone: d.tone ?? 'ink' })), ...(line ? [{ name: line.name, tone: 'grey' as Tone, dash: true }] : [])]} />}
      <div className="frame">
        <div className="axis" aria-hidden="true"><span>{yFormat(ys.high)}</span><span>{yName}</span><span>{yFormat(ys.low)}</span></div>
        <div className="plot scatter" style={{ height }} aria-hidden="true" onPointerLeave={() => setAt(null)}
          onPointerMove={(e) => {
            const box = e.currentTarget.getBoundingClientRect();
            const mx = ((e.clientX - box.left) / box.width) * 100;
            const my = ((e.clientY - box.top) / box.height) * 100;
            setAt(finite.reduce((a, b) => ((px(b.x) - mx) ** 2 + (py(b.y) - my) ** 2 < (px(a.x) - mx) ** 2 + (py(a.y) - my) ** 2 ? b : a)));
          }}>
          <svg viewBox="0 0 100 100" preserveAspectRatio="none">
            {ys.low < 0 && ys.high > 0 && <line className="zero" x1="0" x2="100" y1={py(0)} y2={py(0)} />}
            {xs.low < 0 && xs.high > 0 && <line className="zero" y1="0" y2="100" x1={px(0)} x2={px(0)} />}
            {line && <line className="grey dash" x1="0" x2="100" y1={py(line.a + line.b * xs.low)} y2={py(line.a + line.b * xs.high)} />}
          </svg>
          {finite.filter((d) => !d.label).map((d, i) => <b key={i} className={d.tone ?? 'grey'} style={{ left: `${px(d.x)}%`, top: `${py(d.y)}%` }} />)}
          {marked.map((d) => <b key={d.label} className={`mark ${d.tone ?? 'ink'}`} style={{ left: `${px(d.x)}%`, top: `${py(d.y)}%` }} />)}
          {at && <p className="tip" style={{ left: `${px(at.x)}%`, top: `calc(${py(at.y)}% + 8px)` }} data-side={px(at.x) > 55 ? 'left' : 'right'}>
            {(at.label ?? at.name) && <b>{at.label ?? at.name}</b>}<span>{xName} {xFormat(at.x)}</span><span>{yName} {yFormat(at.y)}</span>
          </p>}
        </div>
        <div className="time" aria-hidden="true"><span>{xFormat(xs.low)}</span><span>{xName}</span><span>{xFormat(xs.high)}</span></div>
      </div>
    </figure>
  );
}
