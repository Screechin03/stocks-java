import * as THREE from 'three';
import { describe, expect, it, vi } from 'vitest';
import { awake, glide, newTurn, orbit, speedOf, turnBy } from './turn';

vi.stubGlobal('matchMedia', () => ({ matches: false }));
const limits = { yaw: [-1.3, 1.3] as [number, number], pitch: [0.3, 1.3] as [number, number] };
const camera = new THREE.PerspectiveCamera(26, 1.5, 1, 300);
camera.up.set(0, 0, 1); // as useStudio does
/** where a point of the board is on a 1200 x 800 screen */
const onScreen = (p: [number, number, number]) => {
  const v = new THREE.Vector3(...p).project(camera);
  return { x: ((v.x + 1) / 2) * 1200, y: ((1 - v.y) / 2) * 800 };
};

describe('turning a board', () => {
  const near: [number, number, number] = [0, -10, 0];
  const drag = (dx: number, dy: number) => {
    const t = newTurn(0, 0.8);
    orbit(camera, t, 73, [0, 0, 0]);
    const before = onScreen(near);
    turnBy(t, dx, dy, speedOf({ clientHeight: 800 } as HTMLCanvasElement, 26, 73, 10), limits);
    t.yaw = t.wantYaw; t.pitch = t.wantPitch;
    orbit(camera, t, 73, [0, 0, 0]);
    const after = onScreen(near);
    return { x: after.x - before.x, y: after.y - before.y };
  };
  it('follows the hand: right goes right, down goes down', () => {
    expect(drag(60, 0).x).toBeGreaterThan(0);
    expect(drag(-60, 0).x).toBeLessThan(0);
    expect(drag(0, 40).y).toBeGreaterThan(0);
  });
  it('moves the near edge about as far as the pointer', () => {
    expect(drag(60, 0).x).toBeGreaterThan(50);
    expect(drag(60, 0).x).toBeLessThan(75);
  });
  it('turns back at once after pushing against the end', () => {
    const t = newTurn(0, 0.8);
    turnBy(t, 5000, 0, 0.005, limits);
    expect(t.wantYaw).toBe(-1.3);
    turnBy(t, -10, 0, 0.005, limits);
    expect(t.wantYaw).toBeCloseTo(-1.25);
  });
  it('steps back so that no corner is ever cut off', () => {
    for (const [yaw, pitch] of [[0, 0.8], [-0.5, 0.82], [1.3, 0.35], [-1.35, 1.35]]) {
      orbit(camera, newTurn(yaw, pitch), 73, [0, 0, 2.6], [14, 26]);
      for (const x of [-14, 14]) for (const y of [-26, 26]) {
        const p = new THREE.Vector3(x, y, -1).project(camera);
        expect(Math.max(Math.abs(p.x), Math.abs(p.y))).toBeLessThan(0.95);
      }
    }
  });
  it('glides without a jump, also after a pause', () => {
    const t = newTurn(0, 0.8);
    t.wantYaw = 1;
    glide(t, awake(30)); // the scene had slept for half a minute
    expect(t.yaw).toBeLessThan(0.2);
    let frames = 1;
    while (glide(t, 1 / 60) && frames < 200) frames++;
    expect(t.yaw).toBe(1);
    expect(frames).toBeLessThan(60);
  });
});
