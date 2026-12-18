import { Canvas, useFrame, useThree, type ThreeEvent } from '@react-three/fiber';
import { useEffect, useLayoutEffect, useMemo, useRef, useState, type RefObject } from 'react';
import * as THREE from 'three';
import type { Fill } from './api';
import type { Candle, Level, Quote } from './market';
import { inr, inrShort, roundTo, type RestingOrder } from './money';

/**
 * The chart as a physical object. Straight on, it reads like a normal candle chart. Tilted, the third dimension
 * appears, and it always means "how much": candles are as deep as their volume, book levels as their quantity, and
 * your gain or loss is a slab as deep as your holding.
 *
 * World units: x = candles (newest at 0, older to the left), y = price, z = amount (away from you).
 */
const UP = '#2a55f5';
const DOWN = '#e24a1f';
const MINE = '#f4b41a';
const INK = '#1a2233';
const WALL = '#dfe5ec';

const HEIGHT = 19;        // world units for the visible price range
const VISIBLE = 26;       // world units from top to bottom of the canvas
const RIGHT = 12.5;       // room right of the newest candle: marker and order book
const BOOK_X = 5.2;
const KNOB_X = 2.4;
const FOV = 26;
const MAX_BARS = 110;
const MAX_LEVELS = 10;
const LINES = 9;
const MAX_TAGS = 12;
const DISTANCE = VISIBLE / 2 / Math.tan(THREE.MathUtils.degToRad(FOV / 2));

interface Props {
  bars: Candle[]; quote?: Quote; average: number | null; held: number; orders: RestingOrder[]; fills: Fill[]; frame: number;
  preview: number | null; target: number | null; limits: { min: number; max: number; tick: number };
  onPreview: (price: number) => void; onRelease: (price: number) => void;
}

/** Shared by everything in the scene and updated once per frame. Not React state: this changes 60 times a second. */
interface View {
  mid: number; span: number; last: number; width: number; visibleBars: number; dragging: boolean;
  yaw: number; pitch: number; wantYaw: number; wantPitch: number; ready: boolean;
  /** 0 = flat, 1 = tilted. Flat squeezes all depth away, otherwise perspective would shift prices off their lines. */
  deep: number;
  tags: Map<string, HTMLSpanElement>;
}
const yOf = (v: View, price: number) => ((price - v.mid) / v.span) * HEIGHT;
/** Labels are plain DOM on top of the canvas (crisp text, no second React root); the scene moves them every frame. */
function tag(v: View, camera: THREE.Camera, size: { width: number; height: number }, key: string,
             at: [number, number, number] | null, text?: string) {
  const el = v.tags.get(key);
  if (!el) return;
  el.style.visibility = at ? 'visible' : 'hidden';
  if (!at) return;
  point.set(...at).project(camera);
  el.style.transform = `translate(${((point.x + 1) / 2) * size.width}px, ${((1 - point.y) / 2) * size.height}px)`;
  if (text !== undefined && el.firstElementChild!.textContent !== text) el.firstElementChild!.textContent = text;
}
const point = new THREE.Vector3();
const matrix = new THREE.Matrix4();

/** The world x at which the horizontal line (y, z) crosses a given screen column. Keeps labels on screen at any tilt. */
function xAtPixel(camera: THREE.Camera, width: number, pixel: number, y: number, z: number) {
  const m = matrix.multiplyMatrices(camera.projectionMatrix, camera.matrixWorldInverse).elements;
  const t = (pixel / width) * 2 - 1;
  const b = m[4] * y + m[8] * z + m[12];
  const d = m[7] * y + m[11] * z + m[15];
  return (t * d - b) / (m[0] - t * m[3]);
}
const still = () => matchMedia('(prefers-reduced-motion: reduce)').matches;
const ease = (from: number, to: number, speed: number, dt: number) => (still() ? to : THREE.MathUtils.damp(from, to, speed, dt));

const START = { yaw: -0.42, pitch: 0.2 };

export function Stage(props: Props) {
  const view = useRef<View>({
    mid: 0, span: 1, last: 0, width: 40, visibleBars: 30, dragging: false,
    yaw: 0, pitch: 0, wantYaw: START.yaw, wantPitch: START.pitch, ready: false,
    deep: 0, tags: new Map(),
  });
  const [flat, setFlat] = useState(false);
  const data = useRef(props);
  useLayoutEffect(() => { data.current = props; });

  const hook = (key: string) => (el: HTMLSpanElement | null) => {
    if (el) view.current.tags.set(key, el);
    else view.current.tags.delete(key);
  };
  const shownOrders = props.orders.slice(0, MAX_TAGS);

  const turn = (toFlat: boolean) => {
    view.current.wantYaw = toFlat ? 0 : START.yaw;
    view.current.wantPitch = toFlat ? 0 : START.pitch;
    setFlat(toFlat);
  };

  return (
    <>
      <Canvas flat shadows="percentage" dpr={[1, 2]} camera={{ fov: FOV, position: [0, 0, DISTANCE], near: 1, far: 200 }}
        fallback={<p className="waiting">Your browser can’t show 3D here. Trading still works.</p>}>
        <color attach="background" args={[WALL]} />
        <Rig view={view} data={data} onTurn={() => setFlat(false)} />
        <Studio view={view} />
        <PriceLines view={view} />
        <Candles view={view} data={data} />
        <Book view={view} data={data} side="bids" color={UP} />
        <Book view={view} data={data} side="asks" color={DOWN} />
        <Holding view={view} data={data} average={props.average} held={props.held} />
        {shownOrders.map((o) => <OrderBar key={o.id} view={view} order={o} />)}
        <FillMarks view={view} data={data} />
        <Marker view={view} data={data} />
      </Canvas>
      <div className="tags" aria-hidden="true">
        {Array.from({ length: LINES }, (_, i) => <span key={i} ref={hook(`line${i}`)} className="tag plain"><i /></span>)}
        {props.average !== null && <span ref={hook('paid')} className="tag mine"><i /></span>}
        {shownOrders.map((o) => (
          <span key={o.id} ref={hook(`order${o.id}`)} className="tag mine"><i>{o.side === 'BUY' ? 'Buy' : 'Sell'} {o.remaining}</i></span>
        ))}
        <span ref={hook('price')} className="tag price"><i /></span>
      </div>
      {!flat && <p className="hint">Deeper blocks mean more shares</p>}
      <div className="angle" role="group" aria-label="Viewing angle">
        <button aria-pressed={flat} onClick={() => turn(true)}>Flat</button>
        <button aria-pressed={!flat} onClick={() => turn(false)}>Tilted</button>
      </div>
    </>
  );
}

type Shared = { view: RefObject<View>; data: RefObject<Props> };

/** Decides the visible price range and places the camera. Must come first: everything else reads its result. */
function Rig({ view, data, onTurn }: Shared & { onTurn: () => void }) {
  const { gl, camera, size } = useThree();

  useEffect(() => { // drag the background to look around
    const canvas = gl.domElement;
    let from: { x: number; y: number; yaw: number; pitch: number } | null = null;
    const down = (e: PointerEvent) => {
      from = { x: e.clientX, y: e.clientY, yaw: view.current.wantYaw, pitch: view.current.wantPitch };
    };
    const move = (e: PointerEvent) => {
      if (!from || view.current.dragging) return;
      const dx = e.clientX - from.x;
      const dy = e.clientY - from.y;
      if (Math.abs(dx) + Math.abs(dy) < 4) return;
      view.current.wantYaw = THREE.MathUtils.clamp(from.yaw - dx * 0.004, -1.05, 0.6);
      view.current.wantPitch = THREE.MathUtils.clamp(from.pitch + dy * 0.003, -0.15, 0.75);
      onTurn();
    };
    const up = () => { from = null; };
    canvas.addEventListener('pointerdown', down);
    addEventListener('pointermove', move);
    addEventListener('pointerup', up);
    addEventListener('pointercancel', up);
    return () => {
      canvas.removeEventListener('pointerdown', down);
      removeEventListener('pointermove', move);
      removeEventListener('pointerup', up);
      removeEventListener('pointercancel', up);
    };
  }, [gl, view, onTurn]);

  useFrame((_, delta) => {
    const v = view.current;
    const { bars, quote, average, preview, limits } = data.current;
    const dt = Math.min(delta, 0.1);
    const last = quote?.last || bars[bars.length - 1].close;

    v.width = VISIBLE * (size.width / size.height);
    v.visibleBars = Math.max(8, Math.min(MAX_BARS, Math.floor(v.width - RIGHT - 1.5)));

    if (v.dragging && preview !== null) {
      // Near the edge? Scroll the price axis along, so you can drag further than the screen.
      const y = yOf(v, preview) / (HEIGHT / 2);
      if (Math.abs(y) > 0.82 && preview > limits.min && preview < limits.max) v.mid += Math.sign(y) * v.span * (0.35 + (Math.abs(y) - 0.82) * 4) * dt;
    } else {
      let low = last;
      let high = last;
      for (const b of bars.slice(-v.visibleBars)) {
        low = Math.min(low, b.low);
        high = Math.max(high, b.high);
      }
      for (const p of [average, preview, data.current.target]) { // keep what matters in view, if it isn't too far
        if (p !== null && Math.abs(p - last) / last < 0.08) {
          low = Math.min(low, p);
          high = Math.max(high, p);
        }
      }
      const span = Math.max(last * 0.022, (high - low) * 1.25);
      const mid = (high + low) / 2;
      v.mid = v.ready ? ease(v.mid, mid, 4, dt) : mid;
      v.span = v.ready ? ease(v.span, span, 4, dt) : span;
    }
    v.last = v.ready ? ease(v.last, last, 14, dt) : last;
    v.ready = true;

    v.yaw = ease(v.yaw, v.wantYaw, 7, dt);
    v.pitch = ease(v.pitch, v.wantPitch, 7, dt);
    const centre = RIGHT - v.width / 2;
    const turned = Math.min(1, Math.abs(v.yaw) + Math.abs(v.pitch));
    const distance = DISTANCE * (1 + turned * 0.06);
    camera.position.set(
      centre + Math.sin(v.yaw) * Math.cos(v.pitch) * distance,
      Math.sin(v.pitch) * distance,
      Math.cos(v.yaw) * Math.cos(v.pitch) * distance,
    );
    camera.lookAt(centre, 0, 0);
    camera.updateMatrixWorld(); // labels are projected in this same frame
    v.deep = Math.min(1, turned / 0.35);
  });
  return null;
}

const wallZ = (v: View) => -0.6 - 7.4 * v.deep;

/** Light, and a back wall that shows nothing but shadows. */
function Studio({ view }: { view: RefObject<View> }) {
  const wall = useRef<THREE.Mesh>(null!);
  const shadow = useRef<THREE.ShadowMaterial>(null!);
  useFrame(() => {
    wall.current.position.z = wallZ(view.current);
    shadow.current.opacity = 0.15 * view.current.deep;
  });
  return (
    <>
      <ambientLight intensity={1.6} />
      <directionalLight position={[-12, 20, 44]} intensity={1.8} castShadow shadow-mapSize={[2048, 2048]} shadow-radius={5}
        shadow-camera-left={-50} shadow-camera-right={32} shadow-camera-top={24} shadow-camera-bottom={-24} shadow-camera-far={120} />
      <mesh ref={wall} position={[-30, 0, -8]} receiveShadow>
        <planeGeometry args={[400, 300]} />
        <shadowMaterial ref={shadow} color={INK} transparent />
      </mesh>
    </>
  );
}

const box = new THREE.BoxGeometry(1, 1, 1);
const dummy = new THREE.Object3D();

function put(mesh: THREE.InstancedMesh, i: number, x: number, y: number, z: number, w: number, h: number, d: number) {
  dummy.position.set(x, y, z);
  dummy.scale.set(w, h, d);
  dummy.updateMatrix();
  mesh.setMatrixAt(i, dummy.matrix);
}

/** One draw call for all bodies and one for all wicks, instead of hundreds of meshes. */
function Candles({ view, data }: Shared) {
  const bodies = useRef<THREE.InstancedMesh>(null!);
  const wicks = useRef<THREE.InstancedMesh>(null!);
  const colors = useMemo(() => ({ up: new THREE.Color(UP), down: new THREE.Color(DOWN) }), []);

  useFrame(() => {
    const v = view.current;
    const bars = data.current.bars.slice(-v.visibleBars);
    const most = bars.reduce((m, b) => Math.max(m, b.volume), 1);
    bars.forEach((b, i) => {
      const newest = i === bars.length - 1;
      const x = i - bars.length + 1;
      const close = newest ? v.last : b.close; // the newest candle glides instead of jumping
      const top = yOf(v, Math.max(b.open, close));
      const bottom = yOf(v, Math.min(b.open, close));
      const depth = 0.4 + 6 * v.deep * Math.sqrt(b.volume / most);
      const color = close >= b.open ? colors.up : colors.down;
      put(bodies.current, i, x, (top + bottom) / 2, -depth / 2, 0.68, Math.max(0.1, top - bottom), depth);
      const high = yOf(v, Math.max(b.high, close));
      const low = yOf(v, Math.min(b.low, close));
      put(wicks.current, i, x, (high + low) / 2, -0.25, 0.12, Math.max(0.1, high - low), 0.12);
      bodies.current.setColorAt(i, color);
      wicks.current.setColorAt(i, color);
    });
    for (const mesh of [bodies.current, wicks.current]) {
      mesh.count = bars.length;
      mesh.instanceMatrix.needsUpdate = true;
      if (mesh.instanceColor) mesh.instanceColor.needsUpdate = true;
    }
  });

  return (
    <>
      <instancedMesh ref={bodies} args={[box, undefined, MAX_BARS]} castShadow receiveShadow frustumCulled={false}>
        <meshStandardMaterial roughness={0.75} />
      </instancedMesh>
      <instancedMesh ref={wicks} args={[box, undefined, MAX_BARS]} frustumCulled={false}>
        <meshStandardMaterial roughness={0.75} />
      </instancedMesh>
    </>
  );
}

/** The order book: everyone who is waiting to buy (below the price) or to sell (above it). */
function Book({ view, data, side, color }: Shared & { side: 'bids' | 'asks'; color: string }) {
  const mesh = useRef<THREE.InstancedMesh>(null!);
  const sizes = useRef(new Float32Array(MAX_LEVELS));

  useFrame((_, dt) => {
    const v = view.current;
    const quote = data.current.quote;
    const levels: Level[] = quote?.[side].slice(0, MAX_LEVELS).filter((l) => Math.abs(yOf(v, l.price)) < HEIGHT / 2) ?? [];
    const most = Math.max(1, ...(quote ? [...quote.bids, ...quote.asks].map((l) => l.quantity) : []));
    const step = levels.length > 1 ? Math.abs(yOf(v, levels[0].price) - yOf(v, levels[1].price)) : 0.6;
    levels.forEach((l, i) => {
      sizes.current[i] = ease(sizes.current[i], l.quantity / most, 8, Math.min(dt, 0.1));
      const length = 0.4 + sizes.current[i] * (RIGHT - BOOK_X - 1.6);
      const depth = 0.4 + sizes.current[i] * 4 * v.deep;
      put(mesh.current, i, BOOK_X + length / 2, yOf(v, l.price), -depth / 2, length, Math.min(0.7, Math.max(0.12, step * 0.72)), depth);
    });
    mesh.current.count = levels.length;
    mesh.current.instanceMatrix.needsUpdate = true;
  });

  return (
    <instancedMesh ref={mesh} args={[box, undefined, MAX_LEVELS]} castShadow frustumCulled={false}>
      <meshStandardMaterial color={color} roughness={0.8} transparent opacity={0.55} />
    </instancedMesh>
  );
}

const STEPS = [5, 10, 25, 50, 100, 200, 250, 500, 1000, 2000, 2500, 5000, 10000, 20000, 25000, 50000];

function PriceLines({ view }: { view: RefObject<View> }) {
  const lines = useRef<(THREE.Mesh | null)[]>([]);

  useFrame(({ camera, size }) => {
    const v = view.current;
    const step = STEPS.find((s) => v.span / s <= LINES - 2) ?? 50000;
    const first = Math.ceil((v.mid - v.span / 2) / step) * step;
    const z = wallZ(v) + 0.05;
    for (let i = 0; i < LINES; i++) {
      const price = first + i * step;
      const shown = price <= v.mid + v.span / 2;
      const y = yOf(v, price);
      const line = lines.current[i];
      if (!line) continue;
      line.visible = shown;
      line.position.set(RIGHT - v.width / 2, y, z);
      line.scale.set(v.width * 2.2, 0.045, 0.02);
      tag(v, camera, size, `line${i}`, shown ? [xAtPixel(camera, size.width, 20, y, z), y, z] : null, step < 100 ? inr(price) : inrShort(price));
    }
  });

  return (
    <>
      {Array.from({ length: LINES }, (_, i) => (
        <mesh key={i} ref={(m) => { lines.current[i] = m; }} geometry={box}><meshBasicMaterial color="#bcc6d3" /></mesh>
      ))}
    </>
  );
}

/** Your average cost as a line, and the gain or loss since then as a slab. Its depth is how many shares you hold. */
function Holding({ view, data, average, held }: Shared & { average: number | null; held: number }) {
  const line = useRef<THREE.Mesh>(null!);
  const slab = useRef<THREE.Mesh>(null!);
  const material = useRef<THREE.MeshStandardMaterial>(null!);

  useFrame(({ camera, size }) => {
    if (average === null || !line.current) return;
    const v = view.current;
    const price = data.current.preview ?? v.last;
    const from = yOf(v, average);
    const to = yOf(v, price);
    const left = RIGHT - v.width - 2;
    const width = KNOB_X - left;
    const depth = THREE.MathUtils.clamp(Math.log10(held + 1) * 2.4, 0.8, 7.4) * v.deep + 0.05;
    line.current.position.set(left + width / 2, from, 0);
    line.current.scale.set(width, 0.11, 0.11);
    tag(v, camera, size, 'paid', Math.abs(from) < VISIBLE / 2 - 0.5 ? [xAtPixel(camera, size.width, 165, from, 0), from, 0] : null,
      `You paid ${inr(average)}`);
    slab.current.position.set(left + width / 2, (from + to) / 2, wallZ(v) + 0.1 + depth / 2);
    slab.current.scale.set(width, Math.max(0.02, Math.abs(to - from)), depth);
    material.current.color.set(price >= average ? UP : DOWN);
    material.current.opacity = v.dragging ? 0.26 : 0.13;
  });

  if (average === null) return null;
  return (
    <>
      <mesh ref={line} geometry={box}><meshStandardMaterial color={MINE} roughness={0.6} /></mesh>
      <mesh ref={slab} geometry={box}>
        <meshStandardMaterial ref={material} transparent depthWrite={false} roughness={1} />
      </mesh>
    </>
  );
}

function OrderBar({ view, order }: { view: RefObject<View>; order: RestingOrder }) {
  const ref = useRef<THREE.Group>(null!);
  useFrame(({ camera, size }) => {
    const v = view.current;
    const y = yOf(v, order.price);
    const inside = Math.abs(y) < VISIBLE / 2 - 0.7;
    ref.current.visible = inside;
    ref.current.position.y = y;
    tag(v, camera, size, `order${order.id}`, inside ? [RIGHT - 3.4, y, 0.8] : null);
  });
  return (
    <group ref={ref}>
      <mesh geometry={box} position={[BOOK_X + 2.4, 0, 0.4]} scale={[5.6, 0.2, 0.5]} castShadow>
        <meshStandardMaterial color={MINE} roughness={0.6} />
      </mesh>
    </group>
  );
}

/** A marigold bead on the candle where each of your trades happened. */
function FillMarks({ view, data }: Shared) {
  const mesh = useRef<THREE.InstancedMesh>(null!);
  const bead = useMemo(() => new THREE.SphereGeometry(0.42, 20, 16), []);
  useFrame(() => {
    const v = view.current;
    const { fills, bars, frame } = data.current;
    let n = 0;
    for (const f of fills.slice(0, 30)) {
      const time = Math.floor(Date.parse(f.at) / 1000 / frame) * frame;
      const back = bars.length - 1 - bars.findLastIndex((b) => b.time <= time);
      if (back >= v.visibleBars || Math.abs(yOf(v, f.pricePaise)) > VISIBLE / 2) continue;
      put(mesh.current, n++, -back, yOf(v, f.pricePaise), 0.45, 1, 1, 1);
    }
    mesh.current.count = n;
    mesh.current.instanceMatrix.needsUpdate = true;
  });
  return (
    <instancedMesh ref={mesh} args={[bead, undefined, 30]} castShadow frustumCulled={false}>
      <meshStandardMaterial color={MINE} roughness={0.45} />
    </instancedMesh>
  );
}

/** The thing you grab. */
function Marker({ view, data }: Shared) {
  const knob = useRef<THREE.Group>(null!);
  const real = useRef<THREE.Mesh>(null!);
  const goal = useRef<THREE.Mesh>(null!);
  const [hover, setHover] = useState(false);
  const [held, setHeld] = useState(false);
  const { camera, gl } = useThree();

  useEffect(() => {
    gl.domElement.style.cursor = held ? 'grabbing' : hover ? 'grab' : '';
  }, [gl, hover, held]);

  useFrame(({ size }, dt) => {
    const v = view.current;
    const { preview, target } = data.current;
    const price = preview ?? v.last;
    const left = RIGHT - v.width - 2;
    knob.current.position.y = yOf(v, price);
    knob.current.scale.setScalar(ease(knob.current.scale.x, held ? 1.18 : hover ? 1.08 : 1, 14, dt));
    real.current.position.set((left + BOOK_X) / 2, yOf(v, v.last), 0.1);
    real.current.scale.set(BOOK_X - left, 0.07, 0.07);
    goal.current.visible = target !== null && preview === null;
    if (target !== null) goal.current.position.y = yOf(v, target);
    tag(v, camera, size, 'price', [KNOB_X, yOf(v, price) + 1.15, 0.6], inr(preview ?? (data.current.quote?.last || v.last)));
  });

  /** Where does the line through the pointer cross the front plane of the chart (z = 0)? Works at every tilt. */
  const priceAt = (x: number, y: number) => {
    const rect = gl.domElement.getBoundingClientRect();
    const ray = new THREE.Raycaster();
    ray.setFromCamera(new THREE.Vector2(((x - rect.left) / rect.width) * 2 - 1, 1 - ((y - rect.top) / rect.height) * 2), camera);
    const hit = ray.ray.intersectPlane(new THREE.Plane(new THREE.Vector3(0, 0, 1), 0), new THREE.Vector3());
    const { limits } = data.current;
    const v = view.current;
    const price = v.mid + ((hit?.y ?? 0) / HEIGHT) * v.span;
    return THREE.MathUtils.clamp(roundTo(price, limits.tick), limits.min, limits.max);
  };

  const grab = (e: ThreeEvent<PointerEvent>) => {
    e.stopPropagation();
    const v = view.current;
    v.dragging = true;
    setHeld(true);
    const offset = (data.current.preview ?? v.last) - priceAt(e.clientX, e.clientY); // don't jump to the pointer
    const tick = data.current.limits.tick;
    let pointer = { x: e.clientX, y: e.clientY };
    let moved = false;
    const at = () => {
      const { min, max } = data.current.limits;
      return THREE.MathUtils.clamp(roundTo(priceAt(pointer.x, pointer.y) + offset, tick), min, max);
    };
    const move = (m: PointerEvent) => {
      pointer = { x: m.clientX, y: m.clientY };
      moved = true;
      data.current.onPreview(at());
    };
    const scroll = setInterval(() => { if (moved) data.current.onPreview(at()); }, 50); // the axis may scroll under a still pointer
    const end = (u: PointerEvent) => {
      clearInterval(scroll);
      removeEventListener('pointermove', move);
      removeEventListener('pointerup', end);
      removeEventListener('pointercancel', end);
      if (moved && u.type === 'pointerup') data.current.onRelease(at());
      v.dragging = false;
      setHeld(false);
    };
    addEventListener('pointermove', move);
    addEventListener('pointerup', end);
    addEventListener('pointercancel', end);
  };

  return (
    <>
      <mesh ref={real} geometry={box}><meshBasicMaterial color={INK} /></mesh>
      <mesh ref={goal} position={[KNOB_X, 0, 0.5]} rotation={[0, 0, 0]}>
        <torusGeometry args={[1.05, 0.1, 12, 40]} />
        <meshStandardMaterial color={INK} />
      </mesh>
      <group ref={knob} position={[KNOB_X, 0, 0.6]}>
        <mesh castShadow rotation={[Math.PI / 2, 0, 0]}>
          <cylinderGeometry args={[0.85, 0.85, 1.1, 40]} />
          <meshStandardMaterial color={INK} roughness={0.5} />
        </mesh>
        {[0.2, -0.2].map((y) => (
          <mesh key={y} position={[0, y, 0.56]} geometry={box} scale={[0.8, 0.1, 0.06]}><meshBasicMaterial color={WALL} /></mesh>
        ))}
        <mesh visible={false} onPointerDown={grab} onPointerOver={() => setHover(true)} onPointerOut={() => setHover(false)}>
          <boxGeometry args={[4, 3.4, 2]} />
        </mesh>
      </group>
    </>
  );
}
