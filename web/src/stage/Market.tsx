import { useFrame } from '@react-three/fiber';
import { useMemo, useRef } from 'react';
import * as THREE from 'three';
import type { Level } from '../market';
import { commit, setBlock, useBlocks } from './blocks';
import { COLOR, HEIGHT, MAX_BARS, MAX_LEVELS, depthOf, ease, yOf, type Shared } from './view';

const LACQUER = { roughness: 0.34, clearcoat: 0.7, clearcoatRoughness: 0.22 };
const dummy = new THREE.Object3D();

/** Each candle is a block threaded on a steel rod. The rod is the highest and lowest price, the block is open to close. */
export function Candles({ view, data }: Shared) {
  const blocks = useBlocks(MAX_BARS, LACQUER);
  const rods = useRef<THREE.InstancedMesh>(null!);
  const rod = useMemo(() => new THREE.CylinderGeometry(0.075, 0.075, 1, 12), []);
  const tint = useMemo(() => ({ up: new THREE.Color(COLOR.up), down: new THREE.Color(COLOR.down) }), []);

  useFrame(() => {
    const v = view.current;
    const bars = data.current.bars.slice(-v.visibleBars);
    bars.forEach((b, i) => {
      const x = (i - bars.length + 1) * v.pitchX;
      const close = i === bars.length - 1 ? v.last : b.close; // the newest candle glides instead of jumping
      const top = yOf(v, Math.max(b.open, close));
      const bottom = yOf(v, Math.min(b.open, close));
      setBlock(blocks, i, x, (top + bottom) / 2, 0.72 * v.pitchX, Math.max(0.14, top - bottom), depthOf(v, b.volume) + (b.time === v.reading && !v.dragging ? 0.5 : 0));
      blocks.setColorAt(i, close >= b.open ? tint.up : tint.down);
      const high = yOf(v, Math.max(b.high, close));
      const low = yOf(v, Math.min(b.low, close));
      dummy.position.set(x, (high + low) / 2, 0.17);
      dummy.scale.set(1, Math.max(0.14, high - low), 1);
      dummy.updateMatrix();
      rods.current.setMatrixAt(i, dummy.matrix);
    });
    commit(blocks, bars.length);
    rods.current.count = bars.length;
    rods.current.instanceMatrix.needsUpdate = true;
  });

  return (
    <>
      <primitive object={blocks} />
      <instancedMesh ref={rods} args={[rod, undefined, MAX_BARS]} castShadow frustumCulled={false}>
        <meshStandardMaterial color="#5d635e" metalness={0.7} roughness={0.35} />
      </instancedMesh>
    </>
  );
}

/** The order book: buyers wait below the price (white, they push up), sellers above it (graphite, they push down). */
export function Book({ view, data, side }: Shared & { side: 'bids' | 'asks' }) {
  const blocks = useBlocks(MAX_LEVELS, { color: side === 'bids' ? '#e9ebe6' : '#474c48', roughness: 0.6 });
  const sizes = useRef(new Float32Array(MAX_LEVELS));

  useFrame((_, dt) => {
    const v = view.current;
    const quote = data.current.quote;
    const inside = (l: Level) => Math.abs(yOf(v, l.price)) < HEIGHT / 2 + 0.4;
    const levels = quote?.[side].slice(0, MAX_LEVELS).filter(inside) ?? [];
    const most = Math.max(1, ...(quote ? [...quote.bids, ...quote.asks].map((l) => l.quantity) : []));
    const step = levels.length > 1 ? Math.abs(yOf(v, levels[0].price) - yOf(v, levels[1].price)) : 0.6;
    levels.forEach((l, i) => {
      sizes.current[i] = ease(sizes.current[i], l.quantity / most, 8, dt);
      const length = 0.5 + sizes.current[i] * (v.right - v.bookX - 2.4);
      setBlock(blocks, i, v.bookX + length / 2, yOf(v, l.price), length, Math.min(0.62, Math.max(0.12, step * 0.66)),
        0.26 + sizes.current[i] * 0.9 * v.deep);
    });
    commit(blocks, levels.length);
  });

  return <primitive object={blocks} />;
}
