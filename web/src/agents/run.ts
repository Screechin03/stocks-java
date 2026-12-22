import { useEffect, useRef, useState } from 'react';
import { api, ApiError, type AgentEvent, type AgentRun, type RunStage } from '../api';

export const OVER: RunStage[] = ['DONE', 'FAILED', 'CANCELLED', 'REJECTED'];

/**
 * Follows one run: asks every second for what is new (?after=n) until it is over. Events add up here; the rest of the
 * run is replaced by the latest answer. The id is kept for the session, so a reload picks the run up again.
 */
export function useRun<R>(key: string) {
  const [id, setId] = useState<string | null>(() => sessionStorage.getItem(key));
  const [run, setRun] = useState<AgentRun<R> | null>(null);
  const [events, setEvents] = useState<AgentEvent[]>([]);
  const [lost, setLost] = useState<string | null>(null);
  const after = useRef(0);

  useEffect(() => {
    if (!id) return;
    sessionStorage.setItem(key, id);
    let stop = false;
    let timer = 0;
    const tick = async () => {
      try {
        const r = await api.agentRun<R>(id, after.current);
        if (stop) return;
        after.current = r.eventCount;
        if (r.events.length) setEvents((e) => [...e, ...r.events]);
        setRun(r);
        setLost(null);
        if (!OVER.includes(r.stage)) timer = window.setTimeout(tick, 1000);
      } catch (e) {
        if (stop) return;
        if (e instanceof ApiError && e.status === 404) {
          sessionStorage.removeItem(key);
          setLost('That run is gone: agent-service was restarted.');
          setId(null);
        } else {
          timer = window.setTimeout(tick, 3000);
        }
      }
    };
    void tick();
    return () => { stop = true; clearTimeout(timer); };
  }, [id, key]);

  const follow = (r: AgentRun<R>) => {
    after.current = 0;
    setEvents([]);
    setRun(r);
    setId(r.id);
  };
  const forget = () => {
    sessionStorage.removeItem(key);
    after.current = 0;
    setEvents([]);
    setRun(null);
    setId(null);
  };
  /** After approve or cancel: the stage changed, and polling must start again if it had stopped. */
  const refresh = (r: AgentRun<R>) => {
    setRun((now) => ({ ...r, events: [], eventCount: now?.eventCount ?? 0 }));
    setId(null);
    queueMicrotask(() => setId(r.id));
  };
  return { run, events, lost, follow, forget, refresh };
}

export const STAGES: Record<RunStage, string> = {
  THINKING: 'Thinking', AWAITING_APPROVAL: 'Waiting for you', RUNNING: 'Running', DEBRIEFING: 'Writing the debrief',
  DONE: 'Done', FAILED: 'Stopped', CANCELLED: 'Cancelled', REJECTED: 'Rejected',
};

/** "Crossover 10 / 50" from the agent's tool arguments. */
export function ruleName(type: string, first: number, second: number) {
  switch (type?.toUpperCase()) {
    case 'CROSSOVER': return `Crossover ${first} / ${second}`;
    case 'DIP': return `Dip ${second}% below the ${first}-bar average`;
    case 'BREAKOUT': return `Breakout ${first} / ${second}`;
    default: return `${type} ${first} / ${second}`;
  }
}
