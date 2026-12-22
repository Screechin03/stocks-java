import type { Stage, StageTimes } from './api';

/** One step of an order's way, as a piece of a line from 0 to 1. */
export interface Part { stage: Stage; from: number; share: number }

/** Lays the typical time of every step end to end. Steps that nobody measured yet are left out. */
export function lineUp(order: Stage[], times: StageTimes[]): Part[] {
  const typical = order.map((stage) => ({ stage, time: times.find((t) => t.stage === stage && t.count)?.p50 ?? 0 }));
  const sum = typical.reduce((a, t) => a + t.time, 0);
  if (!sum) return [];
  let from = 0;
  return typical.filter((t) => t.time > 0).map(({ stage, time }) => {
    const part = { stage, from, share: time / sum };
    from += part.share;
    return part;
  });
}

/** The step that an order is in when it has done this much of its way. */
export const partAt = (parts: Part[], done: number) => parts.findLast((p) => p.from <= done) ?? parts[0];

/** How much slower to play it, so that people can follow: a round factor that takes 3 to 8 seconds. */
export const slowdown = (micros: number) => [1000, 500, 200, 100, 50, 20, 10, 5, 2, 1].find((f) => (micros / 1e6) * f <= 8) ?? 1;

/** "44%", and "under 1%" instead of a zero that isn't one. */
export const percent = (share: number) => (share > 0 && share < 0.01 ? 'under 1%' : `${Math.round(share * 100)}%`);
