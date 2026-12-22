import { session } from '../api';

/**
 * What a player did in the Lab, kept in this browser (localStorage), per user. The exchange stores
 * orders and trades; this keeps the rest, so progress survives a reload. Another browser starts empty.
 */
export interface Entry { at: number; kind: 'dials' | 'shock' | 'economy' | 'scenario'; symbol?: string; data: Record<string, number | string | boolean> }

const key = () => `tilt.journal.${session.load()?.username ?? 'guest'}`;
const KEEP = 2000;

export function readJournal(): Entry[] {
  try { return JSON.parse(localStorage.getItem(key()) ?? '[]') as Entry[]; } catch { return []; }
}

export function write(entry: Omit<Entry, 'at'>) {
  const all = [...readJournal(), { ...entry, at: Date.now() }].slice(-KEEP);
  localStorage.setItem(key(), JSON.stringify(all));
  return all;
}
