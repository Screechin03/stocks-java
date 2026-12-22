package com.stocks.options.market;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.LongStream;

import static com.stocks.options.market.Contract.INDIA;

/**
 * Which contracts can be traded right now. Like NSE: weekly expiries on Tuesdays at 15:30 and a monthly one on the last
 * Tuesday of the month. Plus one that exists only here: the next full hour, so that you can see an expiry happen.
 */
public final class Calendar {

    public enum Cycle { HOURLY, WEEKLY, MONTHLY }

    public record Expiry(Instant at, Cycle cycle) {
    }

    /** Nothing that expires sooner than this is offered: the price would change faster than you can click. */
    static final Duration AT_LEAST = Duration.ofMinutes(10);
    public static final int STRIKES_EACH_SIDE = 10;
    private static final LocalTime CLOSE = LocalTime.of(15, 30);

    private Calendar() {
    }

    public static List<Expiry> expiries(Instant now) {
        ZonedDateTime here = now.atZone(INDIA);
        TreeSet<Expiry> all = new TreeSet<>((a, b) -> a.at().compareTo(b.at()));
        ZonedDateTime hour = here.truncatedTo(ChronoUnit.HOURS).plusHours(1);
        all.add(new Expiry(later(now, hour, h -> h.plusHours(1)).toInstant(), Cycle.HOURLY));

        ZonedDateTime tuesday = here.toLocalDate().with(TemporalAdjusters.nextOrSame(DayOfWeek.TUESDAY)).atTime(CLOSE).atZone(INDIA);
        tuesday = later(now, tuesday, t -> t.plusWeeks(1));
        for (int i = 0; i < 3; i++) {
            all.add(new Expiry(tuesday.plusWeeks(i).toInstant(), Cycle.WEEKLY));
        }
        LocalDate nextMonth = here.toLocalDate().plusMonths(1);
        Instant monthly = nextMonth.with(TemporalAdjusters.lastInMonth(DayOfWeek.TUESDAY)).atTime(CLOSE).atZone(INDIA).toInstant();
        all.removeIf(e -> e.at().equals(monthly)); // a weekly that is also the monthly is called the monthly
        all.add(new Expiry(monthly, Cycle.MONTHLY));
        return List.copyOf(all);
    }

    private static ZonedDateTime later(Instant now, ZonedDateTime first, java.util.function.UnaryOperator<ZonedDateTime> next) {
        ZonedDateTime t = first;
        while (Duration.between(now, t.toInstant()).compareTo(AT_LEAST) < 0) {
            t = next.apply(t);
        }
        return t;
    }

    /** Strikes around the price, `step` apart. The one nearest to the price is "at the money". */
    public static List<Long> strikes(long spotPaise, long stepPaise) {
        long middle = Math.round((double) spotPaise / stepPaise) * stepPaise;
        return LongStream.rangeClosed(-STRIKES_EACH_SIDE, STRIKES_EACH_SIDE)
                .map(i -> middle + i * stepPaise).filter(k -> k > 0).boxed().toList();
    }
}
