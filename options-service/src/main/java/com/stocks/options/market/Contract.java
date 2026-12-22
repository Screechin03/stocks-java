package com.stocks.options.market;

import com.stocks.options.pricing.BlackScholes.Kind;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * One option: the right to buy (CALL) or sell (PUT) the underlying at the strike, on the expiry moment. European and
 * cash-settled: nobody delivers anything, the holder simply receives max(0, S - K) for a call, max(0, K - S) for a put.
 *
 * Its name is also its asset name in the ledger, so it must be the same forever: NIFTY50-2612291530-26000-C =
 * NIFTY50, expires 29 Dec 2026 at 15:30 India time, strike 26,000, call.
 */
public record Contract(String underlying, Instant expiry, long strikePaise, Kind kind) {

    public static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyMMddHHmm");

    public Contract {
        if (strikePaise <= 0 || strikePaise % 100 != 0) {
            throw new IllegalArgumentException("a strike is a whole number of rupees");
        }
        if (expiry.getEpochSecond() % 60 != 0 || expiry.getNano() != 0) {
            throw new IllegalArgumentException("an expiry is a whole minute");
        }
    }

    public String name() {
        return underlying + "-" + WHEN.format(expiry.atZone(INDIA)) + "-" + strikePaise / 100 + "-" + (kind == Kind.CALL ? "C" : "P");
    }

    public static Contract parse(String name) {
        String[] parts = name.split("-");
        if (parts.length != 4 || parts[0].isBlank() || !parts[3].matches("[CP]") || !parts[2].matches("[1-9][0-9]{0,8}")) {
            throw new IllegalArgumentException("not an option: " + name);
        }
        try {
            Instant expiry = LocalDateTime.parse(parts[1], WHEN).atZone(INDIA).toInstant();
            return new Contract(parts[0], expiry, Long.parseLong(parts[2]) * 100, parts[3].equals("C") ? Kind.CALL : Kind.PUT);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("not an option: " + name);
        }
    }

    /** What one unit pays at expiry, when the underlying is at `settlePaise`. */
    public long payout(long settlePaise) {
        return Math.max(0, kind == Kind.CALL ? settlePaise - strikePaise : strikePaise - settlePaise);
    }

    @Override
    public String toString() {
        return name();
    }
}
