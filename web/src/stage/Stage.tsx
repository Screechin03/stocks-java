import { Canvas } from '@react-three/fiber';
import { Suspense, useEffect, useLayoutEffect, useRef, useState, type KeyboardEvent } from 'react';
import * as THREE from 'three';
import { inr, roundTo } from '../money';
import { Board, Grooves, Rig } from './Board';
import { Book, Candles } from './Market';
import { AverageWire, Reading } from './Reading';
import { Slider } from './Slider';
import { Stops } from './Stops';
import { LINES, MAX_ORDERS, TILT, TIMES, newView, type StageProps, type View } from './view';
import { Beads, Cost, Peg, SpiritLevel } from './Yours';

const MAX_STOPS = 4;
const clock = new Intl.DateTimeFormat('en-IN', { hour: 'numeric', minute: '2-digit', second: '2-digit' });
const count = new Intl.NumberFormat('en-IN');

/**
 * The chart as an object on a table. Seen straight on ("flat") it reads like any candle chart. Tilted, the third
 * dimension appears and always means the same: how many shares.
 */
export function Stage(props: StageProps) {
  const view = useRef<View>(null!);
  view.current ??= newView();
  const data = useRef(props);
  useLayoutEffect(() => { data.current = props; });

  useEffect(() => {
    if (view.current.turning) return; // your hand decides, not the button
    view.current.wantYaw = props.flat ? 0 : TILT.yaw;
    view.current.wantPitch = props.flat ? 0 : TILT.pitch;
  }, [props.flat]);

  const hook = (key: string) => (el: HTMLElement | null) => {
    if (el) view.current.tags.set(key, el);
    else view.current.tags.delete(key);
  };
  const shared = { view, data };
  const orders = props.orders.slice(0, MAX_ORDERS);
  const { preview, target, limits, quote } = props;
  const [reading, setReading] = useState<number | null>(null);
  const read = reading === null ? undefined : props.bars.findLast((b) => b.time === reading);
  const stops = props.stops.slice(0, MAX_STOPS);
  const value = preview ?? target ?? quote?.last ?? limits.min;

  /** The same control without dragging: arrows move it, Enter lets go, Escape puts it back. */
  const onKey = (e: KeyboardEvent) => {
    const step = { ArrowUp: 0.001, ArrowRight: 0.001, ArrowDown: -0.001, ArrowLeft: -0.001, PageUp: 0.01, PageDown: -0.01 }[e.key];
    if (step) props.onPreview(THREE.MathUtils.clamp(roundTo(value * (1 + step), limits.tick), limits.min, limits.max));
    else if (e.key === 'Enter' && preview !== null) props.onRelease(preview);
    else if (e.key === 'Escape') props.onPreview(null);
    else return;
    e.preventDefault();
  };

  return (
    <div className="scene">
      <Canvas shadows="percentage" dpr={[1, 2]} camera={{ fov: 30, near: 1, far: 260 }}
        onCreated={({ gl }) => { gl.toneMapping = THREE.NeutralToneMapping; }}
        fallback={<p className="waiting">This browser can’t show 3D. Buying and selling still works.</p>}>
        <Suspense fallback={null}>
        <Rig {...shared} />
        <Board {...shared} />
        <Grooves {...shared} />
        <Candles {...shared} />
        <Book {...shared} side="bids" />
        <Book {...shared} side="asks" />
        {props.average !== null && <Cost {...shared} average={props.average} />}
        {orders.map((o) => <Peg key={o.id} view={view} order={o} />)}
        <Beads {...shared} />
        <SpiritLevel {...shared} />
        {props.wire && <AverageWire {...shared} />}
        {stops.map((s) => <Stops key={s.id} {...shared} stop={s} />)}
        <Reading {...shared} onRead={setReading} />
        <Slider {...shared} />
        </Suspense>
      </Canvas>
      <div className="tags">
        <div aria-hidden="true">
          {Array.from({ length: LINES }, (_, i) => <span key={i} ref={hook(`line${i}`)} className="tag cut"><i data-text /></span>)}
          {Array.from({ length: TIMES }, (_, i) => <span key={i} ref={hook(`time${i}`)} className="tag time"><i data-text /></span>)}
          {props.average !== null && <span ref={hook('paid')} className="tag yours"><i data-text /></span>}
          {orders.map((o) => (
            <span key={o.id} ref={hook(`order${o.id}`)} className="tag yours side"><i>{o.side === 'BUY' ? 'Buy' : 'Sell'} {o.remaining}</i></span>
          ))}
        </div>
        <div aria-hidden="true">
          {stops.flatMap((s) => (['lower', 'upper'] as const).filter((side) => s[side] !== null).map((side) => (
            <span key={`${s.id}${side}`} ref={hook(`stop${s.id}${side}`)} className={`tag ${s.forced ? 'alarm' : 'yours'} side`}><i data-text /></span>
          )))}
        </div>
        <div ref={hook('reading')} className="tag reading" aria-hidden="true">
          {read && (
            <dl>
              <dt>{clock.format(read.time * 1000)}</dt><dd>{count.format(read.volume)} shares</dd>
              <dt>First</dt><dd>{inr(read.open)}</dd>
              <dt>Highest</dt><dd>{inr(read.high)}</dd>
              <dt>Lowest</dt><dd>{inr(read.low)}</dd>
              <dt>Last</dt><dd>{inr(read.close)}</dd>
            </dl>
          )}
        </div>
        <span ref={hook('level')} className="tag level"><i data-text /></span>
        <div ref={hook('price')} className="tag price" role="slider" tabIndex={0} aria-label="Move the price" aria-orientation="vertical"
          aria-valuemin={limits.min / 100} aria-valuemax={limits.max / 100} aria-valuenow={value / 100}
          aria-valuetext={`${inr(value)}. ${props.status}`} onKeyDown={onKey}>
          <div><b data-text />{props.status && <span>{props.status}</span>}</div>
        </div>
      </div>
    </div>
  );
}
