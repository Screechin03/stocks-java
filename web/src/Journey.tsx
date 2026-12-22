import { useEffect, useRef, useState } from 'react';
import type { SpeedReport, Stage } from './api';
import { lineUp, partAt, percent, slowdown } from './way';
import { ms } from './numbers';
import { still } from './stage/view';

interface Step { stage: Stage; name: string; who: string; what: string; why: string; broken: string }

export const STEPS: Step[] = [
  {
    stage: 'RESERVE', name: 'Set the money aside', who: 'Ledger',
    what: 'The ledger checks what you have and reserves the most this order can cost, so you can’t spend the same rupee twice.',
    why: 'A call to another service, and a database that only answers once the reservation is safely on the disk.',
    broken: 'If the ledger is down, your order is refused right away. A reservation without an order is given back by itself.',
  },
  {
    stage: 'SAVE', name: 'Write the order down', who: 'Order service',
    what: 'The order and the message to the engine are stored together: either both are there, or neither.',
    why: 'One write to the disk. From here on your order can’t get lost.',
    broken: 'If this service stops halfway, neither is stored, and the money set aside is given back.',
  },
  {
    stage: 'LINE_UP', name: 'Join the queue', who: 'Kafka',
    what: 'The message goes into a queue. All orders for one market share a line, so who came first stays first.',
    why: 'Messages leave in groups. Yours may wait for the group before it.',
    broken: 'If the queue is down, the message stays in the database and is sent as soon as the queue is back.',
  },
  {
    stage: 'TRAVEL', name: 'Reach the engine', who: 'Kafka',
    what: 'The engine takes the message out of the queue into its memory.',
    why: 'Only the way there. The engine is always listening, so nothing has to be woken up.',
    broken: 'If the engine is down, orders wait in the queue. It carries on exactly where it stopped.',
  },
  {
    stage: 'MATCH', name: 'Find a partner', who: 'Matching engine',
    what: 'The best price comes first, and at the same price whoever waited longest. If nobody fits, your order waits in the book.',
    why: 'Everything is in memory and done by a single thread. No disk, no network, no waiting for others.',
    broken: 'If the engine crashes, it plays the queue again and arrives at the very same book.',
  },
  {
    stage: 'RETURN', name: 'Report back', who: 'Kafka, order service',
    what: 'The result goes through the queue once more and is stored, so you see it in your list.',
    why: 'Another way through the queue, and another write to the disk.',
    broken: 'If a result arrives twice, it still counts only once.',
  },
];
const ORDER = STEPS.map((s) => s.stage);

/** One order from your click to the result, drawn to scale. Press a step to read about it, or watch an order in slow motion. */
export function Journey({ report, problem }: { report: SpeedReport | null; problem: string }) {
  const [chosen, setChosen] = useState<Stage>('RESERVE');
  const [playing, setPlaying] = useState<{ parts: ReturnType<typeof lineUp>; micros: number; factor: number } | null>(null);
  const dot = useRef<HTMLElement>(null);
  const live = report?.stages ?? [];
  const of = (stage: Stage) => live.find((t) => t.stage === stage);
  const total = of('TOTAL');
  const measured = !!total?.count;
  const parts = playing?.parts ?? lineUp(ORDER, live); // while it plays, the line must not move
  const factor = playing?.factor ?? slowdown(total?.p50 ?? 0);
  const step = STEPS.find((s) => s.stage === chosen)!;
  const time = of(chosen);
  const share = parts.find((p) => p.stage === chosen)?.share ?? 0;

  useEffect(() => {
    if (!playing) return;
    const start = performance.now();
    const length = (playing.micros / 1000) * playing.factor;
    let frame = requestAnimationFrame(function tick(now) {
      const done = Math.min(1, Math.max(0, (now - start) / length));
      const part = partAt(playing.parts, done);
      // With reduced motion the dot goes from step to step instead of gliding.
      dot.current!.style.transform = `translateX(${(still() ? part.from : done) * 100}%)`;
      setChosen(part.stage);
      if (done < 1) frame = requestAnimationFrame(tick);
      else setPlaying(null);
    });
    return () => cancelAnimationFrame(frame);
  }, [playing]);

  return (
    <section className="way">
      <div className="intro">
        <h2>{measured ? <>An order takes <span>{ms(total!.p50)}</span></> : report ? 'Waiting for the first order' : 'Measuring'}</h2>
        <p>{measured
          ? `From arriving here to a stored result, in the middle of all orders of the last minute. 99 of 100 were done within ${ms(total!.p99)}.`
          : 'The bots trade all the time. As soon as they do, you can follow their orders here.'}</p>
        {problem && <p className="error" role="alert">{problem}</p>}
      </div>

      <div className="plate">
        <div className="line">
          <div className="track" aria-hidden="true">
            {parts.map((p) => (
              <i key={p.stage} data-on={p.stage === chosen || undefined} style={{ flexGrow: p.share }}
                onClick={() => { setPlaying(null); setChosen(p.stage); }}>
                {p.share > 0.13 && <span>{percent(p.share)}</span>}
              </i>
            ))}
            {!!playing && <b ref={dot} />}
          </div>
          <div className="ends" aria-hidden="true"><span>your click</span><span>you see the result</span></div>
        </div>
        <button className="quiet" disabled={!measured} onClick={() => setPlaying(playing ? null : { parts, micros: total!.p50, factor })}>
          {playing ? 'Stop the order' : measured ? `Watch it ${factor} times slower` : 'Watch an order'}
        </button>
      </div>

      <div className="steps-of">
        <ol>
          <li className="names" aria-hidden="true"><span /><span>Usually</span><span>99 of 100 within</span></li>
          {STEPS.map(({ stage, name }) => {
            const t = of(stage);
            return (
              <li key={stage}>
                <button aria-pressed={stage === chosen} onClick={() => { setPlaying(null); setChosen(stage); }}>
                  <b>{name}</b><span>{t?.count ? ms(t.p50) : 'Not yet'}</span><span>{t?.count ? ms(t.p99) : ''}</span>
                </button>
              </li>
            );
          })}
        </ol>
        <article aria-live={playing ? 'off' : 'polite'}>
          <h3>{step.name}</h3>
          <p className="note">{step.who}{time?.count ? `, ${percent(share)} of the time` : ''}</p>
          <p>{step.what}</p>
          <dl>
            <dt>Why it takes this long</dt><dd>{step.why}</dd>
            <dt>When something breaks</dt><dd>{step.broken}</dd>
          </dl>
        </article>
      </div>
    </section>
  );
}
