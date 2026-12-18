import type { Level, Quote, TapeLine } from './market';
import { inr } from './money';

const ROWS = 5;
const clock = new Intl.DateTimeFormat('en-IN', { hour: 'numeric', minute: '2-digit', second: '2-digit' });
const number = new Intl.NumberFormat('en-IN');
const total = (levels: Level[]) => levels.reduce((n, l) => n + l.quantity, 0);

/** Who is waiting, at which price. The same orders as the blocks on the right of the board, with their numbers. */
export function Depth({ quote, tape, onPick }: { quote?: Quote; tape: TapeLine[]; onPick: (price: number) => void }) {
  if (!quote?.bids.length && !quote?.asks.length) return <p className="empty">Nobody is waiting to trade right now.</p>;
  const { bids, asks, day } = quote;
  const most = Math.max(...bids.slice(0, ROWS).map((l) => l.quantity), ...asks.slice(0, ROWS).map((l) => l.quantity), 1);
  const buyers = total(bids);
  const sellers = total(asks);
  const share = Math.round((buyers / Math.max(1, buyers + sellers)) * 100);
  const hurried = day?.volume ? Math.round((day.bought / day.volume) * 100) : 50;
  const side = (levels: Level[], kind: 'bid' | 'ask') => (
    <ol className={kind}>
      {levels.slice(0, ROWS).map((l) => (
        <li key={l.price}>
          <button onClick={() => onPick(l.price)} aria-label={`${l.quantity} shares at ${inr(l.price)}. Use this price`}>
            <i style={{ transform: `scaleX(${l.quantity / most})` }} />
            <span>{l.quantity}</span><b>{inr(l.price)}</b>
          </button>
        </li>
      ))}
    </ol>
  );
  return (
    <>
      <h2>Waiting in line</h2>
      <div className="depth">
        <p>Buyers</p><p>Sellers</p>
        {side(bids, 'bid')}
        {side(asks, 'ask')}
      </div>
      <div className="pressure">
        <i aria-hidden="true"><b style={{ transform: `scaleX(${share / 100})` }} /></i>
        <p><span>{number.format(buyers)} wanted</span><span>{number.format(sellers)} for sale</span></p>
      </div>
      <h2>Trades as they happen</h2>
      <p className="empty">Today, {hurried}% of the shares went to a buyer in a hurry, {100 - hurried}% came from a seller in a hurry.</p>
      <table className="tape">
        <thead><tr><th>Time</th><th>In a hurry</th><th>Shares</th><th>Price</th></tr></thead>
        <tbody>
          {tape.slice(0, 12).map((t) => (
            <tr key={t.id}>
              <th scope="row">{clock.format(t.at)}</th>
              <td><span className={`chip ${t.aggressor === 'BUY' ? 'up' : 'down'}`}>{t.aggressor === 'BUY' ? 'Buyer' : 'Seller'}</span></td>
              <td>{t.quantity}</td>
              <td>{inr(t.price)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </>
  );
}
