import { describe, expect, it } from 'vitest';
import type { Stage, StageTimes } from './api';
import { lineUp, partAt, percent, slowdown } from './way';

const time = (stage: Stage, p50: number, count = 5): StageTimes => ({ stage, count, p50, p99: p50 * 3 });
const order: Stage[] = ['RESERVE', 'SAVE', 'MATCH'];

describe('the way of an order', () => {
  it('lays the steps end to end, whatever order they come in', () => {
    const parts = lineUp(order, [time('MATCH', 10), time('RESERVE', 60), time('SAVE', 30), time('TOTAL', 999)]);
    expect(parts.map((p) => [p.stage, p.from, p.share])).toEqual([['RESERVE', 0, 0.6], ['SAVE', 0.6, 0.3], ['MATCH', expect.closeTo(0.9), 0.1]]);
  });
  it('is empty as long as nothing was measured', () => {
    expect(lineUp(order, [])).toEqual([]);
    expect(lineUp(order, [time('SAVE', 0, 0)])).toEqual([]);
  });
  it('knows where an order is', () => {
    const parts = lineUp(order, [time('RESERVE', 60), time('SAVE', 30), time('MATCH', 10)]);
    expect([0, 0.59, 0.61, 1].map((at) => partAt(parts, at).stage)).toEqual(['RESERVE', 'RESERVE', 'SAVE', 'MATCH']);
  });
  it('plays it slowly enough to follow, and never for long', () => {
    expect(slowdown(31_000)).toBe(200);
    expect(slowdown(68_000)).toBe(100);
    expect(slowdown(30_000_000)).toBe(1);
  });
  it('never calls a small share zero', () => {
    expect([0.44, 0.0002, 0].map(percent)).toEqual(['44%', 'under 1%', '0%']);
  });
});
