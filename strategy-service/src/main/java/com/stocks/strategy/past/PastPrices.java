package com.stocks.strategy.past;

import com.stocks.strategy.Bar;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Real past prices, kept in memory for a while: dragging a slider asks for the same five years again and again, and the
 * free source would soon stop answering.
 */
@Service
public class PastPrices {

    /** How far back, in which steps. Coarser steps reach further: that is what the source offers. */
    public enum Period {
        FIVE_YEARS("1d", "5y", Duration.ofHours(2)),
        ONE_YEAR("1h", "1y", Duration.ofMinutes(30)),
        ONE_MONTH("5m", "1mo", Duration.ofMinutes(10));

        final String interval;
        final String range;
        final Duration fresh;

        Period(String interval, String range, Duration fresh) {
            this.interval = interval;
            this.range = range;
            this.fresh = fresh;
        }
    }

    /** Where they come from. A new source is one new class. */
    public interface Source {

        /** Oldest first. @throws NoPrices if it doesn't know the ticker or doesn't answer */
        List<Bar> load(String ticker, Period period);
    }

    public static class NoPrices extends RuntimeException {
        public NoPrices(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private record Key(String ticker, Period period) {
    }

    private record Loaded(List<Bar> bars, Instant until) {
    }

    private static final Logger log = LoggerFactory.getLogger(PastPrices.class);
    private static final int MAX_LISTS = 40; // a few hundred kB each

    private final Source source;
    private final Clock clock;
    private final Map<Key, Loaded> loaded = new ConcurrentHashMap<>();

    PastPrices(Source source, Clock clock) {
        this.source = source;
        this.clock = clock;
    }

    /**
     * compute() lets one caller per key in and makes the others wait for its result. Without that, ten people opening
     * the page at once would send ten identical requests ("cache stampede").
     */
    public List<Bar> of(String ticker, Period period) {
        Key key = new Key(ticker, period);
        if (loaded.size() >= MAX_LISTS && !loaded.containsKey(key)) {
            loaded.clear(); // crude, but it can't grow forever. A library (Caffeine) would drop the least used one
        }
        return loaded.compute(key, (k, old) -> {
            Instant now = clock.instant();
            if (old != null && now.isBefore(old.until())) return old;
            try {
                return new Loaded(List.copyOf(source.load(ticker, period)), now.plus(period.fresh));
            } catch (NoPrices e) {
                if (old == null) throw e;
                log.warn("{} {}: {}, using the prices we have", ticker, period, e.getMessage());
                return new Loaded(old.bars(), now.plusSeconds(60)); // old prices of the past are still right
            }
        }).bars();
    }
}
