import { useFrame } from '@react-three/fiber';
import { useMemo, useRef } from 'react';
import * as THREE from 'three';
import { inr, type RestingOrder } from '../money';
import { usePart } from './parts';
import { COLOR, HEIGHT, LEVEL_Y, depthOf, leftEdge, still, tag, xAtPixel, yOf, type Shared, type View } from './view';
import type { RefObject } from 'react';

/** What you paid: an amber wire stretched over the board. Between it and the price hangs your gain or loss. */
export function Cost({ view, data, average }: Shared & { average: number }) {
  const wire = useRef<THREE.Mesh>(null!);
  const film = useRef<THREE.Mesh>(null!);
  const tint = useRef<THREE.MeshBasicMaterial>(null!);
  useFrame(({ camera, size }) => {
    const v = view.current;
    const { preview, target } = data.current;
    const from = yOf(v, average);
    const to = yOf(v, preview ?? v.last);
    const left = leftEdge(v);
    const width = v.sliderX - left;
    const shown = Math.abs(from) < HEIGHT / 2 + 0.6;
    wire.current.visible = shown;
    wire.current.position.set(left + width / 2, from, 0.4);
    wire.current.scale.set(1, width, 1);
    film.current.position.set(left + width / 2, (from + to) / 2, 0.02);
    film.current.scale.set(width, Math.max(0.001, Math.abs(to - from)), 1);
    tint.current.opacity = preview !== null || target !== null ? 0.4 : 0.24;
    tag(v, camera, size, 'paid', shown ? [v.left > -100 ? v.left + 6 : xAtPixel(camera, size.width, 150, from, 0.4), from, 0.4] : null, `${data.current.averageLabel} ${inr(average)}`);
  });
  return (
    <>
      <mesh ref={wire} rotation={[0, 0, Math.PI / 2]} castShadow>
        <cylinderGeometry args={[0.07, 0.07, 1, 10]} />
        <meshStandardMaterial color={COLOR.yours} roughness={0.35} metalness={0.2} />
      </mesh>
      <mesh ref={film}>
        <planeGeometry />
        <meshBasicMaterial ref={tint} color="#ffb545" transparent depthWrite={false} />
      </mesh>
    </>
  );
}

/** One of your waiting orders: an amber peg in the order book, at its price. */
export function Peg({ view, order }: { view: RefObject<View>; order: RestingOrder }) {
  const peg = useRef<THREE.Mesh>(null!);
  useFrame(({ camera, size }) => {
    const v = view.current;
    const y = yOf(v, order.price);
    const inside = Math.abs(y) < HEIGHT / 2 + 0.6;
    peg.current.visible = inside;
    peg.current.position.set(v.bookX + 0.1, y, 0.55);
    tag(v, camera, size, `order${order.id}`, inside ? [v.bookX + 0.9, y, 0.9] : null);
  });
  return (
    <mesh ref={peg} rotation={[Math.PI / 2, 0, 0]} castShadow>
      <cylinderGeometry args={[0.36, 0.36, 1.1, 28]} />
      <meshPhysicalMaterial color={COLOR.yours} roughness={0.3} clearcoat={0.8} />
    </mesh>
  );
}

/** An amber bead on the candle where each of your trades happened. */
export function Beads({ view, data }: Shared) {
  const mesh = useRef<THREE.InstancedMesh>(null!);
  const bead = useMemo(() => new THREE.SphereGeometry(0.34, 20, 16), []);
  const place = useMemo(() => new THREE.Matrix4(), []);
  useFrame(() => {
    const v = view.current;
    const { fills, bars, frame } = data.current;
    let n = 0;
    for (const f of fills.slice(0, 30)) {
      const time = Math.floor(Date.parse(f.at) / 1000 / frame) * frame;
      const at = bars.findLastIndex((b) => b.time <= time);
      const back = bars.length - 1 - at;
      const y = yOf(v, f.pricePaise);
      if (at < 0 || back >= v.visibleBars || Math.abs(y) > HEIGHT / 2 + 0.6) continue;
      mesh.current.setMatrixAt(n++, place.makeTranslation(-back * v.pitchX, y, depthOf(v, bars[at].volume) + 0.1));
    }
    mesh.current.count = n;
    mesh.current.instanceMatrix.needsUpdate = true;
  });
  return (
    <instancedMesh ref={mesh} args={[bead, undefined, 30]} castShadow frustumCulled={false}>
      <meshPhysicalMaterial color={COLOR.yours} roughness={0.25} clearcoat={1} />
    </instancedMesh>
  );
}

/**
 * The spirit level. Level = you are where you started. The bubble drifts right as your shares gain, left as they lose,
 * and while you drag the price it shows what WOULD happen. A small spring gives the bubble its weight.
 */
export function SpiritLevel({ view, data }: Shared) {
  const all = useRef<THREE.Group>(null!);
  const bubble = useRef<THREE.Mesh>(null!);
  const motion = useRef({ x: 0, speed: 0 });
  const housing = usePart('level', 'housing');
  const vial = usePart('level', 'vial');
  const screw = usePart('level', 'screw_0');
  const slot = usePart('level', 'slot');
  const LENGTH = 5.6; // how far the bubble can travel
  useFrame(({ camera, size }, delta) => {
    const v = view.current;
    const narrow = v.width < 32;
    const centre = narrow ? -5.5 : -5;
    all.current.scale.setScalar(narrow ? 0.82 : 1);
    all.current.position.set(centre, LEVEL_Y, 0.4);
    const goal = Math.tanh(data.current.lean * 40) * (LENGTH / 2);
    const m = motion.current;
    const dt = Math.min(delta, 0.033);
    if (still()) {
      m.x = goal;
    } else {
      m.speed += ((goal - m.x) * 60 - m.speed * 7) * dt;
      m.x = THREE.MathUtils.clamp(m.x + m.speed * dt, -LENGTH / 2, LENGTH / 2);
    }
    bubble.current.position.x = m.x;
    bubble.current.scale.y = 1 + Math.min(0.5, Math.abs(m.speed) * 0.05);
    tag(v, camera, size, 'level', [centre + (narrow ? 4.4 : 5.2), LEVEL_Y, 0.2], data.current.gainText);
  });
  return (
    <group ref={all}>
      <mesh geometry={housing} castShadow receiveShadow>
        <meshPhysicalMaterial color="#383c39" metalness={0.25} roughness={0.42} clearcoat={0.4} />
      </mesh>
      {[-4.05, 4.05].map((x) => (
        <mesh key={x} geometry={screw} position={[x, 0, 0.24]} rotation={[0, 0, x]}>
          <meshStandardMaterial color="#a9ada7" metalness={0.7} roughness={0.4} />
          <mesh geometry={slot} position={[0, 0, 0.155]}><meshBasicMaterial color="#2b2e2c" /></mesh>
        </mesh>
      ))}
      <mesh geometry={vial}>
        <meshPhysicalMaterial color={COLOR.yours} emissive="#ff9d0a" emissiveIntensity={0.3} roughness={0.1} clearcoat={1} clearcoatRoughness={0.04} />
      </mesh>
      <mesh ref={bubble} rotation={[0, 0, Math.PI / 2]} position={[0, 0.08, 0.46]}>
        <capsuleGeometry args={[0.25, 0.5, 8, 20]} />
        <meshPhysicalMaterial color="#fff6e2" roughness={0.08} clearcoat={1} transparent opacity={0.95} />
      </mesh>
      {[-0.72, 0.72].map((x) => (
        <mesh key={x} position={[x, 0, 0.2]} rotation={[0, Math.PI / 2, 0]}>
          <torusGeometry args={[0.485, 0.03, 8, 48]} />
          <meshBasicMaterial color={COLOR.ink} />
        </mesh>
      ))}
    </group>
  );
}
