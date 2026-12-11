package com.stocks.engine;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OrderBookTest {

    private static final String SYM = "RELIANCE";
    private OrderBook book;

    @BeforeEach
    void setUp() {
        book = new OrderBook(SYM);
    }

    private MatchResult limit(long id, Side side, long price, long qty) {
        return book.submit(Order.limit(id, SYM, side, price, qty));
    }

    private MatchResult market(long id, Side side, long qty) {
        return book.submit(Order.market(id, SYM, side, qty));
    }

    /** The book from the quiz: ₹100×5 (A=1), ₹100×3 (B=2), ₹99×10 (C=3). */
    private void quizBids() {
        limit(1, Side.BUY, 10_000, 5);
        limit(2, Side.BUY, 10_000, 3);
        limit(3, Side.BUY, 9_900, 10);
    }

    @Nested
    @DisplayName("resting")
    class Resting {

        @Test
        void limitOrderWithNoCounterpartyRests() {
            MatchResult r = limit(1, Side.BUY, 10_000, 5);

            assertEquals(MatchResult.Outcome.RESTING, r.outcome());
            assertTrue(r.trades().isEmpty());
            assertEquals(5, r.restingQuantity());
            assertEquals(10_000, book.bestBid().getAsLong());
            assertTrue(book.bestAsk().isEmpty());
        }

        @Test
        void nonCrossingOrdersBothRest() {
            limit(1, Side.BUY, 10_000, 5);
            limit(2, Side.SELL, 10_100, 5);

            assertEquals(10_000, book.bestBid().getAsLong());
            assertEquals(10_100, book.bestAsk().getAsLong());
            assertEquals(2, book.restingOrderCount());
        }

        @Test
        void bidsSortHighestFirstAndAsksLowestFirst() {
            limit(1, Side.BUY, 9_900, 1);
            limit(2, Side.BUY, 10_000, 1);
            limit(3, Side.SELL, 10_200, 1);
            limit(4, Side.SELL, 10_100, 1);

            assertEquals(List.of(10_000L, 9_900L), book.bidLevels(10).stream().map(PriceLevel::price).toList());
            assertEquals(List.of(10_100L, 10_200L), book.askLevels(10).stream().map(PriceLevel::price).toList());
        }

        @Test
        void sameOrderIdCannotRestTwice() {
            limit(1, Side.BUY, 10_000, 5);
            MatchResult r = limit(1, Side.BUY, 10_000, 5);

            assertEquals(MatchResult.Outcome.REJECTED, r.outcome());
            assertEquals(5, book.bidLevels(1).getFirst().quantity(), "rejected order must not touch the book");
        }
    }

    @Nested
    @DisplayName("market orders")
    class MarketOrders {

        @Test
        void quizMarketSellFillsByPriceThenTime() {
            quizBids();

            MatchResult r = market(10, Side.SELL, 7);

            assertEquals(MatchResult.Outcome.FILLED, r.outcome());
            assertEquals(2, r.trades().size());
            Trade first = r.trades().get(0);
            Trade second = r.trades().get(1);
            assertEquals(1, first.buyOrderId());   // A first: arrived first at the best price
            assertEquals(5, first.quantity());
            assertEquals(10_000, first.price());
            assertEquals(2, second.buyOrderId());  // then B, partially
            assertEquals(2, second.quantity());
            assertEquals(10_000, second.price());
            // Remaining quantities after each trade: A done, seller has 2 left; then B has 1 left, seller done.
            assertEquals(0, first.buyRemaining());
            assertEquals(2, first.sellRemaining());
            assertEquals(1, second.buyRemaining());
            assertEquals(0, second.sellRemaining());

            // B keeps 1 share and still sits first in the ₹100 queue; C untouched.
            assertEquals(List.of(2L), book.orderIdsAt(Side.BUY, 10_000));
            assertEquals(1, book.remainingOf(2));
            assertEquals(10, book.remainingOf(3));
            assertEquals(List.of(new PriceLevel(10_000, 1, 1), new PriceLevel(9_900, 10, 1)), book.bidLevels(10));
        }

        @Test
        void marketOrderSweepsMultipleLevels() {
            quizBids();

            MatchResult r = market(10, Side.SELL, 12);

            assertEquals(MatchResult.Outcome.FILLED, r.outcome());
            assertEquals(List.of(10_000L, 10_000L, 9_900L), r.trades().stream().map(Trade::price).toList());
            assertEquals(List.of(new PriceLevel(9_900, 6, 1)), book.bidLevels(10));
        }

        @Test
        void unfilledRemainderOfMarketOrderExpiresAndNeverRests() {
            limit(1, Side.SELL, 10_000, 3);

            MatchResult r = market(2, Side.BUY, 5);

            assertEquals(MatchResult.Outcome.EXPIRED, r.outcome());
            assertEquals(3, r.filledQuantity());
            assertEquals(2, r.expiredQuantity());
            assertEquals(0, r.restingQuantity());
            assertTrue(book.bestBid().isEmpty(), "market orders must never rest");
            assertTrue(book.bestAsk().isEmpty());
        }

        @Test
        void marketOrderOnEmptyBookExpiresCompletely() {
            MatchResult r = market(1, Side.BUY, 5);

            assertEquals(MatchResult.Outcome.EXPIRED, r.outcome());
            assertTrue(r.trades().isEmpty());
            assertEquals(5, r.expiredQuantity());
        }
    }

    @Nested
    @DisplayName("limit orders")
    class LimitOrders {

        @Test
        void quizLimitSellStopsAtItsPriceAndRestsTheRemainder() {
            quizBids();

            MatchResult r = limit(10, Side.SELL, 10_000, 10);

            assertEquals(MatchResult.Outcome.RESTING, r.outcome());
            assertEquals(8, r.filledQuantity());   // A 5 + B 3
            assertEquals(2, r.restingQuantity());
            assertTrue(r.trades().stream().allMatch(t -> t.price() == 10_000));
            assertEquals(10, book.remainingOf(3), "C at ₹99 is below the seller's limit and must not trade");
            assertEquals(10_000, book.bestAsk().getAsLong());
            assertEquals(9_900, book.bestBid().getAsLong());
        }

        @Test
        void tradeHappensAtRestingPriceNotIncomingPrice() {
            limit(1, Side.SELL, 10_000, 5);

            MatchResult r = limit(2, Side.BUY, 10_500, 5); // willing to pay ₹105

            assertEquals(10_000, r.trades().getFirst().price(), "buyer gets price improvement: pays the maker's ₹100");
        }

        @Test
        void exactMatchFillsBothAndLeavesEmptyBook() {
            limit(1, Side.SELL, 10_000, 5);

            MatchResult r = limit(2, Side.BUY, 10_000, 5);

            assertEquals(MatchResult.Outcome.FILLED, r.outcome());
            assertEquals(0, book.restingOrderCount());
            assertTrue(book.bidLevels(10).isEmpty());
            assertTrue(book.askLevels(10).isEmpty());
        }

        @Test
        void tradeRecordsBuyerSellerAndAggressor() {
            limit(1, Side.BUY, 10_000, 5);

            Trade t = limit(2, Side.SELL, 10_000, 5).trades().getFirst();

            assertEquals(1, t.buyOrderId());
            assertEquals(2, t.sellOrderId());
            assertEquals(Side.SELL, t.aggressorSide());
        }

        @Test
        void tradeIdsAreDeterministicAndSequentialPerSymbol() {
            quizBids();

            List<Trade> trades = market(10, Side.SELL, 18).trades();

            assertEquals(List.of("RELIANCE-1", "RELIANCE-2", "RELIANCE-3"),
                    trades.stream().map(Trade::tradeId).toList());
        }
    }

    @Nested
    @DisplayName("cancellation")
    class Cancellation {

        @Test
        void cancelRemovesOrderAndReturnsRemainingQuantity() {
            limit(1, Side.BUY, 10_000, 5);

            CancelResult c = book.cancel(1);

            assertTrue(c.cancelled());
            assertEquals(5, c.cancelledQuantity());
            assertTrue(book.bestBid().isEmpty(), "empty price level must be removed");
        }

        @Test
        void cancelAfterPartialFillReturnsOnlyUnfilledPart() {
            limit(1, Side.BUY, 10_000, 5);
            market(2, Side.SELL, 3);

            CancelResult c = book.cancel(1);

            assertEquals(2, c.cancelledQuantity(), "the ledger must release the hold only on the unfilled 2");
        }

        @Test
        void cancelledOrderIsNeverMatched() {
            quizBids();
            book.cancel(1); // A leaves; B is now first at ₹100

            Trade t = market(10, Side.SELL, 1).trades().getFirst();

            assertEquals(2, t.buyOrderId());
        }

        @Test
        void cancelKeepsTheRestOfTheQueueInOrder() {
            limit(1, Side.BUY, 10_000, 1);
            limit(2, Side.BUY, 10_000, 1);
            limit(3, Side.BUY, 10_000, 1);

            book.cancel(2);

            assertEquals(List.of(1L, 3L), book.orderIdsAt(Side.BUY, 10_000));
        }

        @Test
        void cancellingUnknownFilledOrAlreadyCancelledOrderIsANoOp() {
            limit(1, Side.BUY, 10_000, 5);
            market(2, Side.SELL, 5);               // order 1 is now fully filled
            limit(3, Side.BUY, 10_000, 5);
            book.cancel(3);

            assertFalse(book.cancel(1).cancelled());   // filled
            assertFalse(book.cancel(3).cancelled());   // already cancelled
            assertFalse(book.cancel(999).cancelled()); // never existed
        }
    }

    @Test
    void orderForAnotherSymbolIsRejected() {
        MatchResult r = book.submit(Order.limit(1, "TCS", Side.BUY, 10_000, 5));
        assertEquals(MatchResult.Outcome.REJECTED, r.outcome());
    }
}
