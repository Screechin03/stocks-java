import * as THREE from 'three';
import type { RefObject } from 'react';
import type { Trade } from '../api';
import type { Candle, Quote } from '../market';
import type { RestingOrder, Stop } from '../money';

/**
 * The market is white (up) and graphite (down). Amber is only ever used for what is YOURS:
 * the slider in your hand, what you paid, your orders, your trades.
 */
export const COLOR = { up: '#fbfbf7', down: '#2b2e2c', yours: '#f5a524', alarm: '#8f2413', ink: '#1b1d1c', board: '#b4b9b3', cut: '#979d97' };

/** World units: x = time (the newest candle stands at 0), y = price, z = how far something sticks out of the board. */
export const HEIGHT = 16;      // the visible price range
export const VISIBLE = 26;     // from the top to the bottom of the canvas
export const BOARD = { top: 9.5, bottom: -12.2, thick: 1.5 };
export const LEVEL_Y = -10.3;  // where the spirit level sits
export const MAX_BARS = 130;
export const MAX_LEVELS = 10;
export const MAX_ORDERS = 12;
export const LINES = 9;
export const TIMES = 8;

export interface StageProps {
  bars: Candle[];
  quote?: Quote;
  frame: number;
  average: number | null;
  /** gain or loss as a fraction of what you paid, for the spirit level */
  lean: number;
  gainText: string;
  /** before the average price: "You paid", or "You sold at" for borrowed shares */
  averageLabel: string;
  orders: RestingOrder[];
  stops: Stop[];
  fills: Trade[];
  preview: number | null;
  target: number | null;
  status: string;
  limits: { min: number; max: number; tick: number };
  flat: boolean;
  /** a real market: it moves in much smaller steps than ours, so we look much closer */
  follows: boolean;
  /** show the average of the last blocks as a wire */
  wire: boolean;
  /** pixels to leave free on the left for something else; the board then ends there instead of running off the screen */
  inset?: number;
  onTilt: () => void;
  onPreview: (price: number | null) => void;
  onRelease: (price: number) => void;
  onMoveStop: (id: number, side: 'lower' | 'upper', price: number) => void;
}

/** Shared by everything in the scene and updated once per frame. Not React state: it changes 60 times a second. */
export interface View {
  mid: number; span: number; last: number; ready: boolean; dragging: boolean;
  /** the price under your hand while dragging */
  held: number | null;
  /** while dragging: the price axis to glide to, when the normal one is too narrow for it */
  zoom: { mid: number; span: number } | null;
  /** the time of the block you point at */
  reading: number | null;
  width: number; left: number; right: number; bookX: number; sliderX: number; pitchX: number; visibleBars: number; mostVolume: number;
  yaw: number; pitch: number; wantYaw: number; wantPitch: number;
  /** your hand is turning the board right now */
  turning: boolean;
  /** 0 = flat, 1 = tilted. Flat pushes everything back into the board, or perspective would shift prices off their lines. */
  deep: number;
  tags: Map<string, HTMLElement>;
}

export type Shared = { view: RefObject<View>; data: RefObject<StageProps> };

export const TILT = { yaw: 0.5, pitch: 0.3 };
export const newView = (): View => ({
  mid: 0, span: 1, last: 0, ready: false, dragging: false, held: null, zoom: null, reading: null,
  width: 40, left: -90, right: 12.5, bookX: 5.2, sliderX: 2.7, pitchX: 1, visibleBars: 30, mostVolume: 1,
  yaw: 0, pitch: 0, wantYaw: TILT.yaw, wantPitch: TILT.pitch, turning: false, deep: 0, tags: new Map(),
});

/** A wider price axis for a drag that starts at height y, so that the price in your hand sits exactly under the pointer. */
export function zoomFor(from: number, last: number, y: number, span: number, follows: boolean) {
  const at = ((from - last) / span) * HEIGHT;
  if (Math.abs(at) > HEIGHT / 2 - 1 && y * at > 0) return { mid: last, span: ((from - last) * HEIGHT) / y }; // parked at the end of the rail
  return follows ? { mid: last, span: Math.max(span, last * 0.04) } : null; // a real market is shown very close up
}

export const yOf = (v: View, price: number) => ((price - v.mid) / v.span) * HEIGHT;
/** Where wires and lines start. */
export const leftEdge = (v: View) => v.left + 0.35;
export const depthOf = (v: View, volume: number) => 0.34 + 2.3 * v.deep * Math.sqrt(volume / v.mostVolume);

export const still = () => matchMedia('(prefers-reduced-motion: reduce)').matches;
export const ease = (from: number, to: number, speed: number, dt: number) =>
  still() ? to : THREE.MathUtils.damp(from, to, speed, Math.min(dt, 0.1));

type Size = { width: number; height: number };
const point = new THREE.Vector3();
const matrix = new THREE.Matrix4();

/** Labels are plain DOM on top of the canvas: crisp text. The scene moves them every frame. `half` = half the label's width, to keep it on screen. */
export function tag(v: Pick<View, 'tags'>, camera: THREE.Camera, size: Size, key: string, at: [number, number, number] | null, text?: string, half = 0) {
  const el = v.tags.get(key);
  if (!el) return;
  el.style.visibility = at ? 'visible' : 'hidden';
  if (!at) return;
  point.set(...at).project(camera);
  const x = ((point.x + 1) / 2) * size.width;
  el.style.transform = `translate(${half ? Math.max(half, Math.min(size.width - half, x)) : x}px, ${((1 - point.y) / 2) * size.height}px)`;
  if (text === undefined) return;
  const slot = el.querySelector('[data-text]');
  if (slot && slot.textContent !== text) slot.textContent = text;
}

/** The world x at which the horizontal line (y, z) crosses a screen column. Keeps labels on screen at any tilt. */
export function xAtPixel(camera: THREE.Camera, width: number, pixel: number, y: number, z: number) {
  const m = matrix.multiplyMatrices(camera.projectionMatrix, camera.matrixWorldInverse).elements;
  const t = (pixel / width) * 2 - 1;
  return (t * (m[7] * y + m[11] * z + m[15]) - (m[4] * y + m[8] * z + m[12])) / (m[0] - t * m[3]);
}
