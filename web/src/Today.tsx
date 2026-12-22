import type { Instrument, Listing } from './api';
import type { Quote } from './market';
import { inr, inrShort } from './money';

const count = new Intl.NumberFormat('en-IN');
const moment = (at: string, withDay: boolean) =>
  new Date(at).toLocaleString('en-IN', { ...(withDay ? { weekday: 'short', day: 'numeric', month: 'short' } : {}), hour: 'numeric', minute: '2-digit' });

function about(instrument: Instrument, listing?: Listing) {
  if (!instrument.source) return 'Our own market. Push the price where you like.';
  if (!listing) return 'Asking for the real price…';
  if (listing.state === 'REPLAY') return `Closed now. Replaying ${moment(listing.at, true)}, 10 times faster.`;
  if (listing.state === 'LATE') return `No new real price since ${moment(listing.at, false)}.`;
  return `Follows the real price, last one from ${moment(listing.at, false)}.`;
}

/** The day in numbers, updated with every trade. */
export function Today({ instrument, listing, quote }: { instrument: Instrument; listing?: Listing; quote?: Quote }) {
  const day = quote?.day;
  const where = day && day.high > day.low ? ((quote.last - day.low) / (day.high - day.low)) * 100 : 50;
  return (
    <section className="today" aria-label={`${instrument.symbol} today`}>
      <p className="about">{instrument.name && instrument.name !== instrument.symbol && <b>{instrument.name}. </b>}{about(instrument, listing)}</p>
      {day && (
        <dl>
          {listing || day.previousClose
            ? <div><dt>Last close</dt><dd>{inr(listing?.previousClose || day.previousClose)}</dd></div>
            : <div><dt>First today</dt><dd>{inr(day.open)}</dd></div>}
          <div>
            <dt>Lowest and highest</dt>
            <dd className="range"><span>{inrShort(day.low)}</span><i aria-hidden="true"><b style={{ left: `${Math.min(100, Math.max(0, where))}%` }} /></i><span>{inrShort(day.high)}</span></dd>
          </div>
          <div><dt>Average paid</dt><dd>{inr(day.volume ? day.turnover / day.volume : quote.last)}</dd></div>
          <div><dt>Shares traded</dt><dd>{count.format(day.volume)}</dd></div>
        </dl>
      )}
    </section>
  );
}
