package com.stocks.ledger.domain;

import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.contracts.Purpose;
import com.stocks.contracts.Side;
import com.stocks.ledger.domain.Journal.Entry;
import com.stocks.ledger.domain.Journal.EntryType;
import com.stocks.ledger.domain.LedgerExceptions.LedgerInvariantException;
import com.stocks.ledger.domain.LedgerExceptions.MissingHoldException;
import com.stocks.ledger.domain.ShortRepository.Key;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Works out what a batch of engine events does to the books, without touching the database: LedgerService has read (and
 * locked) everything this needs, and writes what comes out of it.
 *
 * Why? Settling one trade statement by statement takes about 20 round trips to MySQL plus one commit. In memory, 300
 * trades take as many round trips as one. It also leaves the rules themselves as plain Java that is easy to read.
 */
final class SettlementBatch {

    record NewFill(TradeExecuted trade, Hold hold, Side side) {
    }

    private final Map<Long, Hold> holds;
    private final Set<String> posted;
    private final Map<Key, ShortPosition> shorts;
    private final Map<Key, ShortPosition> changedShorts = new HashMap<>();
    private final Map<Long, Hold> changed = new TreeMap<>(); // by order ID
    private final List<Entry> entries = new ArrayList<>();
    private final List<NewFill> fills = new ArrayList<>();

    /**
     * @param holds  the holds of all orders in the batch, locked
     * @param shorts the borrowed shares of those orders that are about borrowed shares, locked
     * @param posted which of the batch's references are in the journal already
     */
    SettlementBatch(Map<Long, Hold> holds, Map<Key, ShortPosition> shorts, Set<String> posted) {
        this.shorts = new HashMap<>(shorts);
        this.holds = new HashMap<>(holds);
        this.posted = new HashSet<>(posted);
    }

    static String reference(TradeExecuted trade) {
        return "settle:" + trade.tradeId();
    }

    /** Per ORDER, not per event: an order ends only once, so this can only ever happen once per order. */
    static String releaseReference(long orderId) {
        return "release:" + orderId;
    }

    /**
     * Settles one trade: cash buyer → seller, shares seller → buyer. Each side on its own doesn't add up to zero, both
     * together do: the Journal checks that, whatever combination of owned and borrowed shares meets here.
     *
     * @return false if it was settled before: Kafka redelivered it
     */
    boolean settle(TradeExecuted trade) {
        Hold buy = hold(trade.buyOrderId());
        Hold sell = hold(trade.sellOrderId());

        long qty = trade.quantity();
        long price = trade.pricePaise();
        if (!posted.add(reference(trade))) {
            return false;
        }

        long paid = Math.multiplyExact(qty, price);
        List<Posting> postings = new ArrayList<>(sold(sell, qty, paid));
        postings.addAll(bought(buy, qty, paid));
        postings.removeIf(p -> p.amount() == 0);
        entries.add(new Entry(reference(trade), EntryType.SETTLE, postings));
        consume(buy, qty);
        consume(sell, qty);
        fills.add(new NewFill(trade, buy, Side.BUY));
        fills.add(new NewFill(trade, sell, Side.SELL));
        return true;
    }

    private List<Posting> sold(Hold sell, long qty, long paid) {
        if (sell.purpose() != Purpose.SHORT) {
            return List.of(Posting.held(sell.owner(), sell.symbol(), -qty), Posting.available(sell.owner(), Hold.CASH, paid));
        }
        // The order reserved a deposit for the highest price there could be. Now we know the real one.
        long reserved = sell.value(qty);
        long deposit = Math.multiplyExact(qty, ShortPosition.depositPerShare(paid / qty));
        change(position(sell).opened(qty, paid + deposit));
        return List.of(
                Posting.held(sell.owner(), sell.symbol(), -qty),
                Posting.held(sell.owner(), Hold.CASH, -reserved),
                Posting.available(sell.owner(), Hold.CASH, reserved - deposit),
                Posting.margin(sell.owner(), paid + deposit));   // not to the seller: it secures the loan
    }

    private List<Posting> bought(Hold buy, long qty, long paid) {
        if (buy.purpose() == Purpose.COVER) {
            ShortPosition before = position(buy);
            long freed = before.freedBy(qty, paid);
            change(before.closed(qty, freed));
            return List.of(
                    Posting.borrowed(buy.owner(), buy.symbol(), qty),                              // given back
                    Posting.margin(buy.owner(), -freed),
                    Posting.available(buy.owner(), Hold.CASH, Math.max(0, freed - paid)),
                    Posting.external(Hold.CASH, Math.min(0, freed - paid)));                       // the exchange helps out
        }
        // The hold was sized at holdPrice per share, but the trade may be cheaper (price improvement, or a market buy
        // held at the upper price band). The difference goes back to the buyer.
        long reserved = buy.value(qty);
        if (paid > reserved) {
            throw new LedgerInvariantException("order " + buy.orderId() + " must pay " + paid + " but reserved only " + reserved);
        }
        return List.of(
                Posting.held(buy.owner(), Hold.CASH, -reserved),
                Posting.available(buy.owner(), Hold.CASH, reserved - paid),
                Posting.available(buy.owner(), buy.symbol(), qty));
    }

    private ShortPosition position(Hold hold) {
        ShortPosition position = shorts.get(Key.of(hold));
        if (position == null) {
            throw new LedgerInvariantException("order " + hold.orderId() + " is about borrowed shares, but there are none");
        }
        return position;
    }

    private void change(ShortPosition after) {
        Key key = new Key(after.owner(), after.symbol());
        shorts.put(key, after);
        changedShorts.put(key, after);
    }

    /** Returns reserved value to "available" for shares that will never trade (cancelled, expired, rejected). */
    boolean release(long orderId, long shares) {
        Hold hold = hold(orderId);
        // Duplicate check FIRST. A redelivered release would otherwise look like corruption: open is already 0.
        String reference = releaseReference(orderId);
        if (shares == 0 || posted.contains(reference)) {
            return false;
        }
        consume(hold, shares);
        posted.add(reference);
        if (hold.purpose() == Purpose.COVER) {
            change(position(hold).nowClosing(-shares));
        }
        entries.add(new Entry(reference, hold.entry(EntryType.RELEASE), hold.reserve(-shares)));
        return true;
    }

    private Hold hold(long orderId) {
        Hold hold = holds.get(orderId);
        if (hold == null) {
            throw new MissingHoldException(orderId);
        }
        return hold;
    }

    private void consume(Hold hold, long shares) {
        // Read it again: an order that traded with itself was changed a moment ago.
        Hold after = hold(hold.orderId()).consume(shares);
        holds.put(after.orderId(), after);
        changed.put(after.orderId(), after);
    }

    List<Entry> entries() {
        return entries;
    }

    List<NewFill> fills() {
        return fills;
    }

    Collection<ShortPosition> changedShorts() {
        return changedShorts.values();
    }

    /** The holds as they are now, in order of their ID. */
    List<Hold> changedHolds() {
        return List.copyOf(changed.values());
    }
}
