import { useSyncExternalStore } from 'react';

export const PAGES = { trade: 'Trade', options: 'Options', strategies: 'Strategies', rewind: 'Rewind', analytics: 'Analytics' } as const;
export type Page = keyof typeof PAGES;

const read = (): Page => {
  const name = location.hash.slice(1) === 'speed' ? 'analytics' : location.hash.slice(1); // the old address still works
  return name in PAGES ? (name as Page) : 'trade';
};
const watch = (changed: () => void) => {
  addEventListener('hashchange', changed);
  return () => removeEventListener('hashchange', changed);
};
/** The page is in the address (#analytics), so Back, reload and bookmarks work without a router library. */
export const usePage = () => useSyncExternalStore(watch, read);

export function Header({ user, onLeave }: { user: string; onLeave: () => void }) {
  const page = usePage();
  return (
    <header>
      <h1>Tilt</h1>
      <nav className="pages" aria-label="Pages">
        {(Object.keys(PAGES) as Page[]).map((p) => (
          <a key={p} href={`#${p}`} aria-current={p === page ? 'page' : undefined}>{PAGES[p]}</a>
        ))}
      </nav>
      <div className="who">
        <span>{user}</span>
        <button className="link" onClick={onLeave}>Log out</button>
      </div>
    </header>
  );
}
