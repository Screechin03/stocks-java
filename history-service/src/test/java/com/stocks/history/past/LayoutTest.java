package com.stocks.history.past;

import com.stocks.engine.PriceLevel;
import com.stocks.replay.BookSnapshot;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class LayoutTest {

    private static PriceLevel level(long price, long quantity) {
        return new PriceLevel(price, quantity, 1);
    }

    private static BookSnapshot book(List<PriceLevel> bids, List<PriceLevel> asks) {
        return new BookSnapshot("TCS", 1, bids, asks);
    }

    @Test
    void oneColumnPerPriceWhenTheyFit() {
        BookSnapshot b = book(List.of(level(1000, 5), level(990, 6)), List.of(level(1010, 7), level(1020, 8)));
        assertEquals(new Layout(990, 10, 4), Layout.around(List.of(b)));
        assertArrayEquals(new long[]{6, 5, -7, -8}, Layout.around(List.of(b)).sizes(b));
    }

    @Test
    void aForgottenOrderFarAwayDoesNotSqueezeTheRest() {
        BookSnapshot b = book(List.of(level(1000, 5), level(990, 6), level(200, 7)), List.of(level(1010, 7), level(1020, 8)));
        assertEquals(new Layout(990, 10, 4), Layout.around(List.of(b)));
        assertArrayEquals(new long[]{6, 5, -7, -8}, Layout.around(List.of(b)).sizes(b));
    }

    @Test
    void anEmptyBookHasNoColumns() {
        BookSnapshot nobody = book(List.of(), List.of());
        Layout none = Layout.around(List.of(nobody));
        assertEquals(0, none.columns());
        assertEquals(0, none.sizes(nobody).length);
    }

    /** Whatever the prices: the near ones all fit, there are never too many columns, and buyers stay left of sellers. */
    @Test
    void randomBooksKeepTheirShapeAndTheirShares() {
        Random random = new Random(7);
        for (int round = 0; round < 500; round++) {
            List<BookSnapshot> books = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                long mid = 100_000 + random.nextInt(8_000);
                List<PriceLevel> bids = new ArrayList<>();
                List<PriceLevel> asks = new ArrayList<>();
                long bid = mid;
                long ask = mid;
                for (int l = 0; l < 8; l++) {
                    bids.add(level(bid -= 1 + random.nextInt(60), 1 + random.nextInt(50)));
                    asks.add(level(ask += 1 + random.nextInt(60), 1 + random.nextInt(50)));
                }
                books.add(book(bids, asks));
            }
            Layout layout = Layout.around(books);
            assertTrue(layout.columns() <= Layout.MOST + 1, "columns: " + layout.columns());
            for (BookSnapshot b : books) {
                long[] sizes = layout.sizes(b);
                long buyers = 0;
                long sellers = 0;
                boolean sellersBegan = false;
                for (long s : sizes) {
                    if (s < 0) { sellers -= s; sellersBegan = true; }
                    if (s > 0) { buyers += s; assertFalse(sellersBegan, "a buyer to the right of a seller"); }
                }
                assertEquals(b.bids().stream().mapToLong(PriceLevel::quantity).sum(), buyers);
                assertEquals(b.asks().stream().mapToLong(PriceLevel::quantity).sum(), sellers);
            }
        }
    }
}
