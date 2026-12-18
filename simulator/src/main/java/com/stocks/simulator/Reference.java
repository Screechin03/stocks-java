package com.stocks.simulator;

import java.time.Instant;
import java.util.List;

/**
 * What the real world says about one index or share. Prices in paise; one index point counts as one rupee.
 *
 * @param updated when the real price was last set
 * @param opens   the latest regular session: its start and end
 * @param minutes closing price of every minute of that session, oldest first
 */
record Reference(String ticker, String name, long price, long previousClose, Instant updated, Instant opens,
                 Instant closes, List<Long> minutes) {

    enum State {
        /** the real market is open and we follow it */
        LIVE,
        /** the real market is closed: its last session runs again */
        REPLAY,
        /** the market should be open, but the source has gone quiet */
        LATE
    }

    /** @param at for REPLAY: the moment of the old session that is being shown. Otherwise when the price was set. */
    record Now(long price, State state, Instant at) {
    }

    boolean openAt(Instant now) {
        return !now.isBefore(opens) && now.isBefore(closes);
    }

    /**
     * The price to follow right now.
     *
     * The replay needs no stored position: it is calculated from the clock, so after a restart, or on a second
     * instance, it carries on at the same minute. Between two minutes we draw a straight line.
     */
    Now at(Instant now, int replaySpeed) {
        if (openAt(now)) {
            return new Now(price, updated.isBefore(now.minusSeconds(180)) ? State.LATE : State.LIVE, updated);
        }
        if (minutes.size() < 2) {
            return new Now(price, State.REPLAY, updated);
        }
        double position = now.toEpochMilli() / 60_000.0 * replaySpeed % (minutes.size() - 1);
        int i = (int) position;
        double part = position - i;
        long between = Math.round(minutes.get(i) * (1 - part) + minutes.get(i + 1) * part);
        return new Now(between, State.REPLAY, opens.plusSeconds((long) (position * 60)));
    }
}
