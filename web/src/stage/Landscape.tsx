import { Canvas, useFrame, useThree } from '@react-three/fiber';
import { Suspense, useEffect, useLayoutEffect, useRef, useState, type RefObject } from 'react';
import * as THREE from 'three';
import { commit, setBlock, useBlocks } from './blocks';
import { rayAt } from './drag';
import { Slab, useStudio } from './table';
import { awake, glide as swing, listen, newTurn, orbit, speedOf, type Turn } from './turn';
import { COLOR, ease, tag } from './view';

export interface Place { x: number; y: number }
interface Props {
  /** [x][y]. null = no block there. Empty while loading */
  values: (number | null)[][];
  /** Drawn as a frame all around at this height: what everything is compared with */
  level: number | null;
  xs: string[]; ys: string[];
  names: [string, string];
  at: Place;
  /** label of one block, also read out loud */
  text: (value: number) => string;
  onPick: (at: Place) => void;
  /** what the frame stands for, next to its value. Default: just holding */
  levelLabel?: string;
  /** a block's place in words, for its label. Default: "<x> and <y>" */
  where?: (at: Place) => string;
}

const FOV = 26;
const CELL = 1.5;
const BLOCK = 1.28;
const TALL = 8.5;
const LOW = 0.3;
const EDGE = 1.1; // from the last block to the edge of the board
const CAPACITY = 400; // blocks of each kind. Fixed, so that a board of another size can take over the same meshes
const BASE = 7 * CELL + EDGE; // half of a 14 x 14 board: the size the camera and the heights were made for

/** size: how much larger than BASE the board is, eased so that a new board size is a zoom, not a jump */
interface Scene { tags: Map<string, HTMLElement>; heights: Float32Array; level: number; hover: Place | null; turn: Turn; low: number; high: number; size: number }
type Shared = { scene: RefObject<Scene>; data: RefObject<Props> };

const across = (i: number, n: number) => (i - (n - 1) / 2) * CELL;
const heightOf = (s: Scene, value: number) => LOW + ((value - s.low) / (s.high - s.low || 1)) * TALL * s.size;
const halves = (p: { xs: unknown[]; ys: unknown[] }) => [(p.xs.length * CELL) / 2 + EDGE, (p.ys.length * CELL) / 2 + EDGE];
/** by the diagonal: a long, narrow board takes the room of a square one of the same span */
const sizeOf = (p: { xs: unknown[]; ys: unknown[] }) => Math.max(1, Math.hypot(...halves(p)) / Math.hypot(BASE, BASE));

/**
 * Two settings of a rule as a floor plan, its result as height. Standing on your block you see whether you are on a wide
 * hill or on a lonely tower.
 */
export function Landscape(props: Props) {
  const scene = useRef<Scene>(null!);
  scene.current ??= { tags: new Map(), heights: new Float32Array(CAPACITY), level: LOW, hover: null, turn: newTurn(-0.5, 0.82), low: 0, high: 1, size: sizeOf(props) };
  const data = useRef(props);
  useLayoutEffect(() => { data.current = props; });
  const [hover, setHover] = useState<Place | null>(null);

  const hook = (key: string) => (el: HTMLElement | null) => {
    if (el) scene.current.tags.set(key, el);
    else scene.current.tags.delete(key);
  };
  const { values, xs, ys, at, text } = props;
  const mine = values[at.x]?.[at.y];
  const other = hover && (hover.x !== at.x || hover.y !== at.y) ? values[hover.x]?.[hover.y] : undefined;

  return (
    <div className="scene">
      <Canvas shadows="percentage" dpr={[1, 2]} frameloop="demand" camera={{ fov: FOV, near: 1, far: 300 }}
        onCreated={({ gl }) => { gl.toneMapping = THREE.NeutralToneMapping; }}
        fallback={<p className="waiting">This browser can’t show 3D. The two sliders do the same.</p>}>
        <Suspense fallback={null}>
          <Blocks scene={scene} data={data} props={props} onHover={setHover} />
        </Suspense>
      </Canvas>
      <div className="tags" aria-hidden="true">
        {[xs[0], props.names[0], xs[xs.length - 1]].map((t, i) => <span key={`x${i}`} ref={hook(`x${i}`)} className="tag time"><i>{t}</i></span>)}
        {[ys[0], props.names[1], ys[ys.length - 1]].map((t, i) => <span key={`y${i}`} ref={hook(`y${i}`)} className="tag time"><i>{t}</i></span>)}
        <span ref={hook('level')} className="tag frame"><i>{props.level !== null && <>{props.levelLabel ?? 'Just holding'}<b>{text(props.level)}</b></>}</i></span>
        <span ref={hook('hover')} className="tag price"><div>{other !== undefined && other !== null && <><b>{text(other)}</b><span>{props.where ? props.where(hover!) : `${xs[hover!.x]} and ${ys[hover!.y]}`}</span></>}</div></span>
        <span ref={hook('mine')} className="tag mine"><i>{mine === undefined || mine === null ? '' : text(mine)}</i></span>
      </div>
    </div>
  );
}

/** Most important first. On a small screen the labels near a corner run into each other: a later one gives way. */
const BY_RANK = ['level', 'y0', 'x0', 'x2', 'y2', 'x1', 'y1'];
function unclutter(s: Scene) {
  const taken: DOMRect[] = [];
  for (const key of BY_RANK) {
    const el = s.tags.get(key);
    if (!el || el.style.visibility === 'hidden') continue;
    const r = (el.firstElementChild ?? el).getBoundingClientRect();
    if (!r.width) continue;
    const clash = taken.some((t) => r.left < t.right + 6 && r.right > t.left - 6 && r.top < t.bottom + 2 && r.bottom > t.top - 2);
    el.style.opacity = clash ? '0' : '';
    if (!clash) taken.push(r);
  }
}

const box = new THREE.Box3();
const spot = new THREE.Vector3();

/** The block under the pointer. 196 boxes are so few that testing each one is faster than anything clever. */
function pick(s: Scene, p: Props, ray: THREE.Ray): Place | null {
  let nearest = Infinity;
  let found: Place | null = null;
  const n = p.ys.length;
  p.values.forEach((row, x) => row.forEach((value, y) => {
    if (value === null) return;
    const cx = across(x, p.xs.length);
    const cy = across(y, n);
    box.min.set(cx - CELL / 2, cy - CELL / 2, 0);
    box.max.set(cx + CELL / 2, cy + CELL / 2, s.heights[x * n + y]);
    if (!ray.intersectBox(box, spot)) return;
    const d = spot.distanceToSquared(ray.origin);
    if (d < nearest) { nearest = d; found = { x, y }; }
  }));
  return found;
}

function Blocks({ scene, data, props, onHover }: Shared & { props: Props; onHover: (at: Place | null) => void }) {
  const { gl, camera, invalidate } = useThree();
  const max = CAPACITY;
  const up = useBlocks(max, { color: COLOR.up, roughness: 0.42, clearcoat: 0.3, clearcoatRoughness: 0.4 });
  const down = useBlocks(max, { color: COLOR.down, roughness: 0.4, clearcoat: 0.35, clearcoatRoughness: 0.35 });
  const yours = useBlocks(1, { color: COLOR.yours, roughness: 0.3, clearcoat: 0.6, clearcoatRoughness: 0.25 });
  const frame = useRef<THREE.Group>(null!);

  useEffect(() => { invalidate(); }, [props, invalidate]); // "demand": nothing is drawn while nothing changes

  useStudio();

  useEffect(() => { // drag to turn the board, click a block to choose it
    const canvas = gl.domElement;
    const s = scene.current;
    const under = (e: PointerEvent) => pick(s, data.current, rayAt(canvas, camera, e.clientX, e.clientY));
    const point = (at: Place | null) => {
      if (at?.x === s.hover?.x && at?.y === s.hover?.y) return;
      s.hover = at;
      onHover(at);
      invalidate();
    };
    return listen(canvas, s.turn, {
      yaw: [-1.35, 1.35], pitch: [0.35, 1.35],
      speed: () => speedOf(canvas, FOV, camera.position.length(), BASE * s.size),
      onHover: (e) => {
        point(under(e));
        canvas.style.cursor = s.hover ? 'pointer' : '';
      },
      onLeave: () => point(null),
      onClick: (e) => {
        const at = under(e);
        const now = data.current.at;
        if (at && (at.x !== now.x || at.y !== now.y)) data.current.onPick(at);
      },
      changed: invalidate,
    });
  }, [gl, camera, scene, data, onHover, invalidate]);

  useFrame(({ size }, slept) => {
    const s = scene.current;
    const delta = awake(slept);
    const p = data.current;
    const nx = p.xs.length;
    const ny = p.ys.length;
    const known = p.values.flat().filter((v): v is number => v !== null);
    if (known.length) {
      s.low = Math.min(...known, p.level ?? Infinity, 0);
      s.high = Math.max(...known, p.level ?? -Infinity, s.low + 0.01);
    }
    let moving = swing(s.turn, delta);
    const { yaw } = s.turn;
    const glide = (now: number, want: number) => {
      const next = ease(now, want, 9, delta);
      if (Math.abs(next - want) < 0.004) return want;
      moving = true;
      return next;
    };
    s.size = glide(s.size, sizeOf(p));

    let ups = 0;
    let downs = 0;
    yours.count = 0;
    for (let x = 0; x < nx; x++) {
      for (let y = 0; y < ny; y++) {
        const value = p.values[x]?.[y];
        const i = x * ny + y;
        s.heights[i] = glide(s.heights[i], value === null ? 0 : value === undefined ? LOW : heightOf(s, value));
        if (value === null || s.heights[i] < 0.05) continue;
        const wide = x === s.hover?.x && y === s.hover.y ? CELL - 0.02 : BLOCK; // the one you point at fills its place
        const here: [number, number, number, number, number] = [across(x, nx), across(y, ny), wide, wide, s.heights[i]];
        if (x === p.at.x && y === p.at.y) { setBlock(yours, 0, ...here); commit(yours, 1); }
        else if ((value ?? 0) >= 0) setBlock(up, ups++, ...here);
        else setBlock(down, downs++, ...here);
      }
    }
    commit(up, ups);
    commit(down, downs);

    s.level = glide(s.level, p.level === null ? LOW : heightOf(s, p.level));
    frame.current.visible = p.level !== null;
    frame.current.position.z = s.level;

    const [hx, hy] = halves(p);
    const aspect = size.width / size.height;
    const distance = 73 * Math.max(1, 1.5 / aspect) * s.size;
    const aside = (aspect < 1.2 ? 3.6 : aspect < 1.5 ? 1.4 : 0) * s.size; // a narrow screen: make room for the label on the right
    orbit(camera, s.turn, distance, [Math.cos(yaw) * aside, Math.sin(yaw) * aside, 2.6 * s.size], [hx, hy]);

    const put = (key: string, at: [number, number, number] | null, room = 40) => tag(s, camera, size, key, at, undefined, room);
    const side = yaw < 0 ? -1 : 1; // always on the side that faces you
    [0, (nx - 1) / 2, nx - 1].forEach((at, i) => put(`x${i}`, [across(at, nx), -hy - (i === 1 ? 1.8 : 1), 0], i === 1 ? 70 : 20));
    [0, (ny - 1) / 2, ny - 1].forEach((at, i) => put(`y${i}`, [side * (hx + (i === 1 ? 3 : 1.2)), across(at, ny), 0], i === 1 ? 70 : 20));
    tag(s, camera, size, 'level', p.level === null ? null : [hx, -hy, s.level]);
    unclutter(s);
    const mine = p.values[p.at.x]?.[p.at.y];
    put('mine', mine === undefined || mine === null ? null : [across(p.at.x, nx), across(p.at.y, ny), s.heights[p.at.x * ny + p.at.y]]);
    const h = s.hover;
    const over = h && (h.x !== p.at.x || h.y !== p.at.y);
    tag(s, camera, size, 'hover', over ? [across(h.x, nx), across(h.y, ny), s.heights[h.x * ny + h.y] + 0.5] : null, undefined, 70);
    if (moving) invalidate();
  });

  const [hx, hy] = halves(props);
  const reach = Math.round(24 * sizeOf(props)); // the shadows of a larger board fall further
  return (
    <>
      <directionalLight key={reach} position={[-22, -16, 34]} intensity={2.3} castShadow shadow-mapSize={[2048, 2048]} shadow-radius={4} shadow-bias={-0.0004}
        shadow-normalBias={0.03} shadow-camera-left={-reach} shadow-camera-right={reach} shadow-camera-top={reach} shadow-camera-bottom={-reach} shadow-camera-far={90 * sizeOf(props)} />
      <Slab width={2 * hx} depth={2 * hy} />
      <primitive object={up} />
      <primitive object={down} />
      <primitive object={yours} />
      <group ref={frame}>
        {[[0, -hy, 2 * hx, 0.1], [0, hy, 2 * hx, 0.1], [-hx, 0, 0.1, 2 * hy], [hx, 0, 0.1, 2 * hy]].map(([x, y, w, h], i) => (
          <mesh key={i} position={[x, y, 0]}>
            <boxGeometry args={[w, h, 0.1]} />
            <meshStandardMaterial color={COLOR.ink} roughness={0.5} />
          </mesh>
        ))}
        <mesh>
          <planeGeometry args={[2 * hx, 2 * hy]} />
          <meshBasicMaterial color={COLOR.up} transparent opacity={0.16} depthWrite={false} side={THREE.DoubleSide} />
        </mesh>
      </group>
    </>
  );
}
