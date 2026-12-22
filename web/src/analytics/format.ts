const MINUS = '\u2212';
const sign = (v: number) => (v < 0 ? MINUS : '');

/** Fractions as percentages: 0.0123 = 1.23%. "not yet" where there are too few numbers to say. */
export const pct = (v: number, digits = 2) => (Number.isFinite(v) ? `${sign(v)}${Math.abs(v * 100).toFixed(digits)}%` : 'not yet');
export const signedPct = (v: number, digits = 2) => (Number.isFinite(v) && v > 0 ? `+${pct(v, digits)}` : pct(v, digits));
export const num = (v: number, digits = 2) => (Number.isFinite(v) ? `${sign(v)}${Math.abs(v).toFixed(digits)}` : 'not yet');
export const bps = (v: number) => (Number.isFinite(v) ? `${num(v, 1)} bp` : 'not yet');
export const clock = (ms: number) => new Date(ms).toLocaleTimeString('en-IN', { hour: '2-digit', minute: '2-digit', hour12: false });
export const clockSeconds = (ms: number) =>
  new Date(ms).toLocaleTimeString('en-IN', { hour: '2-digit', minute: '2-digit', second: '2-digit', hour12: false });
export const duration = (seconds: number) => {
  if (!Number.isFinite(seconds)) return 'not yet';
  if (seconds < 90) return `${Math.round(seconds)} s`;
  if (seconds < 5400) return `${Math.round(seconds / 60)} min`;
  return `${(seconds / 3600).toFixed(1)} h`;
};
