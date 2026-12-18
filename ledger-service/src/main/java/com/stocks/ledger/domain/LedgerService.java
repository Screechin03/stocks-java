package com.stocks.ledger.domain;

import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.contracts.Side;
import com.stocks.ledger.domain.Journal.EntryType;
import com.stocks.ledger.domain.LedgerExceptions.HoldVoidedException;
import com.stocks.ledger.domain.LedgerExceptions.LedgerInvariantException;
import com.stocks.ledger.domain.LedgerExceptions.MissingHoldException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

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

    private static final Logger log = LoggerFactory.getLogger(LedgerService.class);

    private final Journal journal;
    private final HoldRepository holds;
    private final JdbcClient jdbc;

    public LedgerService(Journal journal, HoldRepository holds, JdbcClient jdbc) {
        this.journal = journal;
        this.holds = holds;
        this.jdbc = jdbc;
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
     * Reserves cash (buy) or shares (sell) for a new order, BEFORE the order reaches the engine.
     * The engine never checks balances; it can't, it has no database. This hold is the only protection.
     *
     * @return true if reserved now, false if this order was already held (a retry)
     * @throws LedgerExceptions.InsufficientFundsException not enough available; nothing is changed
     */
    public boolean placeHold(Hold hold) {
        long amount = hold.amountFor(hold.quantity());
        boolean posted = journal.post("hold:" + hold.orderId(), EntryType.HOLD, List.of(
                Posting.available(hold.owner(), hold.asset(), -amount),
                Posting.held(hold.owner(), hold.asset(), amount)));
        if (posted) {
            holds.insert(hold);
        } else if (holds.lock(hold.orderId()).isEmpty()) {
            throw new HoldVoidedException(hold.orderId()); // the reference is a tombstone, see releaseAll
        }
        return posted;
    }

    /**
     * Settles one trade: cash buyer → seller, shares seller → buyer, both from the HELD amounts.
     *
     * The buyer's hold was sized at holdPrice per share, but the trade may execute cheaper (price improvement,
     * or a market buy held at the upper price band). The difference goes back to the buyer's available cash.
     */
    public boolean settle(TradeExecuted trade) {
        Hold buy = holds.lock(trade.buyOrderId()).orElseThrow(() -> new MissingHoldException(trade.buyOrderId()));
        Hold sell = holds.lock(trade.sellOrderId()).orElseThrow(() -> new MissingHoldException(trade.sellOrderId()));

        long qty = trade.quantity();
        long price = trade.pricePaise();
        if (price > buy.holdPricePaise()) {
            throw new LedgerInvariantException("trade " + trade.tradeId() + " at " + price
                    + " exceeds buyer's hold price " + buy.holdPricePaise());
        }

        long heldCash = buy.amountFor(qty);              // qty × holdPrice
        long paidCash = Math.multiplyExact(qty, price);  // qty × trade price
        List<Posting> postings = new ArrayList<>(List.of(
                Posting.held(buy.owner(), Hold.CASH, -heldCash),
                Posting.available(sell.owner(), Hold.CASH, paidCash),
                Posting.held(sell.owner(), trade.symbol(), -qty),
                Posting.available(buy.owner(), trade.symbol(), qty)));
        if (heldCash > paidCash) {
            postings.add(Posting.available(buy.owner(), Hold.CASH, heldCash - paidCash)); // refund the difference
        }

        if (!journal.post("settle:" + trade.tradeId(), EntryType.SETTLE, postings)) {
            return false; // already settled: Kafka redelivered it
        }
        holds.consume(buy.orderId(), qty);
        holds.consume(sell.orderId(), qty);
        insertFill(trade, buy, Side.BUY);
        insertFill(trade, sell, Side.SELL);
        return true;
    }

    /**
     * Returns reserved value to "available" for shares that will never trade (cancelled, expired, rejected).
     * Reference is per ORDER: an order ends only once, so this can only ever happen once per order.
     */
    public boolean release(long orderId, long shares) {
        Hold hold = holds.lock(orderId).orElseThrow(() -> new MissingHoldException(orderId));
        // Duplicate check FIRST. A redelivered release would otherwise fail the check below (open is already 0)
        // and look like corruption. Safe from races: we hold the row lock on this order's hold.
        if (journal.exists("release:" + orderId)) {
            return false;
        }
        if (shares > hold.openQuantity()) {
            throw new LedgerInvariantException("release of " + shares + " > open " + hold.openQuantity()
                    + " for order " + orderId);
        }
        if (shares == 0) {
            return false;
        }
        long amount = hold.amountFor(shares);
        boolean posted = journal.post("release:" + orderId, EntryType.RELEASE, List.of(
                Posting.held(hold.owner(), hold.asset(), -amount),
                Posting.available(hold.owner(), hold.asset(), amount)));
        if (posted) {
            holds.consume(orderId, shares);
            log.info("released {} {} for order {}", amount, hold.asset(), orderId);
        }
        return posted;
    }

    private void insertFill(TradeExecuted trade, Hold hold, Side side) {
        jdbc.sql("""
                        INSERT INTO fills (trade_id, order_id, owner, symbol, side, quantity, price_paise)
                        VALUES (:trade, :order, :owner, :symbol, :side, :qty, :price)""")
                .param("trade", trade.tradeId()).param("order", hold.orderId()).param("owner", hold.owner())
                .param("symbol", trade.symbol()).param("side", side.name())
                .param("qty", trade.quantity()).param("price", trade.pricePaise())
                .update();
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
        Hold hold = holds.lock(orderId).orElse(null);
        if (hold == null) {
            return false; // voided earlier
        }
        return release(orderId, hold.openQuantity()); // self-call is fine: we're already inside the transaction
    }

    @Transactional(readOnly = true)
    public List<Balance> balances(String owner) {
        return jdbc.sql("""
                        SELECT asset,
                               SUM(CASE WHEN kind = 'AVAILABLE' THEN balance ELSE 0 END) AS available,
                               SUM(CASE WHEN kind = 'HELD'      THEN balance ELSE 0 END) AS held
                        FROM accounts WHERE owner = :owner GROUP BY asset ORDER BY asset""")
                .param("owner", owner)
                .query((rs, n) -> new Balance(rs.getString("asset"), rs.getLong("available"), rs.getLong("held")))
                .list();
    }

    /** INR amounts in paise, stock amounts in shares. */
    public record Balance(String asset, long available, long held) {
    }
}
