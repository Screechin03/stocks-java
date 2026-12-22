import { useEffect, useState } from 'react';
import { DirectorView } from './agents/DirectorView';
import { Research } from './agents/Research';
import { api, type Instrument } from './api';

const VIEWS = {
  research: { name: 'Strategy researcher', line: 'Two agents. One tests trading rules on real history, the other doubts its choice, and code judges the result on prices neither saw.' },
  director: { name: 'Market director', line: 'Two agents. One plans the event you describe, the other checks it for risk. You approve it, and a debrief explains what the markets did.' },
} as const;
type View = keyof typeof VIEWS;

/** Two Gemini agents. They act through the same API as you, with your login, and every step they take is shown. */
export function Agents() {
  const [view, setView] = useState<View>(() => (sessionStorage.getItem('agents.view') as View | null) ?? 'research');
  const [status, setStatus] = useState<{ ready: boolean; model: string } | null>(null);
  const [instruments, setInstruments] = useState<Instrument[] | null>(null);
  useEffect(() => sessionStorage.setItem('agents.view', view), [view]);
  useEffect(() => {
    api.agentStatus().then(setStatus, () => setStatus({ ready: false, model: '' }));
    api.instruments().then(setInstruments, () => setInstruments([]));
  }, []);

  return (
    <main className="page analytics agents">
      <div className="intro">
        <h2>Agents</h2>
        <nav className="switch" aria-label="Agents">
          {(Object.keys(VIEWS) as View[]).map((v) => <button key={v} aria-pressed={v === view} onClick={() => setView(v)}>{VIEWS[v].name}</button>)}
        </nav>
        <p>{VIEWS[view].line} {status?.ready && <span className="model">Thinking with {status.model}.</span>}</p>
      </div>
      {status && !status.ready && (
        <p className="banner" role="status">
          The agents need a Gemini API key. In the terminal that runs the exchange, set <code>GEMINI_API_KEY</code>, then run <code>./dev.sh restart agent-service</code>.
          Everything else on the exchange works without it.
        </p>
      )}
      {view === 'research' && (instruments === null ? <p className="empty">Loading markets.</p> : <Research instruments={instruments} ready={!!status?.ready} />)}
      {view === 'director' && <DirectorView ready={!!status?.ready} />}
    </main>
  );
}
