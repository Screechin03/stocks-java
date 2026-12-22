package com.stocks.agent.coach;

import com.stocks.agent.coach.Activity.Trip;
import com.stocks.agent.exchange.Exchange.Order;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * What finishes a skill, in words code can check. The model writes skills, but it may only choose goals from this
 * list: a skill whose end only the model could judge would be a skill nobody can finish for sure. So the AI decides
 * WHAT to practise, and code decides WHEN it is done.
 *
 * @param count   how many times, or over how many trips
 * @param symbol  only in this market; null = any
 * @param percent SMALL_LOSSES only: the largest loss allowed per trip, in percent
 */
public record Goal(Kind kind, int count, String symbol, Double percent) {

    public enum Kind {
        MARKET_BUY(1, 10, "market buy that filled", "market buys that filled", "Buy without a price, at the best ask."),
        LIMIT_ORDER(1, 10, "limit order", "limit orders", "Place an order at a price of your own."),
        LIMIT_FILLED(1, 10, "limit order that filled", "limit orders that filled", "A limit order that the market reached, at least partly."),
        CANCEL(1, 10, "cancelled order", "cancelled orders", "Cancel an order while it still waits."),
        STOP(1, 10, "stop set", "stops set", "A stop of your own: sells (or buys back) if the price falls (or rises) to it."),
        TARGET(1, 10, "target set", "targets set", "A target of your own: sells when the price rises to it."),
        TRIGGER_FIRED(1, 10, "stop or target that fired", "stops or targets that fired", "A stop or target of yours that the price reached."),
        SHORT_COVERED(1, 10, "short bought back", "shorts bought back", "Borrowed shares sold, then bought back (a filled COVER order)."),
        OPTION_DEAL(1, 10, "option deal", "option deals", "A call or put bought or sold on the Options page."),
        STRATEGY(1, 5, "rule run live", "rules run live", "A trading rule started on the Strategies page."),
        MARKETS(2, 6, "market traded", "markets traded", "Different markets with at least one trade."),
        TRIPS(1, 30, "round trip", "round trips", "Shares bought and sold again (or sold short and bought back)."),
        WINNING_TRIPS(1, 20, "winning trip", "winning trips", "Round trips that made money."),
        PROFIT_FACTOR(5, 30, "trip", "trips", "Over your last `count` trips, all wins add up to more than all losses."),
        SMALL_LOSSES(3, 20, "trip in a row", "trips in a row", "Your last `count` trips in a row each lost less than `percent`% (0.5 to 5).");

        final int min;
        final int max;
        final String one;
        final String many;
        final String means;

        Kind(int min, int max, String one, String many, String means) {
            this.min = min;
            this.max = max;
            this.one = one;
            this.many = many;
            this.means = means;
        }

        /** Counts can only grow; for these, progress is a streak or a ratio and can go back. */
        boolean monotonic() {
            return this != PROFIT_FACTOR && this != SMALL_LOSSES;
        }

        /** The list as the model reads it. */
        static String menu() {
            return Arrays.stream(values()).map(k -> String.format(Locale.ROOT, "- %s (count %d to %d): %s", k, k.min, k.max, k.means))
                    .collect(Collectors.joining("\n"));
        }
    }

    /** have of need, and whether it is done. text: what the learner reads, e.g. "2 of 3 limit orders". */
    public record Progress(int have, int need, boolean done, String text) {
    }

    /** What is wrong with this goal, in words the model can fix. Empty = fine. */
    public List<String> problems(Set<String> symbols) {
        List<String> problems = new ArrayList<>();
        if (kind == null) return List.of("goal.kind must be one of " + Arrays.toString(Kind.values()));
        if (count < kind.min || count > kind.max) problems.add("goal.count for " + kind + " must be " + kind.min + " to " + kind.max + ", not " + count);
        if (symbol != null && !symbols.contains(symbol)) problems.add("goal.symbol " + symbol + " is not a market here; use one of " + symbols + " or leave it out");
        if (symbol != null && Set.of(Kind.OPTION_DEAL, Kind.STRATEGY, Kind.MARKETS).contains(kind)) problems.add("goal.symbol can't be used with " + kind);
        if (kind == Kind.SMALL_LOSSES && (percent == null || percent < 0.5 || percent > 5)) problems.add("goal.percent for SMALL_LOSSES must be 0.5 to 5");
        if (kind != Kind.SMALL_LOSSES && percent != null) problems.add("goal.percent is only for SMALL_LOSSES");
        return problems;
    }

    /** How far the learner is, counting only what happened at or after `since`. */
    public Progress progress(Activity a, Instant since) {
        Predicate<Instant> after = t -> t != null && !t.isBefore(since);
        Predicate<String> market = s -> symbol == null || symbol.equals(s);
        List<Order> orders = a.orders().stream().filter(o -> after.test(o.createdAt()) && market.test(o.symbol())).toList();
        var ownTriggers = a.triggers().stream().filter(t -> !t.forced() && after.test(t.updatedAt()) && market.test(t.symbol())).toList();
        List<Trip> trips = a.trips().stream().filter(t -> after.test(t.closedAt()) && market.test(t.symbol())).toList();
        return switch (kind) {
            case MARKET_BUY -> counted(orders.stream().filter(o -> "MARKET".equals(o.type()) && "BUY".equals(o.side()) && o.filledQuantity() > 0).count());
            case LIMIT_ORDER -> counted(orders.stream().filter(o -> "LIMIT".equals(o.type())).count());
            case LIMIT_FILLED -> counted(orders.stream().filter(o -> "LIMIT".equals(o.type()) && o.filledQuantity() > 0).count());
            case CANCEL -> counted(orders.stream().filter(o -> "CANCELLED".equals(o.status())).count());
            case STOP -> counted(ownTriggers.stream().filter(t -> "SELL".equals(t.side()) ? t.lower() != null : t.upper() != null).count());
            case TARGET -> counted(ownTriggers.stream().filter(t -> "SELL".equals(t.side()) ? t.upper() != null : t.lower() != null).count());
            case TRIGGER_FIRED -> counted(ownTriggers.stream().filter(t -> "FIRED".equals(t.status()) || "DONE".equals(t.status())).count());
            case SHORT_COVERED -> counted(orders.stream().filter(o -> "COVER".equals(o.purpose()) && o.filledQuantity() > 0).count());
            case OPTION_DEAL -> counted(a.deals().stream().filter(d -> "DONE".equals(d.status()) && after.test(d.createdAt())).count());
            case STRATEGY -> counted(a.strategies().stream().filter(s -> after.test(s.createdAt())).count());
            case MARKETS -> counted(a.trades().stream().filter(t -> after.test(t.at())).map(t -> t.symbol()).distinct().count());
            case TRIPS -> counted(trips.size());
            case WINNING_TRIPS -> counted(trips.stream().filter(t -> t.pnlPaise() > 0).count());
            case PROFIT_FACTOR -> profitFactor(trips);
            case SMALL_LOSSES -> smallLosses(trips);
        };
    }

    private Progress counted(long n) {
        int have = (int) Math.min(n, count);
        return new Progress(have, count, have >= count, have + " of " + count + " " + (count == 1 ? kind.one : kind.many));
    }

    private Progress profitFactor(List<Trip> trips) {
        if (trips.size() < count) return new Progress(trips.size(), count, false, trips.size() + " of " + count + " trips");
        List<Trip> last = trips.subList(trips.size() - count, trips.size());
        long won = last.stream().mapToLong(Trip::pnlPaise).filter(p -> p > 0).sum();
        long lost = -last.stream().mapToLong(Trip::pnlPaise).filter(p -> p < 0).sum();
        boolean done = won > lost;
        String ratio = lost == 0 ? "no losses" : String.format(Locale.ROOT, "wins over losses %.2f", won / (double) lost);
        return new Progress(done ? count : count - 1, count, done, "Last " + count + " trips: " + ratio + (done ? "" : ". It needs to be above 1"));
    }

    private Progress smallLosses(List<Trip> trips) {
        double limit = percent == null ? 2 : percent;
        int streak = 0;
        for (int i = trips.size() - 1; i >= 0 && trips.get(i).gain() > -limit / 100; i--) streak++;
        int have = Math.min(streak, count);
        String text = String.format(Locale.ROOT, "%d of %d trips in a row under a %s%% loss", have, count, trimmed(limit));
        return new Progress(have, count, have >= count, text);
    }

    private static String trimmed(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
    }
}
