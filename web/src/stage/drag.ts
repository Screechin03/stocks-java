import { useThree, type ThreeEvent } from '@react-three/fiber';
import { useCallback, type RefObject } from 'react';
import * as THREE from 'three';
import { roundTo } from '../money';
import { HEIGHT, zoomFor, type StageProps, type View } from './view';

interface Drag {
  from: number;
  range: () => [number, number];
  move: (price: number) => void;
  /** null = nothing happened, or it was interrupted */
  end: (price: number | null) => void;
}

const ray = new THREE.Raycaster();
const wall = new THREE.Plane(new THREE.Vector3(0, 0, 1), 0);
/** Where the slider and the clamps are, in front of the board. Measured there, they stay exactly under the pointer. */
const hand = new THREE.Plane(new THREE.Vector3(0, 0, 1), -1);

/** The line from your eye through the pointer into the scene. */
export function rayAt(canvas: HTMLCanvasElement, camera: THREE.Camera, x: number, y: number) {
  const rect = canvas.getBoundingClientRect();
  ray.setFromCamera(new THREE.Vector2(((x - rect.left) / rect.width) * 2 - 1, 1 - ((y - rect.top) / rect.height) * 2), camera);
  return ray.ray;
}

/** Where that line meets the board. Works at every tilt. */
export const onBoard = (canvas: HTMLCanvasElement, camera: THREE.Camera, x: number, y: number, out: THREE.Vector3) =>
  rayAt(canvas, camera, x, y).intersectPlane(wall, out);

/** Moves something along the price axis: the slider, or one of your stops. */
export function usePriceDrag(view: RefObject<View>, data: RefObject<StageProps>) {
  const { camera, gl } = useThree();
  return useCallback((e: ThreeEvent<PointerEvent>, drag: Drag) => {
    e.stopPropagation();
    const v = view.current;
    const hit = new THREE.Vector3();
    const heightAt = (x: number, y: number) => rayAt(gl.domElement, camera, x, y).intersectPlane(hand, hit)?.y ?? hit.y;
    v.zoom = zoomFor(drag.from, v.last, heightAt(e.clientX, e.clientY), v.span, data.current.follows);
    const priceAt = (x: number, y: number) => {
      const axis = v.zoom ?? v;
      return axis.mid + (heightAt(x, y) / HEIGHT) * axis.span;
    };
    const offset = drag.from - priceAt(e.clientX, e.clientY); // don't jump to the pointer
    let pointer = { x: e.clientX, y: e.clientY };
    let moved = false;
    v.dragging = true;
    v.held = drag.from;
    const at = () => {
      const [min, max] = drag.range();
      v.held = THREE.MathUtils.clamp(roundTo(priceAt(pointer.x, pointer.y) + offset, data.current.limits.tick), min, max);
      return v.held;
    };
    const move = (m: PointerEvent) => {
      if (m.pointerId !== e.pointerId) return;
      if (!moved && Math.abs(m.clientY - pointer.y) < 2) return; // a click is not a drag
      pointer = { x: m.clientX, y: m.clientY };
      moved = true;
      drag.move(at());
    };
    const scroll = setInterval(() => { if (moved) drag.move(at()); }, 50); // the axis may scroll under a still pointer
    const end = (u: PointerEvent) => {
      if (u.pointerId !== e.pointerId) return;
      clearInterval(scroll);
      removeEventListener('pointermove', move);
      removeEventListener('pointerup', end);
      removeEventListener('pointercancel', end);
      drag.end(moved && u.type === 'pointerup' ? at() : null);
      v.dragging = false;
      v.held = null;
      v.zoom = null;
    };
    addEventListener('pointermove', move);
    addEventListener('pointerup', end);
    addEventListener('pointercancel', end);
  }, [camera, data, gl, view]);
}
