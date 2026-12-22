export type Cell = string | number | null | undefined;

/** RFC 4180: commas, quotes and line breaks inside a cell are quoted. Numbers are written in full, without grouping. */
export function toCsv(rows: Cell[][]) {
  const cell = (v: Cell) => {
    if (v === null || v === undefined || (typeof v === 'number' && !Number.isFinite(v))) return '';
    // A text starting with = or @ is a formula to a spreadsheet: a leading ' keeps it text (CSV injection).
    const s = typeof v === 'string' && /^[=@\t\r]/.test(v) ? `'${v}` : String(v);
    return /[",\r\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s;
  };
  return rows.map((r) => r.map(cell).join(',')).join('\r\n') + '\r\n';
}

/** Saves a file from the browser, without a server. The name gets today's date, so downloads don't overwrite each other. */
export function download(name: string, rows: Cell[][]) {
  const stamp = new Date().toISOString().slice(0, 16).replace(/[T:]/g, '-');
  const url = URL.createObjectURL(new Blob(['\uFEFF' + toCsv(rows)], { type: 'text/csv;charset=utf-8' })); // BOM: Excel reads ₹ right
  const a = document.createElement('a');
  a.href = url;
  a.download = `tilt-${name}-${stamp}.csv`;
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

/** Paise to rupees with two decimals, as a plain number for a spreadsheet. */
export const rupees = (paise: number | null | undefined) => (paise === null || paise === undefined ? null : (paise / 100).toFixed(2));
export const iso = (ms: number | string) => new Date(ms).toISOString();
