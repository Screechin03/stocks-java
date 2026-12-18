import { useFrame, useThree } from '@react-three/fiber';
import { useEffect, useMemo, useRef } from 'react';
import { usePart } from './parts';
import * as THREE from 'three';
import { RoomEnvironment } from 'three/addons/environments/RoomEnvironment.js';
import { RoundedBoxGeometry } from 'three/addons/geometries/RoundedBoxGeometry.js';
import { inr, inrShort } from '../money';
import { BOARD, COLOR, HEIGHT, LINES, TIMES, VISIBLE, ease, leftEdge, tag, xAtPixel, yOf, type Shared } from './view';

const FOV = 30;
const DISTANCE = VISIBLE / 2 / Math.tan(THREE.MathUtils.degToRad(FOV / 2));
const LOOK_Y = (BOARD.top + BOARD.bottom) / 2;

/** Decides the visible prices and places the camera. Rendered first: everything else reads its result. */
export function Rig({ view, data }: Shared) {
  const { gl, camera, size, scene } = useThree();

  useEffect(() => { // soft studio light for reflections, generated in code
    const pmrem = new THREE.PMREMGenerator(gl);
    const studio = pmrem.fromScene(new RoomEnvironment(), 0.04);
    scene.environment = studio.texture;
    scene.environmentIntensity = 0.5;
    return () => { scene.environment = null; studio.dispose(); pmrem.dispose(); };
  }, [gl, scene]);

  useEffect(() => { // drag the board to look around it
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
      if (data.current.flat) data.current.onTilt();
      view.current.wantYaw = THREE.MathUtils.clamp(from.yaw - dx * 0.004, -0.75, 0.95);
      view.current.wantPitch = THREE.MathUtils.clamp(from.pitch + dy * 0.003, -0.1, 0.8);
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
  }, [gl, view, data]);

  useFrame((_, delta) => {
    const v = view.current;
    const { bars, quote, average, preview, target, limits, follows } = data.current;
    const dt = Math.min(delta, 0.1);
    const last = quote?.last || bars[bars.length - 1].close;

    v.width = VISIBLE * (size.width / size.height);
    const narrow = v.width < 32; // phone: slimmer candles and a shorter order book
    v.right = narrow ? 9.6 : 13.2;
    v.left = boardLeft(v.width, v.right, size.width, data.current.inset);
    v.bookX = narrow ? 4.5 : 5.2;
    v.sliderX = narrow ? 2.3 : 2.7;
    v.pitchX = narrow ? 0.62 : 1;
    v.visibleBars = Math.max(6, Math.min(MAX_VISIBLE, Math.floor(Math.min(v.width - v.right - 3 + (narrow ? 2 : 8) * v.deep, -v.left - 4) / v.pitchX)));
    const shown = bars.slice(-v.visibleBars);
    v.mostVolume = shown.reduce((m, b) => Math.max(m, b.volume), 1);

    if (v.dragging && v.held !== null) {
      // Near the edge the price axis scrolls along, so you can drag further than the board.
      const axis = v.zoom ?? v;
      const y = ((v.held - axis.mid) / axis.span) * 2;
      const edge = v.zoom ? 0.97 : 0.9;
      if (Math.abs(y) > edge && v.held > limits.min && v.held < limits.max) {
        axis.mid += Math.sign(y) * axis.span * (0.12 + (Math.abs(y) - edge) * 1.6) * dt;
      }
      if (v.zoom) {
        v.mid = ease(v.mid, v.zoom.mid, 8, dt);
        v.span = ease(v.span, v.zoom.span, 8, dt);
      }
    } else {
      let low = last;
      let high = last;
      for (const b of shown) {
        low = Math.min(low, b.low);
        high = Math.max(high, b.high);
      }
      for (const p of [average, preview, target]) { // keep what matters in view, if it isn't too far
        if (p !== null && Math.abs(p - last) / last < (follows && p === average ? 0.005 : 0.08)) {
          low = Math.min(low, p);
          high = Math.max(high, p);
        }
      }
      const span = Math.max(last * (follows ? 0.0025 : 0.022), (high - low) * 1.22);
      const mid = (high + low) / 2;
      v.mid = v.ready ? ease(v.mid, mid, 4, dt) : mid;
      v.span = v.ready ? ease(v.span, span, 4, dt) : span;
    }
    v.last = v.ready ? ease(v.last, last, 14, dt) : last;
    v.ready = true;

    v.yaw = ease(v.yaw, v.wantYaw, 6, dt);
    v.pitch = ease(v.pitch, v.wantPitch, 6, dt);
    const turned = Math.abs(v.yaw) + Math.abs(v.pitch);
    v.deep = Math.min(1, turned / 0.4);
    const centre = v.right - v.width / 2;
    const distance = DISTANCE * (1 + Math.min(1, turned) * (!data.current.inset ? 0.16 : size.width > 1150 ? 0.24 : 0.34));
    camera.position.set(
      centre + Math.sin(v.yaw) * Math.cos(v.pitch) * distance,
      LOOK_Y + Math.sin(v.pitch) * distance,
      Math.cos(v.yaw) * Math.cos(v.pitch) * distance,
    );
    camera.lookAt(centre, LOOK_Y, 0);
    camera.updateMatrixWorld(); // labels are projected in this same frame
  });
  return null;
}
const MAX_VISIBLE = 120;

/** Endless to the left, unless the page needs that space (the login form): then the board is a whole, finite object. */
const boardLeft = (width: number, right: number, pixels: number, inset = 0) =>
  !inset || pixels < 430 ? -130 : pixels > 1150 ? right - width + (inset / pixels) * width : -10.6;

/** The slab everything stands on, its light, and the table below it. */
export function Board({ view, data }: Shared) {
  const slab = useRef<THREE.Mesh>(null!);
  const table = useRef<THREE.Mesh>(null!);
  const bolts = useRef<(THREE.Mesh | null)[]>([]);
  const bolt = usePart('bolt', 'bolt');
  const socket = usePart('bolt', 'socket');
  const size = useThree((s) => s.size);
  const width = VISIBLE * (size.width / size.height);
  const right = width < 32 ? 9.6 : 13.2;
  const left = boardLeft(width, right, size.width, data.current.inset);
  const length = right - EDGE - left;
  const shape = useMemo(() => new RoundedBoxGeometry(length, BOARD.top - BOARD.bottom, BOARD.thick, 5, 0.55), [length]);
  useEffect(() => () => shape.dispose(), [shape]);
  useFrame(() => {
    const v = view.current;
    slab.current.position.x = (v.left + v.right - EDGE) / 2;
    bolts.current.forEach((b, i) => b?.position.set(i < 2 ? v.right - EDGE - 1.05 : v.left + 1.05, i % 2 ? BOARD.top - 1 : BOARD.bottom + 1, 0.1));
  });
  return (
    <>
      <directionalLight position={[-16, 24, 30]} intensity={2.3} castShadow shadow-mapSize={[4096, 4096]} shadow-radius={4} shadow-bias={-0.0004}
        shadow-normalBias={0.03} shadow-camera-left={-62} shadow-camera-right={30} shadow-camera-top={26} shadow-camera-bottom={-26} shadow-camera-far={120} />
      <mesh ref={slab} geometry={shape} position={[0, LOOK_Y, -BOARD.thick / 2]} castShadow receiveShadow>
        <meshPhysicalMaterial color={COLOR.board} roughness={0.68} clearcoat={0.15} clearcoatRoughness={0.6} />
      </mesh>
      <mesh ref={table} position={[-20, 0, -BOARD.thick - 1.2]} receiveShadow>
        <planeGeometry args={[400, 300]} />
        <shadowMaterial color={COLOR.ink} transparent opacity={0.26} />
      </mesh>
      {[0, 1, 2, 3].map((i) => (
        <mesh key={i} ref={(m) => { bolts.current[i] = m; }} geometry={bolt} rotation={[0, 0, i * 0.7]} castShadow receiveShadow>
          <meshStandardMaterial color="#a9ada7" metalness={0.7} roughness={0.4} />
          <mesh geometry={socket} position={[0, 0, 0.09]}><meshBasicMaterial color="#3a3e3b" /></mesh>
        </mesh>
      ))}
    </>
  );
}

const EDGE = 0.9; // from the right end of the scene to the board's edge
const STEPS = [5, 10, 25, 50, 100, 200, 250, 500, 1000, 2000, 2500, 5000, 10000, 20000, 25000, 50000];
const clock = new Intl.DateTimeFormat('en-IN', { hour: 'numeric', minute: '2-digit' });

/** Price lines cut into the board, and the time along the bottom. */
export function Grooves({ view, data }: Shared) {
  const lines = useRef<(THREE.Mesh | null)[]>([]);
  useFrame(({ camera, size }) => {
    const v = view.current;
    const step = STEPS.find((s) => v.span / s <= LINES - 2) ?? 50000;
    const first = Math.ceil((v.mid - v.span / 2) / step) * step;
    for (let i = 0; i < LINES; i++) {
      const price = first + i * step;
      const shown = price <= v.mid + v.span / 2;
      const y = yOf(v, price);
      const line = lines.current[i];
      if (!line) continue;
      line.visible = shown;
      const from = leftEdge(v);
      const to = v.right - 2.4;
      line.position.set((from + to) / 2, y, 0);
      line.scale.x = to - from;
      tag(v, camera, size, `line${i}`, shown ? [data.current.inset && v.left > -100 ? v.left + 1.8 : xAtPixel(camera, size.width, 24, y, 0), y, 0] : null, step < 100 ? inr(price) : inrShort(price));
    }
    const { bars, frame } = data.current;
    const every = frame * (frame === 120 ? 15 : 12);
    let n = 0;
    for (let back = 0; back < v.visibleBars && n < TIMES; back++) {
      const bar = bars[bars.length - 1 - back];
      if (!bar) break;
      if (bar.time % every === 0) {
        if (v.width < 32 && back * v.pitchX < 2.5) continue; // the spirit level's text is there on a phone
        tag(v, camera, size, `time${n++}`, [-back * v.pitchX, -HEIGHT / 2 - 0.75, 0], clock.format(bar.time * 1000));
      }
    }
    for (; n < TIMES; n++) tag(v, camera, size, `time${n}`, null);
  });
  return (
    <>
      {Array.from({ length: LINES }, (_, i) => (
        <mesh key={i} ref={(m) => { lines.current[i] = m; }} receiveShadow>
          <boxGeometry args={[1, 0.055, 0.02]} />
          <meshStandardMaterial color={COLOR.cut} roughness={1} />
        </mesh>
      ))}
    </>
  );
}
