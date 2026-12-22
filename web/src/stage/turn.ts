import * as THREE from 'three';
import { ease, still } from './view';

/** Where you look from. want = where your hand put it; yaw and pitch glide there, a few frames behind. */
export interface Turn { yaw: number; pitch: number; wantYaw: number; wantPitch: number; turning: boolean }

export const newTurn = (yaw: number, pitch: number): Turn => ({ yaw, pitch, wantYaw: yaw, wantPitch: pitch, turning: false });

interface Hands {
  yaw: [number, number];
  pitch: [number, number];
  /** radians per pixel, so that the edge nearest to you moves as far as the pointer */
  speed: () => number;
  /** true = this press belongs to something else on the board */
  busy?: (e: PointerEvent) => boolean;
  /** the first real movement of a drag */
  onTurn?: () => void;
  /** pressed and let go without moving */
  onClick?: (e: PointerEvent) => void;
  /** the pointer moves over the board with no button down */
  onHover?: (e: PointerEvent) => void;
  onLeave?: () => void;
  changed?: () => void;
}

const SLACK = 4;      // pixels: less is a click with an unsteady hand
const GLIDE = 0.09;   // seconds the board runs on after you let go
const clamp = THREE.MathUtils.clamp;

/** One step of a drag. The near edge goes where the hand goes, so the camera goes the other way. */
export function turnBy(t: Turn, dx: number, dy: number, speed: number, limits: Pick<Hands, 'yaw' | 'pitch'>) {
  t.wantYaw = clamp(t.wantYaw - dx * speed, ...limits.yaw);
  t.wantPitch = clamp(t.wantPitch + dy * speed, ...limits.pitch);
}

/** Moves the view one frame closer to where the hand put it. true = not there yet. */
export function glide(t: Turn, dt: number) {
  const speed = t.turning ? 26 : 10;
  t.yaw = ease(t.yaw, t.wantYaw, speed, dt);
  t.pitch = ease(t.pitch, t.wantPitch, speed, dt);
  if (Math.abs(t.yaw - t.wantYaw) + Math.abs(t.pitch - t.wantPitch) > 0.0005) return true;
  t.yaw = t.wantYaw;
  t.pitch = t.wantPitch;
  return false;
}

/** A scene that only draws on demand sleeps in between. Its first frame would count the whole nap and jump. */
export const awake = (delta: number) => (delta > 0.1 ? 1 / 60 : delta);

/** Drag to turn, click to choose. The same on every board. Returns the function that stops listening. */
export function listen(canvas: HTMLCanvasElement, turn: Turn, hands: Hands) {
  let last: { id: number; x: number; y: number; at: number } | null = null;
  let travelled = 0;
  let pace = { x: 0, y: 0 }; // pixels per second, lately
  const down = (e: PointerEvent) => {
    if (!e.isPrimary || e.button !== 0 || hands.busy?.(e)) return;
    last = { id: e.pointerId, x: e.clientX, y: e.clientY, at: e.timeStamp };
    travelled = 0;
    pace = { x: 0, y: 0 };
  };
  const move = (e: PointerEvent) => {
    if (!last) {
      if (e.target === canvas) hands.onHover?.(e);
      return;
    }
    if (e.pointerId !== last.id) return;
    if (hands.busy?.(e)) { // something on the board was grabbed: it hears about the press after us
      last = null;
      return;
    }
    const dx = e.clientX - last.x;
    const dy = e.pointerType === 'touch' ? 0 : e.clientY - last.y; // up and down with a finger scrolls the page
    if (!turn.turning) {
      travelled = Math.hypot(dx, dy);
      if (travelled < SLACK) return;
      turn.turning = true;
      canvas.style.cursor = 'grabbing';
      hands.onLeave?.();
      hands.onTurn?.();
    } else {
      const seconds = Math.max(0.004, (e.timeStamp - last.at) / 1000);
      pace = { x: THREE.MathUtils.lerp(pace.x, dx / seconds, 0.4), y: THREE.MathUtils.lerp(pace.y, dy / seconds, 0.4) };
      turnBy(turn, dx, dy, hands.speed(), hands);
      hands.changed?.();
    }
    last = { id: e.pointerId, x: e.clientX, y: e.clientY, at: e.timeStamp };
  };
  const end = (e: PointerEvent) => {
    if (!last || e.pointerId !== last.id) return;
    const resting = e.timeStamp - last.at > 60; // held still before letting go: no run-on
    last = null;
    if (turn.turning) {
      turn.turning = false;
      canvas.style.cursor = '';
      if (e.type === 'pointerup' && !resting && !still()) turnBy(turn, pace.x * GLIDE, pace.y * GLIDE, hands.speed(), hands);
      hands.changed?.();
    } else if (e.type === 'pointerup' && !hands.busy?.(e)) hands.onClick?.(e);
  };
  const leave = () => { if (!last) hands.onLeave?.(); };
  canvas.addEventListener('pointerdown', down);
  canvas.addEventListener('pointerleave', leave);
  addEventListener('pointermove', move);
  addEventListener('pointerup', end);
  addEventListener('pointercancel', end);
  return () => {
    canvas.removeEventListener('pointerdown', down);
    canvas.removeEventListener('pointerleave', leave);
    removeEventListener('pointermove', move);
    removeEventListener('pointerup', end);
    removeEventListener('pointercancel', end);
  };
}

const corner = new THREE.Vector3();
const ROOM = 0.93; // of the picture, for the board. The rest is for labels

/** Puts the camera on a ball around the middle of a lying board (x right, y away, z up), and steps back if a corner would be cut off. */
export function orbit(camera: THREE.Camera, t: Turn, distance: number, at: [number, number, number], half?: [number, number]) {
  place(camera, t, distance, at);
  for (let i = 0; half && i < 3; i++) { // perspective: each step back gets closer to a perfect fit
    let reach = 0;
    for (const x of [-half[0], half[0]]) {
      for (const y of [-half[1], half[1]]) {
        corner.set(x, y, -1).project(camera);
        reach = Math.max(reach, Math.abs(corner.x), Math.abs(corner.y));
      }
    }
    if (reach <= ROOM) return;
    distance *= reach / ROOM;
    place(camera, t, distance, at);
  }
}

function place(camera: THREE.Camera, t: Turn, distance: number, at: [number, number, number]) {
  camera.position.set(Math.sin(t.yaw) * Math.cos(t.pitch) * distance, -Math.cos(t.yaw) * Math.cos(t.pitch) * distance, Math.sin(t.pitch) * distance);
  camera.lookAt(...at);
  camera.updateMatrixWorld();
}

/** For `listen`: pixels to radians on a board that reaches `reach` units from its middle. */
export const speedOf = (canvas: HTMLCanvasElement, fov: number, distance: number, reach: number) =>
  (2 * distance * Math.tan(THREE.MathUtils.degToRad(fov / 2))) / Math.max(1, canvas.clientHeight) / reach;
