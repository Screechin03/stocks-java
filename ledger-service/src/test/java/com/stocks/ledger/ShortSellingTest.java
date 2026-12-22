package com.stocks.ledger;

import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.contracts.Purpose;
import com.stocks.contracts.Side;
import com.stocks.ledger.domain.Hold;
import com.stocks.ledger.domain.LedgerExceptions.InsufficientFundsException;
import com.stocks.ledger.domain.LedgerExceptions.ShortNotPossibleException;
import com.stocks.ledger.domain.LedgerService;
import com.stocks.ledger.domain.LedgerService.Balance;
import com.stocks.ledger.domain.PastBalances;
import com.stocks.ledger.domain.Portfolio;
import com.stocks.ledger.domain.Reconciliation;
import com.stocks.ledger.domain.ShortPosition;
import com.stocks.ledger.domain.ShortRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** Selling shares you don't have. Bob borrows, alice is the normal trader on the other side. Prices in paise. */
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "spring.kafka.admin.auto-create=false"})
@Import(MySqlContainerConfig.class)
class ShortSellingTest {

    private static final AtomicLong IDS = new AtomicLong(5_000_000);
    private static final long UPPER = 120_000; // the price band ends at ₹1200, the stock costs ₹1000
    private static final long CASH = 10_000_000; // ₹1,00,000

    @Autowired LedgerService ledger;
    @Autowired Reconciliation reconciliation;
    @Autowired Portfolio portfolio;
    @Autowired PastBalances past;
    @Autowired ShortRepository shorts;

    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String alice = "alice-" + run;
    private final String bob = "bob-" + run;

    @BeforeEach
    void money() {
        ledger.deposit(bob, "INR", CASH, "b-" + run);
        ledger.deposit(alice, "INR", 100 * CASH, "a-" + run);
        ledger.deposit(alice, "TCS", 1_000, "s-" + run);
    }

    @AfterEach
    void booksAlwaysBalance() {
        Reconciliation.Report report = reconciliation.run();
        assertTrue(report.ok(), "reconciliation failed: " + report.violations());
    }

    private long hold(String owner, Side side, Purpose purpose, long price, long quantity) {
        long id = IDS.incrementAndGet();
        ledger.placeHold(new Hold(id, owner, "TCS", side, purpose, price, quantity, quantity));
        return id;
    }

    private long sellShort(long quantity) {
        return hold(bob, Side.SELL, Purpose.SHORT, ShortPosition.depositPerShare(UPPER), quantity);
    }

    private long buyBack(long quantity) {
        return hold(bob, Side.BUY, Purpose.COVER, 0, quantity);
    }

    private TradeExecuted trade(long buy, long sell, long price, long quantity) {
        String id = "T" + IDS.incrementAndGet();
        return new TradeExecuted("E-" + id, "TCS", 1, id, price, quantity, buy, sell, Side.BUY, 0, 0);
    }

    /** bob sells short to alice */
    private void opened(long quantity, long price) {
        ledger.settle(trade(hold(alice, Side.BUY, Purpose.NORMAL, UPPER, quantity), sellShort(quantity), price, quantity));
    }

    /** bob buys back from alice */
    private void closed(long quantity, long price) {
        ledger.settle(trade(buyBack(quantity), hold(alice, Side.SELL, Purpose.NORMAL, 0, quantity), price, quantity));
    }

    private Balance bobs(String asset) {
        return ledger.balances(bob).stream().filter(b -> b.asset().equals(asset)).findFirst().orElse(new Balance(asset, 0, 0));
    }

    private ShortPosition position() {
        return shorts.of(bob).getFirst();
    }

    @Test
    void theProceedsAndADepositAreLocked() {
        opened(10, 100_000);

        assertEquals(new Balance("TCS", 0, 0, 10, 0), bobs("TCS"), "he owes 10 shares");
        assertEquals(new Balance("INR", CASH - 200_000, 0, 0, 1_200_000), bobs("INR"), "₹10,000 from the sale + 20% of it");
        assertEquals(1_010, ledger.balances(alice).stream().filter(b -> b.asset().equals("TCS")).findFirst().orElseThrow().available(),
                "alice can't tell the difference: her shares are real");
        assertEquals(109_090, position().limitPaise(), "collateral ₹1200 per share is 110% of ₹1090.90");
    }

    @Test
    void youEarnWhenThePriceFalls() {
        opened(10, 100_000);
        closed(4, 90_000);

        Portfolio.View half = portfolio.of(bob);
        assertEquals(4 * 10_000, half.realisedPnl());
        assertEquals(new Portfolio.Short("TCS", 6, 0, 600_000, 720_000, 109_090), half.shorts().getFirst());
        assertTrue(half.positions().isEmpty(), "borrowed shares are not his");

        closed(6, 80_000);

        assertEquals(new Balance("INR", CASH + 40_000 + 120_000, 0), bobs("INR"), "all collateral is back, and the profit");
        assertEquals(new Balance("TCS", 0, 0), bobs("TCS"));
        assertEquals(160_000, portfolio.of(bob).realisedPnl());
        assertTrue(shorts.of(bob).isEmpty());
    }

    @Test
    void youLoseWhenItRises() {
        opened(10, 100_000);
        closed(10, 109_000);
        assertEquals(new Balance("INR", CASH - 90_000, 0), bobs("INR"));
        assertEquals(-90_000, portfolio.of(bob).realisedPnl());
    }

    /** ₹1500 is far above what ₹1200 collateral can pay. Bob loses the deposit and not one paisa more. */
    @Test
    void aPriceJumpCostsTheDepositAndTheExchangePaysTheRest() {
        opened(10, 100_000);
        closed(4, 150_000);
        assertEquals(1_200_000 - 600_000, position().collateral(), "4 shares cost more than their part, the other 6 help out");

        closed(6, 150_000);

        assertEquals(new Balance("INR", CASH - 200_000, 0), bobs("INR"));
        assertEquals(new Balance("TCS", 0, 0), bobs("TCS"));
    }

    @Test
    void cancellingGivesTheSharesAndTheDepositBack() {
        long order = sellShort(10);
        assertEquals(new Balance("TCS", 0, 10, 10, 0), bobs("TCS"));
        assertEquals(new Balance("INR", CASH - 240_000, 240_000), bobs("INR"), "20% of the highest possible price");
        assertTrue(portfolio.of(bob).positions().isEmpty());

        ledger.settle(trade(hold(alice, Side.BUY, Purpose.NORMAL, UPPER, 3), order, 100_000, 3));
        assertTrue(ledger.release(order, 7));
        assertFalse(ledger.release(order, 7), "Kafka delivered it twice");

        assertEquals(new Balance("TCS", 0, 0, 3, 0), bobs("TCS"));
        assertEquals(new Balance("INR", CASH - 60_000, 0, 0, 360_000), bobs("INR"));
    }

    @Test
    void nobodyGivesBackMoreThanTheyBorrowed() {
        assertEquals("NOTHING_TO_BUY_BACK", assertThrows(ShortNotPossibleException.class, () -> buyBack(1)).code());
        opened(10, 100_000);
        long first = buyBack(7);
        assertThrows(ShortNotPossibleException.class, () -> buyBack(4), "7 of 10 are being bought back already");

        assertTrue(ledger.release(first, 7), "nobody sold him any");
        assertEquals(0, position().closing());
        assertDoesNotThrow(() -> buyBack(10));
        assertEquals(10, position().closing());
    }

    /** The forced buy-back and the trader press the button in the same millisecond. Only one of them may win. */
    @Test
    void tenBuyBacksAtOnceAndOnlyOneFits() throws Exception {
        opened(10, 100_000);
        try (ExecutorService pool = Executors.newFixedThreadPool(10)) {
            List<Future<Boolean>> attempts = IntStream.range(0, 10).mapToObj(i -> pool.submit(() -> {
                try {
                    buyBack(10);
                    return true;
                } catch (ShortNotPossibleException e) {
                    return false;
                }
            })).toList();
            int won = 0;
            for (Future<Boolean> a : attempts) {
                if (a.get()) won++;
            }
            assertEquals(1, won);
        }
    }

    @Test
    void aRepeatedRequestIsNotRefusedBecauseOfItself() {
        opened(10, 100_000);
        Hold cover = new Hold(IDS.incrementAndGet(), bob, "TCS", Side.BUY, Purpose.COVER, 0, 10, 10);
        assertTrue(ledger.placeHold(cover));
        assertFalse(ledger.placeHold(cover));
        assertEquals(10, position().closing());
    }

    @Test
    void whoOwnsSharesSellsThoseFirst() {
        ledger.deposit(bob, "TCS", 5, "own-" + run);
        assertEquals("OWNS_SHARES", assertThrows(ShortNotPossibleException.class, () -> sellShort(1)).code());

        long sell = hold(bob, Side.SELL, Purpose.NORMAL, 0, 5);
        ledger.settle(trade(hold(alice, Side.BUY, Purpose.NORMAL, UPPER, 5), sell, 100_000, 5));
        sellShort(1);
        assertDoesNotThrow(() -> sellShort(1), "what another open order has borrowed isn't his either");
        assertThrows(InsufficientFundsException.class, () -> sellShort(100_000), "and without a deposit there is no loan");
    }

    /** Both sides of one trade are the same person. Pointless, but the books must survive it. */
    @Test
    void buyingBackFromYourself() {
        opened(10, 100_000);
        long more = sellShort(5);
        ledger.settle(trade(buyBack(5), more, 100_000, 5));
        assertEquals(10, position().quantity());
        assertEquals(new Balance("TCS", 0, 0, 10, 0), bobs("TCS"));
        assertEquals(CASH, bobs("INR").available() + bobs("INR").margin() - 1_000_000);
    }

    @Test
    void everyChangeIsANewVersionAndThePastKnowsTheDebt() {
        opened(10, 100_000);
        long version = position().version();
        assertTrue(shorts.unpublished().stream().anyMatch(s -> s.owner().equals(bob)));
        shorts.published(List.of(position()));
        assertTrue(shorts.unpublished().stream().noneMatch(s -> s.owner().equals(bob)));

        buyBack(3);
        assertTrue(position().version() > version);
        assertTrue(shorts.unpublished().stream().anyMatch(s -> s.owner().equals(bob)));

        Instant soon = Instant.now().plusSeconds(60);
        PastBalances.Moment then = past.of(bob, soon, soon, 1).getFirst();
        assertEquals(1_200_000, then.cashMargin());
        assertEquals(List.of(new Balance("TCS", 0, 0, 10, 0)), then.shares());
    }

    @Test
    void optionsAreExchangedOnceAndPaidOutOnce() {
        String option = "NIFTY50-2612291530-26000-C-" + run;
        assertTrue(ledger.exchange("deal-" + run, bob, "INR", 300_000, option, 20));
        assertFalse(ledger.exchange("deal-" + run, bob, "INR", 300_000, option, 20), "no answer the first time, so asked again");
        assertEquals(20, bobs(option).available());
        assertThrows(InsufficientFundsException.class, () -> ledger.exchange("sell-" + run, bob, option, 21, "INR", 1), "he has 20");

        assertEquals(1, ledger.redeem(option, 12_000));
        assertEquals(0, ledger.redeem(option, 12_000));

        assertEquals(CASH - 300_000 + 20 * 12_000, bobs("INR").available());
        assertEquals(0, bobs(option).available());
    }
}
