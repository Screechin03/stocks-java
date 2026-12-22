import { useMemo, useState, type PointerEvent } from 'react';
import type { Course, Round } from './api';
import { inr, inrShort } from './money';

const W = 1000;
const H = 260;
const PRICE = 130;

const day = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short', year: 'numeric' });
const minute = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short', hour: 'numeric', minute: '2-digit' });

const scale = (values: number[][], height: number) => {
  let low = Infinity;
  let high = -Infinity;
  for (const list of values) for (const v of list) { low = Math.min(low, v); high = Math.max(high, v); }
  const room = (high - low) * 0.06 || 1;
  return (v: number) => height - ((v - low + room) / (high - low + 2 * room)) * height;
};

/** What became of the money, and below it the price. Amber on the price line = the time you owned shares. */
export function CourseChart({ course, rounds, daily, split }: { course: Course; rounds: Round[]; daily: boolean; split: number }) {
  const [at, setAt] = useState<number | null>(null);
  const n = course.time.length;
  const x = (i: number) => (i / (n - 1)) * W;
  const date = daily ? day : minute;

  const draw = useMemo(() => {
    const line = (list: number[], y: (v: number) => number, from = 0, to = list.length - 1) => {
      let d = '';
      for (let i = from; i <= to; i++) d += `${i === from ? 'M' : 'L'}${((i / (n - 1)) * W).toFixed(1)} ${y(list[i]).toFixed(1)}`;
      return d;
    };
    const money = scale([course.worth, course.held], H);
    const price = scale([course.price], PRICE);
    const index = new Map(course.time.map((t, i) => [t, i]));
    const owned = rounds.map((r) => line(course.price, price, index.get(r.boughtAt) ?? 0, r.soldAt === null ? n - 1 : index.get(r.soldAt) ?? n - 1)).join('');
    return { money, worth: line(course.worth, money), held: line(course.held, money), price: line(course.price, price), owned };
  }, [course, rounds, n]);

  const point = (e: PointerEvent<HTMLElement>) => {
    const r = e.currentTarget.getBoundingClientRect();
    setAt(Math.max(0, Math.min(n - 1, Math.round(((e.clientX - r.left) / r.width) * (n - 1)))));
  };
  const i = at ?? n - 1;
  const splitAt = course.time.findIndex((t) => t >= split);
  return (
    <figure className="course">
      <dl aria-live="off">
        <div><dt>{at === null ? 'At the end' : date.format(course.time[i] * 1000)}</dt><dd>price {inr(course.price[i])}</dd></div>
        <div className="mine"><dt>Your rule</dt><dd>{inrShort(course.worth[i])}</dd></div>
        <div className="held"><dt>Just holding</dt><dd>{inrShort(course.held[i])}</dd></div>
      </dl>
      <div className="plots" onPointerMove={point} onPointerLeave={() => setAt(null)}>
        <svg viewBox={`0 0 ${W} ${H}`} preserveAspectRatio="none" role="img"
          aria-label={`Your rule ends at ${inrShort(course.worth[n - 1])}, just holding at ${inrShort(course.held[n - 1])}`}>
          <line className="start" x1="0" x2={W} y1={draw.money(course.worth[0])} y2={draw.money(course.worth[0])} />
          <path className="held" d={draw.held} />
          <path className="casing" d={draw.worth} />
          <path className="mine" d={draw.worth} />
        </svg>
        <svg viewBox={`0 0 ${W} ${PRICE}`} preserveAspectRatio="none" aria-hidden="true">
          <path className="price" d={draw.price} />
          <path className="casing" d={draw.owned} />
          <path className="mine" d={draw.owned} />
        </svg>
        <i className="split" style={{ left: `${(x(splitAt) / W) * 100}%` }}><span>second part</span></i>
        {at !== null && <i className="cross" style={{ left: `${(x(at) / W) * 100}%` }} />}
      </div>
      <div className="time" aria-hidden="true"><span>{date.format(course.time[0] * 1000)}</span><span>{date.format(course.time[n - 1] * 1000)}</span></div>
      <p className="key"><span><i className="yours" /> price while you owned shares</span> <span><i className="down" /> price while you didn’t</span></p>
    </figure>
  );
}
