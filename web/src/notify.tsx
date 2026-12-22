import { useEffect, useSyncExternalStore } from 'react';

/**
 * A short line saying what a click just did, for actions whose effect isn't on screen yet (a price shock, a rule
 * started, an order sent). One store for the whole app: any component calls notify(), <Notices /> shows them.
 */
interface Notice { id: number; text: string; problem: boolean }

let notices: Notice[] = [];
let next = 1;
const listeners = new Set<() => void>();
const changed = () => listeners.forEach((l) => l());

export function notify(text: string, problem = false) {
  notices = [...notices, { id: next++, text, problem }].slice(-3); // the newest three; older ones are in the page's history
  changed();
}

function dismiss(id: number) {
  notices = notices.filter((n) => n.id !== id);
  changed();
}

const subscribe = (l: () => void) => { listeners.add(l); return () => listeners.delete(l); };

export function Notices() {
  const shown = useSyncExternalStore(subscribe, () => notices);
  return (
    <div className="notices" role="status" aria-live="polite">
      {shown.map((n) => <Item key={n.id} notice={n} />)}
    </div>
  );
}

function Item({ notice }: { notice: Notice }) {
  useEffect(() => {
    const t = setTimeout(() => dismiss(notice.id), notice.problem ? 7000 : 4000);
    return () => clearTimeout(t);
  }, [notice]);
  return (
    <p data-problem={notice.problem || undefined}>
      <span>{notice.text}</span>
      <button aria-label="Close" onClick={() => dismiss(notice.id)}>Close</button>
    </p>
  );
}
