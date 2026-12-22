package com.stocks.ledger.domain;

import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.EngineEvent.OrderUpdated;
import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.contracts.Purpose;
import com.stocks.ledger.domain.Journal.EntryType;
import com.stocks.ledger.domain.LedgerExceptions.HoldVoidedException;
import com.stocks.ledger.domain.LedgerExceptions.ShortNotPossibleException;
import com.stocks.ledger.domain.ShortRepository.Key;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * The ledger's use cases. Every public method is ONE database transaction (@Transactional on the class):
 * all of its SQL commits together or none of it does.
 *
 * How it works: Spring doesn't hand other beans this object, it hands them a PROXY. The proxy opens a transaction,
 * calls the real method, then commits; if a RuntimeException escapes, it rolls back. Two consequences:
 *  - Calling one of these methods from INSIDE this class (this.settle()) bypasses the proxy: no transaction.
 *  - Catching an exception inside the method hides it from the proxy: it will COMMIT the partial work.
 *
 * @Retryable is a second layer AROUND the transaction: if MySQL picks us as a deadlock victim, the whole transaction
 * has been rolled back, so we run all of it again in a new one. Consistent lock ordering makes deadlocks rare, not
 * impossible (see Journal.accountId), so every database client needs this. Only lock failures are retried:
 * "insufficient funds" would give the same answer again. The random jitter keeps two victims from colliding again.
 */
@Service
@Retryable(includes = PessimisticLockingFailureException.class, maxRetries = 5, delay = 10, jitter = 10, multiplier = 2)
@Transactional
public class LedgerService {

    private final Journal journal;
    private final HoldRepository holds;
    private final ShortRepository shorts;
    private final JdbcClient jdbc;
    private final JdbcTemplate batches;

    public LedgerService(Journal journal, HoldRepository holds, ShortRepository shorts, JdbcClient jdbc, JdbcTemplate batches) {
        this.journal = journal;
        this.holds = holds;
        this.shorts = shorts;
        this.jdbc = jdbc;
        this.batches = batches;
    }

    /** Value arriving from the outside world (a bank transfer in, or shares transferred in). */
    public boolean deposit(String owner, String asset, long amount, String reference) {
        if (amount <= 0) {
            throw new IllegalArgumentException("deposit must be positive");
        }
        return journal.post("deposit:" + reference, EntryType.DEPOSIT, List.of(
                Posting.external(asset, -amount),
                Posting.available(owner, asset, amount)));
    }

    /**
     * Takes one thing from a trader and gives them another: the trade is agreed already, between them and the exchange.
     * Both halves are one entry, so there is no moment in which only one of them has happened. Idempotent by reference.
     *
     * @return true if done now, false if it was done before
     */
    public boolean exchange(String reference, String owner, String gives, long givesAmount, String gets, long getsAmount) {
        if (givesAmount <= 0 || getsAmount <= 0 || gives.equals(gets)) {
            throw new IllegalArgumentException("an exchange needs two different things, and some of each");
        }
        return journal.post("exchange:" + reference, EntryType.EXCHANGE, List.of(
                Posting.available(owner, gives, -givesAmount), Posting.external(gives, givesAmount),
                Posting.external(gets, -getsAmount), Posting.available(owner, gets, getsAmount)));
    }

    /**
     * Takes an asset back from everybody who holds it, for this much money per piece (0 = it is worth nothing any more).
     *
     * @return how many holders were paid now
     */
    public int redeem(String asset, long paisePerPiece) {
        record Holder(String owner, long balance) {
        }
        List<Holder> holders = jdbc.sql("""
                        SELECT owner, balance FROM accounts WHERE asset = :asset AND kind = 'AVAILABLE' AND balance > 0
                        ORDER BY id FOR UPDATE""")
                .param("asset", asset).query(Holder.class).list();
        journal.postAll(holders.stream().map(h -> {
            long pay = Math.multiplyExact(h.balance(), paisePerPiece);
            List<Posting> postings = new ArrayList<>(List.of(
                    Posting.available(h.owner(), asset, -h.balance()), Posting.external(asset, h.balance())));
            if (pay > 0) {
                postings.addAll(List.of(Posting.external(Hold.CASH, -pay), Posting.available(h.owner(), Hold.CASH, pay)));
            }
            return new Journal.Entry("redeem:" + asset + ":" + h.owner(), EntryType.REDEEM, postings);
        }).toList());
        return holders.size();
    }

    /**
     * Reserves cash (buy) or shares (sell) for a new order, BEFORE the order reaches the engine.
     * The engine never checks balances; it can't, it has no database. This hold is the only protection.
     *
     * @return true if reserved now, false if this order was already held (a retry)
     * @throws LedgerExceptions.InsufficientFundsException not enough available; nothing is changed
     */
    public boolean placeHold(Hold hold) {
        ShortPosition position = hold.purpose() == Purpose.NORMAL ? null : shorts.lockOrCreate(Key.of(hold));
        boolean posted = journal.post("hold:" + hold.orderId(), hold.entry(EntryType.HOLD), hold.reserve(hold.quantity()));
        if (posted) {
            holds.insert(hold);
            switch (hold.purpose()) { // after the retry check: a repeated request must not be refused because of itself
                case NORMAL -> {
                }
                case SHORT -> requireNoneOwned(hold, position);
                case COVER -> {
                    long open = position.quantity() - position.closing();
                    if (hold.quantity() > open) {
                        throw new ShortNotPossibleException("NOTHING_TO_BUY_BACK", "only " + open + " borrowed shares left to buy back");
                    }
                    shorts.save(List.of(position.nowClosing(hold.quantity())));
                }
            }
        } else if (holds.lock(Set.of(hold.orderId())).isEmpty()) {
            throw new HoldVoidedException(hold.orderId()); // the reference is a tombstone, see releaseAll
        }
        return posted;
    }

    /** Who still has shares should sell those first. (The borrowed ones of other open orders don't count as theirs.) */
    private void requireNoneOwned(Hold hold, ShortPosition position) {
        long owned = position.quantity() + jdbc.sql("""
                        SELECT COALESCE(SUM(balance), 0) FROM accounts WHERE owner = :owner AND asset = :symbol
                        AND kind IN ('AVAILABLE', 'HELD', 'BORROWED')""")
                .param("owner", hold.owner()).param("symbol", hold.symbol()).query(Long.class).single();
        if (owned > 0) {
            throw new ShortNotPossibleException("OWNS_SHARES", "sell the " + owned + " shares you own first");
        }
    }

    /**
     * Settles trades and releases holds, for a whole batch of engine events in ONE transaction: all of them or none.
     *
     * The order of the steps is what makes it safe. Locking the holds comes first, so a second delivery of the same
     * event waits here, and by the time it asks "was this posted before?" the answer is already yes.
     *
     * @return how many of them changed something; the others were duplicates or had nothing to do
     */
    public int apply(List<EngineEvent> events) {
        Set<Long> orders = new TreeSet<>();
        Set<String> references = new HashSet<>();
        for (EngineEvent event : events) {
            switch (event) {
                case TradeExecuted t -> {
                    orders.add(t.buyOrderId());
                    orders.add(t.sellOrderId());
                    references.add(SettlementBatch.reference(t));
                }
                case OrderUpdated u -> {
                    if (u.releasedQuantity() > 0) {
                        orders.add(u.orderId());
                        references.add(SettlementBatch.releaseReference(u.orderId()));
                    }
                }
            }
        }
        if (orders.isEmpty()) {
            return 0;
        }
        SettlementBatch batch = batch(orders, references);
        for (EngineEvent event : events) {
            switch (event) {
                case TradeExecuted t -> batch.settle(t);
                case OrderUpdated u -> {
                    if (u.releasedQuantity() > 0) batch.release(u.orderId(), u.releasedQuantity());
                }
            }
        }
        return write(batch);
    }

    public boolean settle(TradeExecuted trade) {
        return apply(List.of(trade)) == 1; // self-call is fine: we're already inside the transaction
    }

    public boolean release(long orderId, long shares) {
        SettlementBatch batch = batch(Set.of(orderId), Set.of(SettlementBatch.releaseReference(orderId)));
        batch.release(orderId, shares);
        return write(batch) == 1;
    }

    private SettlementBatch batch(Set<Long> orders, Set<String> references) {
        Map<Long, Hold> locked = holds.lock(orders);
        Set<Key> borrowed = locked.values().stream().filter(h -> h.purpose() != Purpose.NORMAL).map(Key::of).collect(Collectors.toSet());
        return new SettlementBatch(locked, shorts.lock(borrowed), journal.posted(references));
    }

    /** The journal comes LAST: it locks the accounts, and everybody else who trades needs those. Lock late, commit soon. */
    private int write(SettlementBatch batch) {
        holds.saveOpenQuantities(batch.changedHolds());
        shorts.save(batch.changedShorts());
        batches.batchUpdate("""
                        INSERT INTO fills (trade_id, order_id, owner, symbol, side, purpose, quantity, price_paise)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                batch.fills().stream().map(f -> new Object[]{f.trade().tradeId(), f.hold().orderId(), f.hold().owner(),
                        f.trade().symbol(), f.side().name(), f.hold().purpose().name(), f.trade().quantity(), f.trade().pricePaise()}).toList());
        journal.postAll(batch.entries());
        return batch.entries().size();
    }

    /**
     * Compensation: the order service asked for a hold, but the order was never recorded. Undo the hold.
     *
     * The order service often can't know whether its hold request ever reached us (it timed out). So this must work
     * in both cases, INCLUDING when the hold request is still on its way and arrives after this call:
     *  - hold exists     → release it
     *  - hold is unknown → claim its reference as a tombstone, so a late hold request is refused
     * Both race for the same UNIQUE reference, so MySQL decides who was first. There is no in-between.
     */
    public boolean releaseAll(long orderId) {
        if (journal.claim("hold:" + orderId, EntryType.VOID)) {
            return false;
        }
        Hold hold = holds.lock(Set.of(orderId)).get(orderId);
        if (hold == null) {
            return false; // voided earlier
        }
        return release(orderId, hold.openQuantity());
    }

    @Transactional(readOnly = true)
    public List<Balance> balances(String owner) {
        return jdbc.sql("""
                        SELECT asset,
                               SUM(CASE WHEN kind = 'AVAILABLE' THEN balance ELSE 0 END) AS available,
                               SUM(CASE WHEN kind = 'HELD'      THEN balance ELSE 0 END) AS held,
                               SUM(CASE WHEN kind = 'BORROWED'  THEN -balance ELSE 0 END) AS borrowed,
                               SUM(CASE WHEN kind = 'MARGIN'    THEN balance ELSE 0 END) AS margin
                        FROM accounts WHERE owner = :owner GROUP BY asset ORDER BY asset""")
                .param("owner", owner)
                .query((rs, n) -> new Balance(rs.getString("asset"), rs.getLong("available"), rs.getLong("held"),
                        rs.getLong("borrowed"), rs.getLong("margin")))
                .list();
    }

    /**
     * INR amounts in paise, stock amounts in shares.
     *
     * @param held     reserved for open orders, including shares that were borrowed for them
     * @param borrowed shares to give back one day, as a positive number
     * @param margin   money that secures them
     */
    public record Balance(String asset, long available, long held, long borrowed, long margin) {
        public Balance(String asset, long available, long held) {
            this(asset, available, held, 0, 0);
        }
    }

    public record Filled(long quantity, long valuePaise) {
    }

    /** By owner AND order: the index starts with the owner, so this reads one trader's fills and not all of them. */
    public Filled filled(String owner, long orderId) {
        return jdbc.sql("""
                        SELECT COALESCE(SUM(quantity), 0) AS quantity, COALESCE(SUM(quantity * price_paise), 0) AS value_paise
                        FROM fills WHERE owner = :owner AND order_id = :order""")
                .param("owner", owner).param("order", orderId).query(Filled.class).single();
    }
}
