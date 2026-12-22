import { useState, type PointerEvent } from 'react';

/** One column per second, the newest on the right. */
export function Columns({ values, unit, top }: { values: number[]; unit: string; top: number }) {
  const [at, setAt] = useState<number | null>(null);
  const point = (e: PointerEvent<HTMLDivElement>) => {
    const box = e.currentTarget.getBoundingClientRect();
    setAt(Math.max(0, Math.min(values.length - 1, Math.floor(((e.clientX - box.left) / box.width) * values.length))));
  };
  const ago = at === null ? 0 : values.length - at;
  return (
    <figure className="columns" role="img" aria-label={`The last minute: between ${Math.min(...values)} and ${Math.max(...values)} ${unit} per second`}>
      <div className="axis" aria-hidden="true"><span>{top}</span><span>0</span></div>
      <div className="plot" onPointerMove={point} onPointerLeave={() => setAt(null)} aria-hidden="true">
        {values.map((v, i) => (
          <i key={i} data-on={i === at} style={{ transform: `scaleY(${v / top})` }} />
        ))}
        {at !== null && (
          <p style={{ left: `${((at + 0.5) / values.length) * 100}%` }} data-side={at > values.length / 2 ? 'left' : 'right'}>
            {values[at]} {unit} <span>{ago} s ago</span>
          </p>
        )}
      </div>
      <div className="time" aria-hidden="true"><span>a minute ago</span><span>now</span></div>
    </figure>
  );
}
