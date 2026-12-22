package com.stocks.simulator;

import com.stocks.simulator.Exchange.Instrument;
import com.stocks.simulator.Ladder.Plan;
import com.stocks.simulator.Ladder.Resting;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Two bots, on two kinds of markets. House stocks have a price that we make up and that players can push around. Real
 * ones (see Listings) have a price that comes from outside, and the market maker quotes around it. That is how a real
 * index fund (ETF) stays close to its index: not by a rule, but because market makers keep trading it back there.
 *
 *  - bot-maker keeps buy and sell orders around the fair price, so there is always someone to trade with.
 *  - bot-crowd sends small market orders, so that trades happen and candles form.
 */
@Component
class MarketSimulator {

    private static final Logger log = LoggerFactory.getLogger(MarketSimulator.class);
    private static final String MAKER = "bot-maker";
    private static final String CROWD = "bot-crowd";
    private static final long SEED_CASH = 10_000_000_000_000L;   // 10,000 crore rupees, in paise
    private static final long SEED_SHARES = 100_000_000L;

    record Market(Instrument instrument, FairPrice fair) {
    }

    private final Exchange exchange;
    private final SimulatorProperties properties;
    private final Listings listings;
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private volatile Map<String, Market> markets = Map.of();
    private boolean healthy = true;
    private int ticks;

    private final double tickMinutes;

    MarketSimulator(Exchange exchange, SimulatorProperties properties, Listings listings, @Value("${simulator.tick-ms}") long tickMs) {
        this.tickMinutes = tickMs / 60_000.0;
        this.exchange = exchange;
        this.listings = listings;
        this.properties = properties;
    }

    Optional<Market> find(String symbol) {
        return Optional.ofNullable(markets.get(symbol));
    }

    Collection<Market> all() {
        return markets.values();
    }

    @Scheduled(fixedRateString = "${simulator.tick-ms}")
    void tick() throws InterruptedException {
        try {
            if (ticks++ % 10 == 0) { // also notices instruments that were listed in the meantime
                discover();
            }
            Map<String, Long> inventory = exchange.holdings(MAKER);
            List<Callable<Void>> work = new ArrayList<>();
            for (Market m : markets.values()) {
                long change = inventory.getOrDefault(m.instrument().symbol(), SEED_SHARES) - SEED_SHARES;
                work.add(() -> {
                    trade(m, change);
                    return null;
                });
            }
            for (Future<Void> f : workers.invokeAll(work)) {
                f.get(); // surface failures
            }
            if (!healthy) log.info("market is running again");
            healthy = true;
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            if (healthy) log.warn("market paused: {} (retrying every tick)", e.toString());
            healthy = false;
        }
    }

    private void discover() {
        List<Instrument> instruments = exchange.instruments();
        listings.sync(instruments);
        Map<String, Market> all = new LinkedHashMap<>(markets);
        for (Instrument i : instruments) {
            Market known = all.get(i.symbol());
            if (known != null) {
                known.fair().setBand(i.lower(), i.upper());
                continue;
            }
            Optional<Long> start = i.source() == null
                    ? Optional.of(properties.startPrices().getOrDefault(i.symbol(), (i.lower() + i.upper()) / 2))
                    : listings.priceOf(i.symbol()).map(Reference.Now::price);
            if (start.isEmpty()) continue; // a real market whose price we don't know yet
            for (String bot : List.of(MAKER, CROWD)) {
                exchange.seed(bot, "INR", SEED_CASH);
                exchange.seed(bot, i.symbol(), SEED_SHARES);
            }
            all.put(i.symbol(), new Market(i, new FairPrice(start.get(), i.lower(), i.upper(), i.source() != null)));
            log.info("market open: {}", i.symbol());
        }
        markets = all;
    }

    private void trade(Market m, long inventoryChange) {
        Instrument i = m.instrument();
        ThreadLocalRandom random = ThreadLocalRandom.current();
        listings.priceOf(i.symbol()).ifPresent(now -> m.fair().setTarget(now.price())); // a real market leads, we follow
        Dials dials = m.fair().dials();
        if (dials.trendPerMinute() != 0) m.fair().drift(dials.trendPerMinute() / 100 * tickMinutes);
        long fair = m.fair().next(inventoryChange, random);
        long step = i.source() == null
                ? Ladder.gridStep(properties.startPrices().getOrDefault(i.symbol(), fair), i.tickSize(), 0.001 * dials.spread())
                : Ladder.gridStep((i.lower() + i.upper()) / 2, i.tickSize(), 0.0001); // an index moves in small steps

        List<Resting> resting = exchange.resting(MAKER, i.symbol());
        if (resting.stream().anyMatch(Resting::pending)) {
            return; // BACK-PRESSURE: the exchange is still busy with our last batch. Sending more only makes it slower.
        }
        Plan plan = Ladder.plan(Ladder.around(fair, step, i.lower(), i.upper(), dials.liquidity()), resting);
        // Cancels FIRST. Same symbol = same Kafka partition = the engine sees them in this order, so the new bids
        // can't trade with our own old asks.
        plan.cancel().forEach(id -> exchange.cancel(MAKER, id));
        plan.place().forEach(q -> exchange.placeLimit(MAKER, i.symbol(), q));

        int push = m.fair().direction();
        double expected = (push != 0 ? 1 : 0.6) * dials.activity(); // crowd orders this tick, on average
        int orders = (int) expected + (random.nextDouble() < expected % 1 ? 1 : 0);
        for (int n = 0; n < orders; n++) {
            boolean buy = random.nextInt(100) < 50 + 35 * push; // while being pushed, most of the crowd follows
            exchange.placeMarket(CROWD, i.symbol(), buy ? "BUY" : "SELL", random.nextInt(1, 16));
        }
    }
}
