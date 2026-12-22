import { useEffect, useState } from 'react';
import { Lab } from './analytics/Lab';
import { MarketView } from './analytics/MarketView';
import { PortfolioView } from './analytics/PortfolioView';
import { You } from './analytics/You';
import { api, type Instrument } from './api';
import { Speed } from './Speed';

const VIEWS = {
  you: { name: 'You', line: 'How well you trade: your wealth against the index, your risk, your report card and the skills you have practised.' },
  portfolio: { name: 'Portfolio', line: 'How to split money between markets: the efficient frontier, where your risk comes from, and a trading day of possible futures.' },
  market: { name: 'Market', line: 'What professionals read in a market: the shape of returns, volatility, liquidity, the order book and order flow.' },
  lab: { name: 'Lab', line: 'Turn the forces behind a market and the economy, and watch spreads, depth, volume and option prices answer.' },
  exchange: { name: 'Exchange', line: 'How fast the exchange itself is, where an order waits, and why queues decide the tail.' },
} as const;
type View = keyof typeof VIEWS;

/** Five views from beginner to quant. The chosen one is kept for the session. */
export function Analytics() {
  const [view, setView] = useState<View>(() => {
    const kept = sessionStorage.getItem('analytics.view');
    return kept && kept in VIEWS ? (kept as View) : 'you'; // a view that no longer exists falls back to You
  });
  const [instruments, setInstruments] = useState<Instrument[] | null>(null);
  useEffect(() => sessionStorage.setItem('analytics.view', view), [view]);
  useEffect(() => { api.instruments().then(setInstruments, () => setInstruments([])); }, []);

  return (
    <main className="page analytics">
      <div className="intro">
        <h2>Analytics</h2>
        <nav className="switch" aria-label="Views">
          {(Object.keys(VIEWS) as View[]).map((v) => (
            <button key={v} aria-pressed={v === view} onClick={() => setView(v)}>{VIEWS[v].name}</button>
          ))}
        </nav>
        <p>{VIEWS[view].line}</p>
      </div>
      {view === 'you' && <You />}
      {view === 'exchange' && <Speed />}
      {(view === 'market' || view === 'lab' || view === 'portfolio') && (instruments === null ? <p className="empty">Loading markets.</p>
        : view === 'market' ? <MarketView instruments={instruments} /> : view === 'lab' ? <Lab instruments={instruments} /> : <PortfolioView instruments={instruments} />)}
    </main>
  );
}
