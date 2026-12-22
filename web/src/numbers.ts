/** @param micros microseconds */
export function ms(micros: number): string {
  const n = micros / 1000;
  if (n >= 1000) return `${(n / 1000).toFixed(1)} s`;
  return `${n >= 10 ? Math.round(n) : n >= 1 ? n.toFixed(1) : n.toFixed(2)} ms`;
}

/** 16681016 → "16.7 million" */
export function amount(n: number): string {
  return n >= 1e6 ? `${(n / 1e6).toFixed(1)} million` : new Intl.NumberFormat('en-IN').format(Math.round(n));
}

/** The next round number: a top for an axis that people can read, without leaving half of the chart empty. */
export function niceCeil(n: number): number {
  if (n <= 0) return 1;
  const power = 10 ** Math.floor(Math.log10(n));
  return [1, 2, 3, 4, 5, 6, 8, 10].map((m) => Number((m * power).toPrecision(1))).find((v) => v >= n)!;
}
