import { useEffect, useRef } from 'react';
import type { AgentEvent } from '../api';
import { ruleName } from './run';

export const AGENTS: Record<string, string> = { researcher: 'Researcher', skeptic: 'Skeptic', planner: 'Planner', risk: 'Risk officer' };
/** The agents whose job is to doubt the other one: drawn on a darker plate, so the two voices are easy to tell apart. */
const CRITICS = new Set(['skeptic', 'risk']);

/** What a tool call means, in words. */
function describe(name: string, args: string) {
  let a: Record<string, unknown> = {};
  try { a = JSON.parse(args) as Record<string, unknown>; } catch { /* shown as is */ }
  const rule = () => ruleName(String(a.type), Number(a.first), Number(a.second));
  switch (name) {
    case 'backtest': return `Tests ${rule()}`;
    case 'halves': return `Checks both halves of the research period for ${rule()}`;
    case 'submit': return `Submits ${rule()}`;
    case 'verdict': return a.accept ? 'Accepts' : 'Objects';
    case 'markets': return 'Looks at our markets';
    case 'economy': return 'Looks at the economy';
    case 'recentMoves': return `Looks at how ${String(a.symbol)} moved lately`;
    case 'propose': return 'Proposes a plan';
    default: return `Calls ${name}`;
  }
}

const clean = (text: string) => text.replace(/^"|"$/g, '').replace(/\\n/g, '\n').replace(/\\"/g, '"');

/** The agents' work as it happens: who thinks what, what they do, and what they got back. Newest at the bottom. */
export function Log({ events, busy }: { events: AgentEvent[]; busy: boolean }) {
  const box = useRef<HTMLOListElement>(null);
  const shown = events.filter((e) => e.type !== 'trial' && e.type !== 'step');
  // Follow the newest line inside the log only; the page itself never jumps while you read elsewhere.
  useEffect(() => { const b = box.current; if (b) b.scrollTop = b.scrollHeight; }, [shown.length, busy]);
  let speaker: string | null = null;
  return (
    <ol className="agentlog" aria-live="polite" ref={box}>
      {shown.map((e) => {
        const who = e.who && AGENTS[e.who];
        const turn = !!who && e.who !== speaker; // name the agent when the turn passes to it
        if (e.who) speaker = e.who;
        const list = Array.isArray(e.data) ? (e.data as unknown[]).filter((x): x is string => typeof x === 'string') : [];
        return (
          <li key={e.n} className={`${e.type}${e.who && CRITICS.has(e.who) ? ' critic' : ''}`}>
            <time>{new Date(e.at).toLocaleTimeString('en-IN', { hour: '2-digit', minute: '2-digit', second: '2-digit' })}</time>
            <div>
              {turn && <b className="who">{who}</b>}
              {e.type === 'thought' && <p>{e.text}</p>}
              {e.type === 'note' && <p className="note">{e.text}</p>}
              {e.type === 'note' && list.length > 0 && <ul>{list.map((x) => <li key={x}>{x}</li>)}</ul>}
              {e.type === 'tool' && <p className="call">{describe(e.text, String(e.data ?? ''))}</p>}
              {e.type === 'result' && (
                <details>
                  <summary>What it got back</summary>
                  <p>{clean(e.text)}</p>
                </details>
              )}
            </div>
          </li>
        );
      })}
      {busy && <li className="thinking"><span /><p>Thinking</p></li>}
    </ol>
  );
}
