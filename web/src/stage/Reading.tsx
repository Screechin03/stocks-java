import { useFrame, useThree } from '@react-three/fiber';
import { useEffect, useMemo, useRef } from 'react';
import * as THREE from 'three';
import { movingAverage } from '../market';
import { rayAt } from './drag';
import { COLOR, HEIGHT, MAX_BARS, depthOf, tag, yOf, type Shared } from './view';

const box = new THREE.Box3();
const board = new THREE.Plane(new THREE.Vector3(0, 0, 1), 0);

/** Point at a block to read it. This finds the block and draws the line through it; the numbers are in Stage. */
export function Reading({ view, data, onRead }: Shared & { onRead: (time: number | null) => void }) {
  const { gl, camera } = useThree();
  const line = useRef<THREE.Mesh>(null!);

  useEffect(() => {
    const canvas = gl.domElement;
    const hit = new THREE.Vector3();
    const set = (time: number | null) => {
      if (view.current.reading === time) return;
      view.current.reading = time;
      onRead(time);
    };
    const look = (e: PointerEvent) => {
      const v = view.current;
      if (v.dragging || v.turning) return set(null);
      const bars = data.current.bars.slice(-v.visibleBars);
      const sight = rayAt(canvas, camera, e.clientX, e.clientY);
      // First the blocks themselves, nearest one wins: a tall block hides the ones behind it, so it's the one you mean.
      let found: number | null = null;
      let nearest = Infinity;
      bars.forEach((b, i) => {
        const x = (i - bars.length + 1) * v.pitchX;
        box.min.set(x - v.pitchX / 2, yOf(v, Math.min(b.open, b.close)) - 0.2, 0);
        box.max.set(x + v.pitchX / 2, yOf(v, Math.max(b.open, b.close)) + 0.2, depthOf(v, b.volume));
        const distance = sight.intersectBox(box, hit)?.distanceTo(sight.origin) ?? Infinity;
        if (distance < nearest) { nearest = distance; found = b.time; }
      });
      if (found === null && sight.intersectPlane(board, hit)) { // above or below a block: the one in that column
        const back = Math.round(-hit.x / v.pitchX);
        if (Math.abs(hit.y) < HEIGHT / 2 + 0.5 && back >= 0 && back < bars.length) found = bars[bars.length - 1 - back].time;
      }
      set(found);
    };
    const leave = (e: PointerEvent) => { if (e.pointerType === 'mouse') set(null); }; // after a tap it stays to be read
    canvas.addEventListener('pointermove', look);
    canvas.addEventListener('pointerdown', look);
    canvas.addEventListener('pointerleave', leave);
    return () => {
      canvas.removeEventListener('pointermove', look);
      canvas.removeEventListener('pointerdown', look);
      canvas.removeEventListener('pointerleave', leave);
    };
  }, [gl, camera, view, data, onRead]);

  useFrame(({ size }) => {
    const v = view.current;
    const bars = data.current.bars;
    const i = v.reading === null || v.dragging ? -1 : bars.findLastIndex((b) => b.time === v.reading);
    const back = bars.length - 1 - i;
    const shown = i >= 0 && back < v.visibleBars;
    line.current.visible = shown;
    if (!shown) return tag(v, camera, size, 'reading', null);
    const x = -back * v.pitchX;
    line.current.position.set(x, 0, 0.02);
    tag(v, camera, size, 'reading', [x, Math.min(HEIGHT / 2 - 1, yOf(v, bars[i].high) + 0.7), 0.6], undefined, 112);
  });
  return (
    <mesh ref={line} visible={false}>
      <boxGeometry args={[0.07, HEIGHT + 0.8, 0.03]} />
      <meshBasicMaterial color="#5d635e" />
    </mesh>
  );
}

export const AVERAGE_OF = 20;
const from = new THREE.Vector3();
const to = new THREE.Vector3();
const up = new THREE.Vector3(0, 1, 0);

/** The average of the last 20 blocks, as a steel wire. Above it the price is high for the moment, below it low. */
export function AverageWire({ view, data }: Shared) {
  const mesh = useRef<THREE.InstancedMesh>(null!);
  const piece = useMemo(() => new THREE.CylinderGeometry(0.07, 0.07, 1, 8), []);
  const place = useMemo(() => new THREE.Object3D(), []);
  useFrame(() => {
    const v = view.current;
    const bars = data.current.bars.slice(-v.visibleBars - AVERAGE_OF);
    const averages = movingAverage(bars, AVERAGE_OF);
    let n = 0;
    for (let i = Math.max(1, bars.length - v.visibleBars); i < bars.length; i++) {
      const a = averages[i - 1];
      const b = averages[i];
      if (a === null || b === null) continue;
      from.set((i - bars.length) * v.pitchX, yOf(v, a), 0.55);
      to.set((i - bars.length + 1) * v.pitchX, yOf(v, b), 0.55);
      if (Math.max(Math.abs(from.y), Math.abs(to.y)) > HEIGHT / 2 + 0.5) continue;
      place.position.addVectors(from, to).multiplyScalar(0.5);
      place.scale.set(1, from.distanceTo(to) + 0.06, 1);
      place.quaternion.setFromUnitVectors(up, to.sub(from).normalize());
      place.updateMatrix();
      mesh.current.setMatrixAt(n++, place.matrix);
    }
    mesh.current.count = n;
    mesh.current.instanceMatrix.needsUpdate = true;
  });
  return (
    <instancedMesh ref={mesh} args={[piece, undefined, MAX_BARS]} castShadow frustumCulled={false}>
      <meshStandardMaterial color={COLOR.ink} metalness={0.6} roughness={0.35} />
    </instancedMesh>
  );
}
