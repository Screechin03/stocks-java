import { useEffect, useState } from 'react';
import { api, type SpeedReport } from './api';
import { Columns } from './Columns';
import { Journey } from './Journey';
import { Load, type LoadTest } from './Load';
import { amount, niceCeil } from './numbers';

interface Tests { now: LoadTest; first: LoadTest; engine: { match: number } }

/** Numbers that bench/run.sh measured and wrote down. Missing after a fresh checkout, and that is fine. */
async function loadTests(): Promise<Tests | null> {
  const files = await Promise.all(['load-test', 'load-test-first', 'engine-test'].map((f) =>
    fetch(`/${f}.json`).then((r) => (r.ok && r.headers.get('content-type')?.includes('json') ? r.json() : null)).catch(() => null)));
  return files.every(Boolean) ? { now: files[0], first: files[1], engine: files[2] } : null;
}

const NONE = Array<number>(60).fill(0);
const sum = (values: number[]) => values.reduce((a, b) => a + b, 0);

export function Speed() {
  const [report, setReport] = useState<SpeedReport | null>(null);
  const [tests, setTests] = useState<Tests | null>(null);
  const [problem, setProblem] = useState('');

  useEffect(() => {
    void loadTests().then(setTests);
    const load = () => api.speed().then((r) => { setReport(r); setProblem(''); }, (e: Error) => setProblem(e.message));
    void load();
    const again = setInterval(() => { if (!document.hidden) void load(); }, 1000);
    return () => clearInterval(again);
  }, []);

  const orders = report?.ordersPerSecond ?? NONE;
  const trades = report?.tradesPerSecond ?? NONE;
  const pace = sum(orders) / orders.length;
  const most = Math.max(0, ...(tests?.now.steps ?? []).filter((s) => s.keepsUp).map((s) => s.rate));
  const top = niceCeil(Math.max(...orders, ...trades)); // the same scale, so the two can be compared

  return (
    <main className="page speed">
      <Journey report={report} problem={problem} />

      <section className="minute">
        <h2>The last minute</h2>
        <p>Not every order becomes a trade at once. Many wait in the book until somebody accepts their price.</p>
        <div>
          <div>
            <h3>Orders <span>{report ? `${amount(sum(orders))}, or ${pace.toFixed(1)} per second` : 'Counting'}</span></h3>
            <Columns values={orders} unit="orders" top={top} />
          </div>
          <div>
            <h3>Trades <span>{report ? `${amount(sum(trades))}, or ${(sum(trades) / trades.length).toFixed(1)} per second` : 'Counting'}</span></h3>
            <Columns values={trades} unit="trades" top={top} />
          </div>
        </div>
      </section>

      {tests && (
        <section className="load">
          <h2>It keeps up with {most} orders per second</h2>
          <p>
            A load test sends orders at a fixed pace, whether or not the earlier ones were answered. The first version stored every
            result in its own database transaction and fell behind at {tests.first.steps.find((s) => !s.keepsUp)?.rate ?? 'the end'}.
            Now results are stored in groups. Afterwards the books are checked: {tests.now.booksOk ? 'not a rupee was missing.' : 'they did not add up!'}
          </p>
          <Load now={tests.now} first={tests.first} today={pace} />
          <p className="note">
            Measured on {new Date(tests.now.at).toLocaleDateString('en-IN', { day: 'numeric', month: 'long', year: 'numeric' })} on one laptop that ran
            everything at once: both databases, Kafka, the services and the test itself. The engine alone matches {amount(tests.engine.match)} orders
            per second on one processor core, so it is never what you wait for.
          </p>
        </section>
      )}
    </main>
  );
}
