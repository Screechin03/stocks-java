package com.stocks.history.past;

import com.stocks.engine.PriceLevel;
import com.stocks.replay.BookSnapshot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

/**
 * The same price columns for every picture of a film, so that you can compare them: column i is the price
 * {@code first + i * step}, in paise.
 */
record Layout(long first, long step, int columns) {

    static final int MOST = 44;
    private static final int LEVELS = 8;
    private static final int LONELY = 6; // this many times the usual gap away from the next one

    static Layout around(List<BookSnapshot> books) {
        List<List<PriceLevel>> sides = books.stream().flatMap(b -> Stream.of(b.bids(), b.asks()))
                .filter(side -> !side.isEmpty()).map(side -> side.subList(0, Math.min(LEVELS, side.size()))).toList();
        if (sides.isEmpty()) {
            return new Layout(0, 1, 0); // nobody was there
        }
        List<Long> gaps = new ArrayList<>();
        for (List<PriceLevel> side : sides) {
            for (int i = 1; i < side.size(); i++) gaps.add(gap(side, i));
        }
        Collections.sort(gaps);
        long usual = gaps.isEmpty() ? 5 : gaps.get(gaps.size() / 2); // one column per price, if they fit

        long low = Long.MAX_VALUE;
        long high = Long.MIN_VALUE;
        for (List<PriceLevel> side : sides) {
            for (int i = 0; i < side.size(); i++) {
                if (i > 0 && gap(side, i) > LONELY * usual) break; // a forgotten order far away must not squeeze the rest
                low = Math.min(low, side.get(i).price());
                high = Math.max(high, side.get(i).price());
            }
        }
        long step = usual * Math.max(1, Math.ceilDiv(high - low + 2 * usual, usual * (MOST - 1)));
        long first = Math.floorDiv(low, step) * step;
        return new Layout(first, step, (int) (Math.ceilDiv(high - first, step) + 1));
    }

    private static long gap(List<PriceLevel> side, int i) {
        return Math.abs(side.get(i).price() - side.get(i - 1).price());
    }

    /**
     * Shares waiting per column: + to buy, - to sell. Buyers are rounded down and sellers up. A buyer always offers less
     * than the cheapest seller asks, so no column ever has both.
     */
    long[] sizes(BookSnapshot book) {
        long[] sizes = new long[columns];
        for (PriceLevel l : book.bids()) add(sizes, Math.floorDiv(l.price() - first, step), l.quantity());
        for (PriceLevel l : book.asks()) add(sizes, Math.ceilDiv(l.price() - first, step), -l.quantity());
        return sizes;
    }

    private static void add(long[] sizes, long column, long quantity) {
        if (column >= 0 && column < sizes.length) sizes[(int) column] += quantity;
    }
}
