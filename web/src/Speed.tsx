import { useEffect, useState } from 'react';
import { clockSeconds, num } from './analytics/format';
import { api, type SpeedReport } from './api';
import { Export, LineChart } from './charts';
import { Columns } from './Columns';
import { iso } from './csv';
import { Journey, STEPS } from './Journey';
import { Load, type LoadTest } from './Load';
import { amount, ms, niceCeil } from './numbers';

interface Tests { now: LoadTest; first: LoadTest; engine: { match: number } }

/** Numbers that bench/run.sh measured and wrote down. Missing after a fresh checkout, and that is fine. */
async function loadTests(): Promise<Tests | null> {
  const files = await Promise.all(['load-test', 'load-test-first', 'engine-test'].map((f) =>
    fetch(`/${f}.json`).then((r) => (r.ok && r.headers.get('content-type')?.includes('json') ? r.json() : null)).catch(() => null)));
  return files.every(Boolean) ? { now: files[0], first: files[1], engine: files[2] } : null;
}

const NONE = Array<number>(60).fill(0);
/** One reading a second while the page is open: how long a whole order took. */
interface Reading { at: number; p50: number; p99: number; rate: number }
const KEEP = 600;

const sum = (values: number[]) => values.reduce((a, b) => a + b, 0);

export function Speed() {
  const [report, setReport] = useState<SpeedReport | null>(null);
  const [tests, setTests] = useState<Tests | null>(null);
  const [problem, setProblem] = useState('');
  const [readings, setReadings] = useState<Reading[]>([]);

  useEffect(() => {
    void loadTests().then(setTests);
    const load = () => api.speed().then((r) => {
      setReport(r);
      setProblem('');
      const total = r.stages.find((s) => s.stage === 'TOTAL');
      if (total) setReadings((list) => [...list.slice(-KEEP), { at: Date.now(), p50: total.p50, p99: total.p99, rate: sum(r.ordersPerSecond) / r.ordersPerSecond.length }]);
    }, (e: Error) => setProblem(e.message));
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
    <div className="analytics-view speed">
      <Journey report={report} problem={problem} />

      <section className="minute">
        <div className="head">
          <h2>The last minute</h2>
          <Export name="last-minute" rows={() => [['seconds_ago', 'orders', 'trades'], ...orders.map((o, i) => [orders.length - i, o, trades[i]])]} />
        </div>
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

      <section className="panel queues">
        <div className="head">
          <h2>Queues inside the exchange</h2>
          <Export name="stages" rows={() => [['stage', 'orders', 'p50_ms', 'p99_ms', 'inside_now'],
            ...(report?.stages ?? []).map((s) => [s.stage, s.count, s.p50 / 1000, s.p99 / 1000, (pace * s.p50) / 1e6])]} />
        </div>
        <p>
          Little's law: orders inside a part = orders arriving per second times seconds each spends there. It holds for any system that keeps up,
          a bank counter or a matching engine. When arrivals get close to what a part can do, waiting time does not grow a little: it explodes.
        </p>
        {report ? (
          <div className="scroll">
            <table>
              <thead><tr><th>Part</th><th>Usually</th><th>99 of 100 within</th><th>Tail, p99 over p50</th><th>Inside at {num(pace, 1)} a second</th></tr></thead>
              <tbody>
                {STEPS.map((step) => {
                  const s = report.stages.find((x) => x.stage === step.stage);
                  return s && (
                    <tr key={s.stage}>
                      <th scope="row">{step.name} <small>{step.who}</small></th>
                      <td>{ms(s.p50)}</td><td>{ms(s.p99)}</td><td>{num(s.p99 / Math.max(1, s.p50), 1)} times</td>
                      <td>{num((pace * s.p50) / 1e6, 3)} orders</td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        ) : <p className="empty">Measuring.</p>}
        <h3>A whole order, second by second <span>recorded while this page is open</span></h3>
        <LineChart label="Order time" height={160} x={readings.map((r) => r.at)} xFormat={clockSeconds} format={(v) => ms(v)} zero
          series={[{ name: 'Usually', tone: 'ink', values: readings.map((r) => r.p50) }, { name: '99 of 100 within', tone: 'grey', dash: true, values: readings.map((r) => r.p99) }]} />
        <Export name="order-times" rows={() => [['time', 'p50_ms', 'p99_ms', 'orders_per_second'], ...readings.map((r) => [iso(r.at), r.p50 / 1000, r.p99 / 1000, r.rate])]} />
        <p className="note">A long tail, p99 far above p50, usually means waiting in a queue, not slow work: a few orders arrive just behind a batch.</p>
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
    </div>
  );
}
