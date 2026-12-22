import { useState } from 'react';
import { BarChart, Export, LineChart } from '../charts';
import type { Quote } from '../market';
import { inr } from '../money';
import { walkBook } from '../quant';
import { bps, num } from './format';

const SLICES = [1, 2, 5, 10, 20];

/**
 * What a big order costs before you send it: it eats through the book, price level by price level. Funds split
 * big orders and send the parts over time; that is cheaper if the book refills in between, and riskier because
 * the price can move away meanwhile (the trade-off Almgren and Chriss put into one formula).
 */
export function Impact({ symbol, quote }: { symbol: string; quote: Quote }) {
  const [side, setSide] = useState<'BUY' | 'SELL'>('BUY');
  const [size, setSize] = useState('500');
  const levels = side === 'BUY' ? quote.asks : quote.bids;
  const bid = quote.bids[0];
  const ask = quote.asks[0];
  if (!bid || !ask) return null;
  const mid = (bid.price + ask.price) / 2;
  const depth = levels.reduce((a, l) => a + l.quantity, 0);
  const shares = Math.max(1, Math.min(Math.floor(Number(size)) || 1, depth * 3));
  const whole = walkBook(levels, shares, mid);
  const curve = Array.from({ length: 25 }, (_, i) => Math.max(1, Math.round((depth * (i + 1)) / 25)));
  const split = SLICES.map((n) => {
    const part = walkBook(levels, Math.ceil(shares / n), mid);
    return { n, cost: part.cost, money: part.cost * mid * shares, seconds: (n - 1) * 5 };
  });

  return (
    <section className="panel">
      <div className="head">
        <h2>How big can I trade</h2>
        <Export name={`${symbol}-impact`} rows={() => [['shares', 'average_rupees', 'cost_bp', 'levels'],
          ...curve.map((q) => { const w = walkBook(levels, q, mid); return [q, (w.average / 100).toFixed(2), w.cost * 1e4, w.levels]; })]} />
      </div>
      <p>A market order takes the best price first, then the next, and so on. The bigger it is, the worse its average: that is market impact, the biggest cost of large funds.</p>
      <div className="tools">
        <div className="switch" role="group" aria-label="Side">
          <button aria-pressed={side === 'BUY'} onClick={() => setSide('BUY')}>Buy</button>
          <button aria-pressed={side === 'SELL'} onClick={() => setSide('SELL')}>Sell</button>
        </div>
        <label className="inline">Shares<input inputMode="numeric" value={size} onChange={(e) => setSize(e.target.value.replace(/\D/g, ''))} /></label>
      </div>
      <div className="readouts">
        <p><b>{Number.isFinite(whole.average) ? inr(whole.average) : 'none'}</b> average price</p>
        <p><b>{bps(whole.cost * 1e4)}</b> worse than the middle</p>
        <p><b>{inr(whole.cost * mid * whole.filled)}</b> paid for impact</p>
        <p><b>{whole.left ? `${whole.left} unfilled` : `${whole.levels} levels`}</b> {whole.left ? 'nobody offers them' : 'eaten through'}</p>
      </div>
      <div className="pair">
        <div>
          <h3>Cost by order size <span>{symbol}, {side === 'BUY' ? 'buying' : 'selling'} now</span></h3>
          <LineChart label="Impact by size" height={170} x={curve} xFormat={(v) => `${v} shares`} format={(v) => num(v, 1)} zero
            series={[{ name: 'Cost in bp', tone: 'ink', values: curve.map((q) => walkBook(levels, q, mid).cost * 1e4) }]} />
        </div>
        <div>
          <h3>Split it up <span>one part every 5 seconds</span></h3>
          <BarChart label="Cost when split" height={170} values={split.map((s) => s.cost * 1e4)} labels={split.map((s) => `${s.n} ${s.n === 1 ? 'order' : 'parts'}, ${s.seconds} s, ${inr(s.money)}`)}
            format={(v) => `${num(v, 1)} bp`} ends={['one order', '20 parts']} />
          <p className="note">If the book refills between parts, smaller parts pay less. But the price can drift away while you wait: speed against cost is every execution desk's daily trade-off.</p>
        </div>
      </div>
    </section>
  );
}
