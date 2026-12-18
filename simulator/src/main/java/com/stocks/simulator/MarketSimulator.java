package com.stocks.simulator;

import com.stocks.simulator.Exchange.Instrument;
import com.stocks.simulator.Ladder.Plan;
import com.stocks.simulator.Ladder.Resting;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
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
 * Two bots:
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
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private volatile Map<String, Market> markets = Map.of();
    private boolean healthy = true;

    MarketSimulator(Exchange exchange, SimulatorProperties properties) {
        this.exchange = exchange;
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
            if (markets.isEmpty()) {
                start();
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

    private void start() {
        Map<String, Market> found = new LinkedHashMap<>();
        for (Instrument i : exchange.instruments()) {
            for (String bot : List.of(MAKER, CROWD)) {
                exchange.seed(bot, i.symbol(), SEED_SHARES);
            }
            long start = properties.startPrices().getOrDefault(i.symbol(), (i.lower() + i.upper()) / 2);
            found.put(i.symbol(), new Market(i, new FairPrice(start, i.lower(), i.upper())));
        }
        exchange.seed(MAKER, "INR", SEED_CASH);
        exchange.seed(CROWD, "INR", SEED_CASH);
        markets = found;
        log.info("market open: {}", found.keySet());
    }

    private void trade(Market m, long inventoryChange) {
        Instrument i = m.instrument();
        ThreadLocalRandom random = ThreadLocalRandom.current();
        long fair = m.fair().next(inventoryChange, random);
        long step = Ladder.gridStep(properties.startPrices().getOrDefault(i.symbol(), fair), i.tickSize());

        List<Resting> resting = exchange.resting(MAKER, i.symbol());
        if (resting.stream().anyMatch(Resting::pending)) {
            return; // BACK-PRESSURE: the exchange is still busy with our last batch. Sending more only makes it slower.
        }
        Plan plan = Ladder.plan(Ladder.around(fair, step, i.lower(), i.upper()), resting);
        // Cancels FIRST. Same symbol = same Kafka partition = the engine sees them in this order, so the new bids
        // can't trade with our own old asks.
        plan.cancel().forEach(id -> exchange.cancel(MAKER, id));
        plan.place().forEach(q -> exchange.placeLimit(MAKER, i.symbol(), q));

        int push = m.fair().direction();
        if (push != 0 || random.nextInt(100) < 60) {
            boolean buy = random.nextInt(100) < 50 + 35 * push; // while being pushed, most of the crowd follows
            exchange.placeMarket(CROWD, i.symbol(), buy ? "BUY" : "SELL", random.nextInt(1, 16));
        }
    }
}
