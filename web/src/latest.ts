import { useEffect, useState } from 'react';

/** The newest answer wins. Without this, a slow old answer could overwrite the one for the setting you are looking at. */
export function useLatest<T>(ask: (() => Promise<T>) | null, wait: number, deps: unknown[]) {
  const [state, setState] = useState<{ value: T | null; error: string; busy: boolean }>({ value: null, error: '', busy: true });
  useEffect(() => {
    if (!ask) return;
    let current = true;
    setState((s) => ({ ...s, busy: true }));
    const t = setTimeout(() => {
      ask().then(
        (value) => { if (current) setState({ value, error: '', busy: false }); },
        (e: Error) => { if (current) setState((s) => ({ ...s, error: e.message, busy: false })); },
      );
    }, wait);
    return () => { current = false; clearTimeout(t); };
    // eslint-disable-next-line -- `ask` is made of exactly these
  }, deps);
  return state;
}
