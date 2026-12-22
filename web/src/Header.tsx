import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { Icon, type IconName } from './icons';

export const PAGES = { trade: 'Trade', options: 'Options', strategies: 'Strategies', rewind: 'Rewind', analytics: 'Analytics', agents: 'Agents' } as const;
export type Page = keyof typeof PAGES;

/** On a phone: four pages at the thumb, the rest behind More. Five is the most a bottom bar holds at a usable size. */
const AT_HAND: Page[] = ['trade', 'options', 'strategies', 'analytics'];
const MORE: Page[] = ['rewind', 'agents'];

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
      <TabBar page={page} />
    </header>
  );
}

/** The bottom bar, shown on phones only (CSS). The top row of pages is hidden there, so there is one set of links. */
function TabBar({ page }: { page: Page }) {
  const [open, setOpen] = useState(false);
  const sheet = useRef<HTMLDivElement>(null);
  const moreButton = useRef<HTMLButtonElement>(null);
  const elsewhere = MORE.includes(page);

  useEffect(() => setOpen(false), [page]);
  useEffect(() => {
    if (!open) return;
    sheet.current?.querySelector<HTMLElement>('a')?.focus();
    const key = (e: KeyboardEvent) => {
      if (e.key !== 'Escape') return;
      setOpen(false);
      moreButton.current?.focus();
    };
    addEventListener('keydown', key);
    return () => removeEventListener('keydown', key);
  }, [open]);

  return (
    <>
      <nav className="tabbar" aria-label="Pages on a phone">
        {AT_HAND.map((p) => (
          <a key={p} href={`#${p}`} aria-current={p === page ? 'page' : undefined}>
            <Icon name={p as IconName} />
            <span>{PAGES[p]}</span>
          </a>
        ))}
        <button ref={moreButton} aria-expanded={open} aria-controls="more-pages" data-current={elsewhere || undefined} onClick={() => setOpen((o) => !o)}>
          <Icon name="more" />
          <span>{elsewhere ? PAGES[page] : 'More'}</span>
        </button>
      </nav>
      {open && (
        <>
          <button className="scrim" aria-label="Close the menu" onClick={() => setOpen(false)} />
          <div className="sheet" id="more-pages" ref={sheet}>
            {MORE.map((p) => (
              <a key={p} href={`#${p}`} aria-current={p === page ? 'page' : undefined}>
                <b>{PAGES[p]}</b>
                <small>{p === 'rewind' ? 'Replay the order book around a past order.' : 'AI agents that research rules and direct the market.'}</small>
              </a>
            ))}
          </div>
        </>
      )}
    </>
  );
}
