package com.stocks.strategy.live;

import com.stocks.engine.Side;
import com.stocks.strategy.Bar;
import com.stocks.strategy.Sizing;
import com.stocks.strategy.Strategy;
import com.stocks.strategy.Strategy.Wish;
import com.stocks.strategy.live.Exchange.Refused;
import com.stocks.strategy.live.LiveStrategy.Decision;
import com.stocks.strategy.live.LiveStrategy.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

/**
 * Looks after all live strategies, once per second. A CONTROL LOOP: compare what a strategy wants with what it has, and
 * take one step towards it. Each step is stored, so the loop can die at any point and simply go on later.
 *
 *   new bar -> decision stored -> order placed -> outcome known -> money and shares updated
 *
 * The rule's memory (its averages) is not stored at all. It follows from the last bars, so we feed those to a fresh
 * strategy every time. What you can compute again, you can't get wrong in a database.
 */
@Service
public class Runner {

    private static final Logger log = LoggerFactory.getLogger(Runner.class);

    private final LiveStore store;
    private final Exchange exchange;
    private final Clock clock;

    Runner(LiveStore store, Exchange exchange, Clock clock) {
        this.store = store;
        this.exchange = exchange;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${live.every-ms:1000}")
    public void run() {
        for (LiveStrategy s : store.busy()) {
            try {
                step(s);
            } catch (RuntimeException e) { // one that has trouble must not stop the others. Next second, next try
                log.warn("strategy {} will be retried: {}", s.id(), e.toString());
            }
        }
    }

    void step(LiveStrategy s) {
        Optional<Decision> open = store.openDecision(s.id());
        if (open.isPresent()) {
            finish(s, open.get());
        } else if (s.status() == Status.RUNNING) {
            think(s);
        }
    }

    private void think(LiveStrategy s) {
        if (clock.instant().getEpochSecond() < s.lastBar() + 2L * s.seconds()) {
            return; // the next bar can't be finished yet
        }
        List<Bar> bars = exchange.closedBars(s.symbol(), s.seconds(), s.rule().barsNeeded());
        if (bars.isEmpty() || bars.getLast().time() <= s.lastBar()) {
            return;
        }
        Strategy strategy = s.rule().start();
        Wish wish = Wish.KEEP;
        for (Bar bar : bars) wish = strategy.onClose(bar);

        Bar last = bars.getLast();
        long affordable = Sizing.affordable(s.cash(), last.close());
        if (wish == Wish.SHARES && s.quantity() == 0 && affordable > 0) {
            store.decide(s, last.time(), Side.BUY, affordable, clock.instant());
        } else if (wish == Wish.CASH && s.quantity() > 0) {
            store.decide(s, last.time(), Side.SELL, s.quantity(), clock.instant());
        } else {
            store.sawBar(s.id(), last.time(), clock.instant());
            return;
        }
        store.openDecision(s.id()).ifPresent(d -> finish(s, d)); // don't wait a second, the price won't either
    }

    private void finish(LiveStrategy s, Decision d) {
        if (d.orderId() == null) {
            try {
                store.placed(d.requestId(), exchange.order(d.requestId(), s.trader(), s.symbol(), d.side(), d.quantity()));
                log.info("strategy {}: {} {} {}", s.id(), d.side(), d.quantity(), s.symbol());
            } catch (Refused e) {
                store.refused(d, e.getMessage(), clock.instant());
                log.info("strategy {} stopped: {}", s.id(), e.getMessage());
            }
            return;
        }
        exchange.outcome(s.trader(), d.orderId())
                .ifPresent(f -> store.settled(d, f.quantity(), f.valuePaise(), clock.instant()));
    }
}
