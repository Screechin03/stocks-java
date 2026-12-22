import { Canvas, useFrame, useThree } from '@react-three/fiber';
import { Suspense, useEffect, useLayoutEffect, useRef, useState, type RefObject } from 'react';
import * as THREE from 'three';
import { RoundedBoxGeometry } from 'three/addons/geometries/RoundedBoxGeometry.js';
import type { BookFrame, Film } from '../api';
import { inr } from '../money';
import { FRAMES, priceOf } from '../past';
import { commit, setBlock, useBlocks } from './blocks';
import { onBoard, rayAt } from './drag';
import { Slab, useStudio } from './table';
import { awake, glide, listen, newTurn, orbit, speedOf, type Turn } from './turn';
import { COLOR, ease, tag } from './view';

interface Props {
  film: Film | null;
  /** where you are, in pictures: 2.5 = between the third and the fourth */
  t: number;
  /** the book at exactly this moment */
  now: BookFrame | null;
  clock: string;
  ends: [string, string];
  onMove: (t: number) => void;
}

const FOV = 26;
const WIDTH = 30;  // all prices
const ROW = 0.4;   // one picture
const DEPTH = FRAMES * ROW;
const TALL = 6.5;
const EDGE = 1.2;
const COLUMNS = 46;
const REACH = 1.1; // how close to the bar counts as on it

interface Scene { tags: Map<string, HTMLElement>; heights: Float32Array; turn: Turn; hover: number | null; holding: boolean }

/** The first picture is far away, the newest right in front of you. */
const rowY = (t: number) => DEPTH / 2 - (t + 0.5) * ROW;

/**
 * The order book as a landscape of time. Across: prices. Towards you: time. Height: shares waiting. The amber bar is the
 * moment in your hand; everything after it sinks into the board, because it hasn't happened yet.
 */
export function Past(props: Props) {
  const scene = useRef<Scene>(null!);
  scene.current ??= { tags: new Map(), heights: new Float32Array(FRAMES * COLUMNS), turn: newTurn(-0.42, 0.66), hover: null, holding: false };
  const data = useRef(props);
  useLayoutEffect(() => { data.current = props; });
  const [hover, setHover] = useState<number | null>(null);
  const { film, now } = props;
  const hook = (key: string) => (el: HTMLElement | null) => {
    if (el) scene.current.tags.set(key, el);
    else scene.current.tags.delete(key);
  };
  const size = hover !== null && now ? now.sizes[hover] : 0;
  return (
    <div className="scene">
      <Canvas shadows="percentage" dpr={[1, 2]} frameloop="demand" camera={{ fov: FOV, near: 1, far: 300 }}
        onCreated={({ gl }) => { gl.toneMapping = THREE.NeutralToneMapping; }}
        fallback={<p className="waiting">This browser can’t show 3D. The slider and the list below work without it.</p>}>
        <Suspense fallback={null}>
          <Rows scene={scene} data={data} props={props} onHover={setHover} />
        </Suspense>
      </Canvas>
      <div className="tags" aria-hidden="true">
        {film && film.layout.columns > 1 && [0, 1, 2].map((i) => (
          <span key={i} ref={hook(`p${i}`)} className="tag time"><i>{inr(priceOf(film.layout, Math.round((i / 2) * (film.layout.columns - 1))))}</i></span>
        ))}
        {props.ends.map((text, i) => <span key={`t${i}`} ref={hook(`t${i}`)} className="tag time"><i>{film && text}</i></span>)}
        <span ref={hook('now')} className="tag moment"><i>{props.clock}</i></span>
        <span ref={hook('hover')} className="tag price"><div>{size !== 0 && film && (
          <><b>{Math.abs(size)}</b><span>{size > 0 ? 'wanted' : 'for sale'} at {inr(priceOf(film.layout, hover!))}</span></>
        )}</div></span>
      </div>
    </div>
  );
}

const box = new THREE.Box3();
const spot = new THREE.Vector3();

function Rows({ scene, data, props, onHover }: { scene: RefObject<Scene>; data: RefObject<Props>; props: Props; onHover: (column: number | null) => void }) {
  const { gl, camera, invalidate } = useThree();
  const max = FRAMES * COLUMNS;
  const up = useBlocks(max, { color: COLOR.up, roughness: 0.42, clearcoat: 0.3, clearcoatRoughness: 0.4 }, 2);
  const down = useBlocks(max, { color: COLOR.down, roughness: 0.4, clearcoat: 0.35, clearcoatRoughness: 0.35 }, 2);
  const yours = useBlocks(FRAMES * 24, { color: COLOR.yours, roughness: 0.3, clearcoat: 0.6, clearcoatRoughness: 0.25 }, 2);
  const bar = useRef<THREE.Mesh>(null!);
  const most = useRef(1);
  useStudio();
  useEffect(() => { invalidate(); }, [props, invalidate]);

  useEffect(() => { // the amber bar moves time, the rest of the board turns, a click goes to that moment
    const canvas = gl.domElement;
    const s = scene.current;
    const hit = new THREE.Vector3();
    const rowAt = (e: PointerEvent) => {
      const at = onBoard(canvas, camera, e.clientX, e.clientY, hit);
      return at && { row: (DEPTH / 2 - at.y) / ROW - 0.5, on: Math.abs(at.x) < WIDTH / 2 + EDGE && Math.abs(at.y) < DEPTH / 2 + EDGE + REACH };
    };
    const onBar = (e: PointerEvent) => {
      const at = data.current.film && rowAt(e);
      return !!at && at.on && Math.abs(at.row - (data.current.t + 1.3)) * ROW < (e.pointerType === 'touch' ? 1.6 : 1) * REACH;
    };
    const go = (t: number) => data.current.onMove(THREE.MathUtils.clamp(t, 0, FRAMES - 1));
    const point = (column: number | null) => {
      if (column === s.hover) return;
      s.hover = column;
      onHover(column);
    };
    let bar: { id: number; offset: number } | null = null; // where on the bar your hand is
    const down = (e: PointerEvent) => {
      if (!e.isPrimary || e.button !== 0 || !onBar(e)) return;
      bar = { id: e.pointerId, offset: data.current.t - rowAt(e)!.row };
      s.holding = true;
      point(null);
      canvas.style.cursor = 'grabbing';
      invalidate();
    };
    const move = (e: PointerEvent) => {
      if (bar?.id !== e.pointerId) return;
      const at = rowAt(e);
      if (at) go(at.row + bar.offset);
    };
    const end = (e: PointerEvent) => {
      if (bar?.id !== e.pointerId) return;
      bar = null;
      s.holding = false;
      canvas.style.cursor = '';
      invalidate();
    };
    const hold = (e: TouchEvent) => { if (bar) e.preventDefault(); }; // a finger on the bar must not scroll the page
    canvas.addEventListener('pointerdown', down);
    canvas.addEventListener('touchstart', hold, { passive: false });
    addEventListener('pointermove', move);
    addEventListener('pointerup', end);
    addEventListener('pointercancel', end);
    const stop = listen(canvas, s.turn, {
      yaw: [-1.2, 1.2], pitch: [0.3, 1.3],
      speed: () => speedOf(canvas, FOV, camera.position.length(), WIDTH / 2),
      busy: () => !!bar,
      onHover: (e) => {
        if (bar) return;
        const over = onBar(e);
        point(over ? null : under(s, data.current, rayAt(canvas, camera, e.clientX, e.clientY)));
        canvas.style.cursor = over ? 'ns-resize' : '';
      },
      onLeave: () => point(null),
      onClick: (e) => {
        const at = data.current.film && rowAt(e);
        if (at && at.on) go(at.row);
      },
      changed: invalidate,
    });
    return () => {
      stop();
      canvas.removeEventListener('pointerdown', down);
      canvas.removeEventListener('touchstart', hold);
      removeEventListener('pointermove', move);
      removeEventListener('pointerup', end);
      removeEventListener('pointercancel', end);
    };
  }, [gl, camera, scene, data, onHover, invalidate]);

  const counted = useRef<Film | null>(null);
  useFrame(({ size }, slept) => {
    const s = scene.current;
    const delta = awake(slept);
    const { film, t, now } = data.current;
    if (film && counted.current !== film) {
      counted.current = film;
      most.current = Math.max(1, ...film.frames.flatMap((f) => f.sizes.map(Math.abs)));
    }
    const columns = film?.layout.columns ?? 0;
    const cell = WIDTH / Math.max(columns, 12);
    const x = (column: number) => (column - (columns - 1) / 2) * cell;
    const tall = (q: number) => TALL * Math.sqrt(Math.min(1, Math.abs(q) / most.current));
    const last = Math.floor(t + 1e-6);
    let moving = glide(s.turn, delta);
    let ups = 0;
    let downs = 0;
    let mines = 0;
    for (let row = 0; row < FRAMES; row++) {
      const frame = row === last && now ? now : film?.frames[row];
      for (let c = 0; c < COLUMNS; c++) {
        const i = row * COLUMNS + c;
        const q = frame?.sizes[c] ?? 0;
        const want = row <= last && q ? tall(q) : 0;
        const next = ease(s.heights[i], want, 11, delta);
        if (Math.abs(next - want) < 0.01) s.heights[i] = want;
        else { s.heights[i] = next; moving = true; }
        if (s.heights[i] < 0.03 || c >= columns) continue;
        const side = q > 0 || (q === 0 && (film?.frames[row]?.sizes[c] ?? 0) >= 0);
        setBlock(side ? up : down, side ? ups++ : downs++, x(c), rowY(row), cell * 0.86, ROW * 0.9, s.heights[i]);
      }
      if (row > last || !film || !frame) continue;
      for (const m of frame.mine) { // a little wider than the column it is part of, so you always see it
        const c = m.quantity > 0 ? Math.floor((m.price - film.layout.first) / film.layout.step) : Math.ceil((m.price - film.layout.first) / film.layout.step);
        if (c < 0 || c >= columns || mines >= FRAMES * 24) continue;
        setBlock(yours, mines++, x(c), rowY(row), cell, ROW * 0.98, Math.max(0.7, tall(m.quantity) * 0.6));
      }
    }
    commit(up, ups);
    commit(down, downs);
    commit(yours, mines);

    const barY = rowY(t) - ROW / 2 - 0.32;
    bar.current.position.set(0, barY, s.holding ? 0.34 : 0.24);
    bar.current.visible = !!film;

    const aspect = size.width / size.height;
    const distance = 78 * Math.max(1, 1.5 / aspect);
    orbit(camera, s.turn, distance, [0, 0, 0.8], [WIDTH / 2 + EDGE, DEPTH / 2 + EDGE]);

    const put = (key: string, at: [number, number, number] | null, room = 0) => tag(s, camera, size, key, at, undefined, room);
    const side = s.turn.yaw < 0 ? 1 : -1; // the far side: the near one has the prices
    for (let i = 0; i < 3; i++) put(`p${i}`, columns > 1 ? [x(Math.round((i / 2) * (columns - 1))), -DEPTH / 2 - EDGE - 1.6, -1.2] : null, 38);
    put('t0', [-side * (WIDTH / 2 + EDGE + 2), DEPTH / 2 - 0.4, 0], 30);
    put('t1', [-side * (WIDTH / 2 + EDGE + 2), -DEPTH / 2 + 2, 0], 30);
    put('now', film ? [side * (WIDTH / 2 + EDGE), barY, 0.3] : null, 50);
    put('hover', s.hover !== null && now?.sizes[s.hover] ? [x(s.hover), rowY(last), s.heights[last * COLUMNS + s.hover] + 0.4] : null, 80);
    if (moving) invalidate();
  });

  function under(s: Scene, p: Props, ray: THREE.Ray) {
    if (!p.film || !p.now) return null;
    const columns = p.film.layout.columns;
    const cell = WIDTH / Math.max(columns, 12);
    const row = Math.floor(p.t + 1e-6);
    const y = rowY(row);
    let nearest = Infinity;
    let found: number | null = null;
    for (let c = 0; c < columns; c++) {
      const h = s.heights[row * COLUMNS + c];
      if (h < 0.05) continue;
      const cx = (c - (columns - 1) / 2) * cell;
      box.min.set(cx - cell / 2, y - ROW, 0);
      box.max.set(cx + cell / 2, y + ROW, h);
      if (!ray.intersectBox(box, spot)) continue;
      const d = spot.distanceToSquared(ray.origin);
      if (d < nearest) { nearest = d; found = c; }
    }
    return found;
  }

  return (
    <>
      <directionalLight position={[-22, -18, 34]} intensity={2.3} castShadow shadow-mapSize={[2048, 2048]} shadow-radius={4} shadow-bias={-0.0004}
        shadow-normalBias={0.03} shadow-camera-left={-26} shadow-camera-right={26} shadow-camera-top={26} shadow-camera-bottom={-26} shadow-camera-far={90} />
      <Slab width={WIDTH + 2 * EDGE} depth={DEPTH + 2 * EDGE} />
      <primitive object={up} />
      <primitive object={down} />
      <primitive object={yours} />
      <Bar mesh={bar} />
    </>
  );
}

const barShape = new RoundedBoxGeometry(WIDTH + 2 * EDGE + 0.5, 0.5, 0.5, 4, 0.22);

function Bar({ mesh }: { mesh: RefObject<THREE.Mesh> }) {
  return (
    <mesh ref={mesh} geometry={barShape} castShadow>
      <meshPhysicalMaterial color={COLOR.yours} roughness={0.3} clearcoat={0.6} clearcoatRoughness={0.25} />
    </mesh>
  );
}
