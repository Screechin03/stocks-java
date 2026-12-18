import { describe, expect, it } from 'vitest';
import { HEIGHT, zoomFor } from './view';

describe('the price axis while dragging', () => {
  const priceAt = (y: number, zoom: { mid: number; span: number }) => zoom.mid + (y / HEIGHT) * zoom.span;

  it('a clamp parked at the end of the rail keeps its price when you grab it, and rises when you pull it up', () => {
    const zoom = zoomFor(344_000, 350_000, -7.4, 7_700, false)!;
    expect(priceAt(-7.4, zoom)).toBeCloseTo(344_000);
    expect(priceAt(-6, zoom)).toBeGreaterThan(344_000);
    expect(priceAt(-6, zoom)).toBeLessThan(350_000);
  });
  it('the same at the top', () => {
    const zoom = zoomFor(361_000, 350_000, 7.5, 7_700, false)!;
    expect(priceAt(7.5, zoom)).toBeCloseTo(361_000);
    expect(priceAt(6, zoom)).toBeLessThan(361_000);
  });
  it('changes nothing for a price that is in view', () => {
    expect(zoomFor(351_000, 350_000, 2, 7_700, false)).toBeNull();
  });
  it('steps back on a real market, where normally only a sliver of prices is shown', () => {
    expect(zoomFor(2_570_000, 2_570_000, 0.3, 6_400, true)).toEqual({ mid: 2_570_000, span: 102_800 });
  });
});
