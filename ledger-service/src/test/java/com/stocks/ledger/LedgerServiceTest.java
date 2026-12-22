package com.stocks.ledger;

import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.EngineEvent.OrderState;
import com.stocks.contracts.EngineEvent.OrderUpdated;
import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.contracts.Side;
import com.stocks.ledger.domain.Hold;
import com.stocks.ledger.domain.Journal;
import com.stocks.ledger.domain.Journal.EntryType;
import com.stocks.ledger.domain.PastBalances;
import com.stocks.ledger.domain.Portfolio;
import com.stocks.ledger.domain.Posting;
import com.stocks.ledger.domain.LedgerExceptions.HoldVoidedException;
import com.stocks.ledger.domain.LedgerExceptions.MissingHoldException;
import com.stocks.ledger.domain.LedgerExceptions.InsufficientFundsException;
import com.stocks.ledger.domain.LedgerService;
import com.stocks.ledger.domain.LedgerService.Balance;
import com.stocks.ledger.domain.Reconciliation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The ledger against a real MySQL. Kafka is switched off here; these tests call LedgerService directly.
 * Each test uses fresh trader names, so tests never see each other's balances (no cleanup needed).
 */
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "spring.kafka.admin.auto-create=false"})
@Import(MySqlContainerConfig.class)
class LedgerServiceTest {

    private static final AtomicLong ORDER_IDS = new AtomicLong(1_000);

    @Autowired LedgerService ledger;
    @Autowired Reconciliation reconciliation;
    @Autowired Journal journal;
    @Autowired Portfolio portfolio;
    @Autowired PastBalances past;
    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate tx;

    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String alice = "alice-" + run;
    private final String bob = "bob-" + run;

    @AfterEach
    void booksAlwaysBalance() {
        Reconciliation.Report report = reconciliation.run();
        assertTrue(report.ok(), "reconciliation failed: " + report.violations());
    }

    private Balance balance(String owner, String asset) {
        return ledger.balances(owner).stream().filter(b -> b.asset().equals(asset)).findFirst()
                .orElse(new Balance(asset, 0, 0));
    }

    private long nextOrderId() {
        return ORDER_IDS.incrementAndGet();
    }

    private Hold buyHold(long orderId, String owner, long qty, long holdPrice) {
        return new Hold(orderId, owner, "RELIANCE", Side.BUY, holdPrice, qty, qty);
    }

    private Hold sellHold(long orderId, String owner, long qty) {
        return new Hold(orderId, owner, "RELIANCE", Side.SELL, 0, qty, qty);
    }

    private TradeExecuted trade(String id, long buyOrder, long sellOrder, long price, long qty) {
        return new TradeExecuted("E-" + id, "RELIANCE", 1, id, price, qty, buyOrder, sellOrder, Side.BUY, 0, 0);
    }

    /** Every balance in the past must be what the portfolio said back then. */
    @Test
    void theBooksRememberEveryMoment() {
        record Seen(Instant at, Portfolio.View view) { }
        List<Seen> seen = new ArrayList<>();
        Runnable look = () -> {
            seen.add(new Seen(databaseTime(), portfolio.of(bob)));
            LockSupport.parkNanos(5_000_000); // the next change is clearly later
        };
        look.run();
        ledger.deposit(bob, "INR", 1_000_000, "d1-" + run);
        ledger.deposit(alice, "RELIANCE", 10, "d2-" + run);
        look.run();
        long buy = nextOrderId();
        long sell = nextOrderId();
        ledger.placeHold(buyHold(buy, bob, 4, 100_000));
        ledger.placeHold(sellHold(sell, alice, 4));
        look.run();
        ledger.settle(trade("T-" + run, buy, sell, 90_000, 3));
        look.run();
        ledger.release(buy, 1);
        look.run();

        for (Seen s : seen) {
            PastBalances.Moment then = past.of(bob, s.at(), s.at(), 1).getFirst();
            assertEquals(s.view().cashAvailable(), then.cashAvailable());
            assertEquals(s.view().cashHeld(), then.cashHeld());
            assertEquals(s.view().positions().stream().map(p -> new Balance(p.symbol(), p.available(), p.held())).toList(), then.shares());
        }
        List<PastBalances.Moment> film = past.of(bob, seen.getFirst().at(), seen.getLast().at(), 30);
        assertEquals(30, film.size());
        assertEquals(0, film.getFirst().cashAvailable());
        assertEquals(1_000_000 - 270_000, film.getLast().cashAvailable());
        assertEquals(List.of(new Balance("RELIANCE", 3, 0)), film.getLast().shares());
    }

    private Instant databaseTime() {
        return jdbc.sql("SELECT UTC_TIMESTAMP(6)").query(LocalDateTime.class).single().toInstant(ZoneOffset.UTC);
    }

    @Test
    void holdMovesMoneyFromAvailableToHeld() {
        ledger.deposit(bob, "INR", 1_000_000, "d-" + run);           // ₹10,000.00

        assertTrue(ledger.placeHold(buyHold(nextOrderId(), bob, 4, 250_000)));   // 4 × ₹2500 = exactly ₹10,000

        assertEquals(new Balance("INR", 0, 1_000_000), balance(bob, "INR"), "same total, now all reserved");
    }

    @Test
    void insufficientFundsChangesNothing() {
        ledger.deposit(bob, "INR", 1_000_000, "d-" + run);           // ₹10,000.00
        long order = nextOrderId();

        assertThrows(InsufficientFundsException.class,
                () -> ledger.placeHold(buyHold(order, bob, 4, 250_500)));   // needs ₹10,020

        assertEquals(new Balance("INR", 1_000_000, 0), balance(bob, "INR"), "the failed hold rolled back completely");
        assertTrue(ledger.placeHold(buyHold(order, bob, 3, 250_500)), "the same order ID is still usable: nothing was recorded");
    }

    @Test
    void holdIsIdempotent() {
        ledger.deposit(bob, "INR", 1_000_000, "d-" + run);
        Hold hold = buyHold(nextOrderId(), bob, 2, 250_000);

        assertTrue(ledger.placeHold(hold));
        assertFalse(ledger.placeHold(hold), "a retried hold request must not reserve twice");

        assertEquals(new Balance("INR", 500_000, 500_000), balance(bob, "INR"));
    }

    @Test
    void depositIsIdempotentByReference() {
        assertTrue(ledger.deposit(alice, "INR", 100, "same-ref-" + run));
        assertFalse(ledger.deposit(alice, "INR", 100, "same-ref-" + run));
        assertEquals(100, balance(alice, "INR").available());
    }

    @Test
    void settlementMovesCashAndSharesAndRefundsPriceImprovement() {
        ledger.deposit(alice, "RELIANCE", 10, "d1-" + run);
        ledger.deposit(bob, "INR", 2_000_000, "d2-" + run);          // ₹20,000
        long sell = nextOrderId();
        long buy = nextOrderId();
        ledger.placeHold(sellHold(sell, alice, 10));
        ledger.placeHold(buyHold(buy, bob, 4, 250_500));              // bob holds 4 × ₹2505 = ₹10,020

        assertTrue(ledger.settle(trade("RELIANCE-1-" + run, buy, sell, 250_000, 4))); // trades at ₹2500

        assertEquals(new Balance("INR", 2_000_000 - 1_000_000, 0), balance(bob, "INR"),
                "bob paid exactly 4 × ₹2500; the extra ₹20 he had reserved came back");
        assertEquals(new Balance("RELIANCE", 4, 0), balance(bob, "RELIANCE"));
        assertEquals(new Balance("INR", 1_000_000, 0), balance(alice, "INR"));
        assertEquals(new Balance("RELIANCE", 0, 6), balance(alice, "RELIANCE"), "6 shares still reserved for her open sell");
    }

    @Test
    void duplicateTradeIsSettledOnce() {
        ledger.deposit(alice, "RELIANCE", 10, "d1-" + run);
        ledger.deposit(bob, "INR", 1_000_000, "d2-" + run);
        long sell = nextOrderId();
        long buy = nextOrderId();
        ledger.placeHold(sellHold(sell, alice, 10));
        ledger.placeHold(buyHold(buy, bob, 2, 250_000));
        TradeExecuted t = trade("RELIANCE-2-" + run, buy, sell, 250_000, 2);

        assertTrue(ledger.settle(t));
        assertFalse(ledger.settle(t), "Kafka redelivered it");

        assertEquals(2, balance(bob, "RELIANCE").available());
        assertEquals(new LedgerService.Filled(2, 500_000), ledger.filled(bob, buy));
        assertEquals(new LedgerService.Filled(0, 0), ledger.filled(alice, buy), "not her order");
    }

    @Test
    void partialFillThenCancelReleasesOnlyTheRest() {
        ledger.deposit(alice, "RELIANCE", 10, "d1-" + run);
        ledger.deposit(bob, "INR", 1_000_000, "d2-" + run);
        long sell = nextOrderId();
        long buy = nextOrderId();
        ledger.placeHold(sellHold(sell, alice, 10));
        ledger.placeHold(buyHold(buy, bob, 2, 250_000));
        ledger.settle(trade("RELIANCE-3-" + run, buy, sell, 250_000, 2));  // alice sold 2 of 10

        assertTrue(ledger.release(sell, 8));                                  // she cancels the other 8

        assertEquals(new Balance("RELIANCE", 8, 0), balance(alice, "RELIANCE"));
        assertFalse(ledger.release(sell, 8), "an order is released at most once");
    }

    @Test
    void concurrentHoldsCanNeverOverspend() throws Exception {
        ledger.deposit(bob, "INR", 100_000, "d-" + run);              // ₹1,000

        // 20 threads each try to reserve ₹100 at the same moment. Only 10 can fit.
        ExecutorService pool = Executors.newFixedThreadPool(20);
        List<Future<Boolean>> attempts = IntStream.range(0, 20)
                .mapToObj(i -> pool.submit(() -> {
                    try {
                        return ledger.placeHold(buyHold(nextOrderId(), bob, 1, 10_000));
                    } catch (InsufficientFundsException e) {
                        return false;
                    }
                }))
                .toList();
        long succeeded = 0;
        for (Future<Boolean> f : attempts) {
            if (f.get()) succeeded++;
        }
        pool.shutdown();

        assertEquals(10, succeeded, "exactly ₹1000 / ₹100 holds can succeed, never 11");
        assertEquals(new Balance("INR", 0, 100_000), balance(bob, "INR"));
    }

    /**
     * Regression test. A trader's FIRST hold also creates their HELD account, and that INSERT locks HELD before
     * AVAILABLE, the opposite of the usual order. Simultaneous first orders could therefore deadlock, and MySQL
     * killed one of them. It takes two waves: one order still creating the account while another already sees it.
     * More threads than database connections (10) gives exactly that; many fresh traders, as each can only hit it once.
     */
    @Test
    void simultaneousFirstOrdersOfANewTraderAllSucceed() throws Exception {
        int orders = 20;
        try (ExecutorService pool = Executors.newFixedThreadPool(orders)) {
            for (int round = 0; round < 40; round++) {
                String trader = "new" + round + "-" + run;
                ledger.deposit(trader, "INR", 200_000, "d-" + trader);
                List<Future<Boolean>> attempts = IntStream.range(0, orders)
                        .mapToObj(i -> pool.submit(() -> ledger.placeHold(buyHold(nextOrderId(), trader, 1, 10_000))))
                        .toList();
                for (Future<Boolean> attempt : attempts) {
                    assertTrue(attempt.get());
                }
                assertEquals(new Balance("INR", 0, 200_000), balance(trader, "INR"));
            }
        }
    }

    /**
     * Regression test for a bug the live stress test found. MySQL REPEATABLE READ: a transaction's plain SELECTs
     * all read ONE snapshot, taken at its first read. If another transaction creates an account after that,
     * our "INSERT ... ON DUPLICATE KEY" is a no-op AND a plain re-SELECT still can't see the row.
     * Here we force that interleaving deterministically.
     */
    @Test
    void accountCreatedByAConcurrentTransactionIsStillFound() throws Exception {
        String carol = "carol-" + run;
        tx.executeWithoutResult(status -> {
            jdbc.sql("SELECT COUNT(*) FROM accounts").query(Long.class).single();   // snapshot taken here

            // Meanwhile, another thread creates carol's accounts and commits.
            Thread other = Thread.ofPlatform().start(() -> ledger.deposit(carol, "INR", 500, "first-" + run));
            try {
                other.join();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }

            // Our transaction now needs those same accounts.
            assertTrue(journal.post("second-" + run, EntryType.DEPOSIT,
                    List.of(Posting.external("INR", -700), Posting.available(carol, "INR", 700))));
        });

        assertEquals(1_200, balance(carol, "INR").available());
    }

    /** What the three Kafka threads do, at their worst: the same two traders in every batch, and everything twice. */
    @Test
    void batchesSettleInParallelAndDuplicatesInsideThemDoNotCount() throws Exception {
        int threads = 3, trades = 60;
        ledger.deposit(alice, "RELIANCE", 10_000, "d1-" + run);
        ledger.deposit(bob, "INR", 1_000_000_000, "d2-" + run);
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<Integer>> results = IntStream.range(0, threads).mapToObj(t -> pool.submit(() -> {
                List<EngineEvent> events = new ArrayList<>();
                for (int i = 0; i < trades; i++) {
                    long sell = nextOrderId();
                    long buy = nextOrderId();
                    ledger.placeHold(sellHold(sell, alice, 5));
                    ledger.placeHold(buyHold(buy, bob, 3, 250_000));
                    TradeExecuted trade = trade("B-" + t + "-" + i + "-" + run, buy, sell, 240_000, 3);
                    events.add(trade);
                    events.add(trade);
                    events.add(new OrderUpdated("x", "RELIANCE", 1, sell, OrderState.CANCELLED, 0, 2, null));
                }
                return ledger.apply(events) + ledger.apply(events); // and Kafka delivers the whole batch again
            })).toList();
            for (Future<Integer> r : results) {
                assertEquals(2 * trades, r.get(), "one settlement and one release each");
            }
        }
        int shares = threads * trades * 3;
        assertEquals(new Balance("RELIANCE", shares, 0), balance(bob, "RELIANCE"));
        assertEquals(new Balance("RELIANCE", 10_000 - shares, 0), balance(alice, "RELIANCE"));
        assertEquals(new Balance("INR", 1_000_000_000 - shares * 240_000L, 0), balance(bob, "INR"));
        assertTrue(reconciliation.run().ok());
    }

    /** A posting that has no other side must be found, also once the check has moved past its entry. Undone afterwards. */
    @Test
    void anUnbalancedEntryIsFoundAndRemembered() {
        ledger.deposit(alice, "INR", 1_000, "u-" + run);
        long account = jdbc.sql("SELECT id FROM accounts WHERE owner = ? AND asset = 'INR' AND kind = 'AVAILABLE'").param(alice)
                .query(Long.class).single();
        try {
            tx.executeWithoutResult(status -> {
                long entry = jdbc.sql("INSERT INTO journal_entries (reference, entry_type, created_at) VALUES (?, 'DEPOSIT', NOW(6) - INTERVAL 2 MINUTE)")
                        .param("broken-" + run).update() > 0
                        ? jdbc.sql("SELECT LAST_INSERT_ID()").query(Long.class).single() : 0;
                jdbc.sql("INSERT INTO postings (entry_id, account_id, amount) VALUES (?, ?, 1)").param(entry).param(account).update();

                assertEquals(1L, reconciliation.run().violations().get("unbalancedEntries"), "found");
                assertEquals(1L, reconciliation.run().violations().get("unbalancedEntries"), "remembered, not checked again");
                status.setRollbackOnly();
            });
        } finally {
            reconciliation.forget(); // it remembers an entry that the rollback took away again
        }
    }

    @Test
    void aBatchIsAllOrNothing() {
        ledger.deposit(alice, "RELIANCE", 10, "d1-" + run);
        ledger.deposit(bob, "INR", 1_000_000, "d2-" + run);
        long sell = nextOrderId();
        long buy = nextOrderId();
        ledger.placeHold(sellHold(sell, alice, 10));
        ledger.placeHold(buyHold(buy, bob, 2, 250_000));
        TradeExecuted good = trade("G-" + run, buy, sell, 250_000, 1);
        TradeExecuted bad = trade("X-" + run, nextOrderId(), sell, 250_000, 1); // nobody reserved money for this one

        assertThrows(MissingHoldException.class, () -> ledger.apply(List.of(good, bad)));

        assertEquals(0, ledger.balances(bob).stream().filter(b -> b.asset().equals("RELIANCE")).count());
        assertEquals(1, ledger.apply(List.of(good)), "and the good one can still be settled");
    }

    @Test
    void releasingAHoldThatNeverArrivedBlocksItFromArrivingLate() {
        ledger.deposit(bob, "INR", 1_000_000, "d-" + run);
        long order = nextOrderId();

        assertFalse(ledger.releaseAll(order), "nothing to release yet: the hold request is still in flight");

        assertThrows(HoldVoidedException.class, () -> ledger.placeHold(buyHold(order, bob, 1, 250_000)));
        assertEquals(new Balance("INR", 1_000_000, 0), balance(bob, "INR"), "no money is stuck");
        assertFalse(ledger.releaseAll(order), "and repeating the release is harmless");
    }

    @Test
    void releaseAllUndoesAHoldWhoseReplyWasLost() {
        ledger.deposit(bob, "INR", 1_000_000, "d-" + run);
        long order = nextOrderId();
        ledger.placeHold(buyHold(order, bob, 2, 250_000));

        assertTrue(ledger.releaseAll(order));
        assertFalse(ledger.releaseAll(order));

        assertEquals(new Balance("INR", 1_000_000, 0), balance(bob, "INR"));
    }

    @Test
    void portfolioTracksAverageCostAndRealisedProfit() {
        ledger.deposit(alice, "RELIANCE", 20, "d1-" + run);
        ledger.deposit(bob, "INR", 10_000_000, "d2-" + run);
        ledger.deposit(alice, "INR", 10_000_000, "d3-" + run);
        long sell = nextOrderId();
        long buy = nextOrderId();
        ledger.placeHold(sellHold(sell, alice, 20));
        ledger.placeHold(buyHold(buy, bob, 20, 260_000));
        ledger.settle(trade("P1-" + run, buy, sell, 240_000, 10));
        ledger.settle(trade("P2-" + run, buy, sell, 260_000, 10));      // bob: 20 shares, average 2500

        long bobSells = nextOrderId();
        long aliceBuys = nextOrderId();
        ledger.placeHold(sellHold(bobSells, bob, 5));
        ledger.placeHold(buyHold(aliceBuys, alice, 5, 270_000));
        ledger.settle(trade("P3-" + run, aliceBuys, bobSells, 270_000, 5));

        Portfolio.View view = portfolio.of(bob);
        assertEquals(List.of(new Portfolio.Position("RELIANCE", 15, 0, 15 * 250_000)), view.positions());
        assertEquals(5 * (270_000 - 250_000), view.realisedPnl());
        assertEquals(3, view.recentFills().size());
        assertEquals("P3-" + run, view.recentFills().getFirst().tradeId(), "newest first");
    }
}
