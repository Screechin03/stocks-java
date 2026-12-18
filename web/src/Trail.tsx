/** The last half hour as a line. The price is written next to it, so it is decoration for a screen reader. */
export function Trail({ prices, last }: { prices: number[]; last: number }) {
  const all = last ? [...prices.slice(0, -1), last] : prices;
  if (all.length < 3) return <span className="trail" />;
  const low = Math.min(...all);
  const span = Math.max(...all) - low || 1;
  const points = all.map((p, i) => `${((i / (all.length - 1)) * 52 + 1).toFixed(1)},${(23 - ((p - low) / span) * 20).toFixed(1)}`).join(' ');
  return <svg className="trail" viewBox="0 0 54 26" aria-hidden="true"><polyline points={points} /></svg>;
}
