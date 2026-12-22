package com.stocks.history.past;

import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.EngineEvent.OrderState;
import com.stocks.contracts.EngineEvent.OrderUpdated;
import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.contracts.OrderCommand;
import com.stocks.contracts.OrderCommand.NewOrder;
import com.stocks.engine.PriceLevel;
import com.stocks.replay.BookSnapshot;
import com.stocks.replay.EngineState;
import com.stocks.replay.PartitionEngine;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Any order book at any moment: load the newest checkpoint before it and let an engine process the few orders in between.
 *
 * We never stored what the book looked like. We stored what people DID, and that is enough to work out everything else.
 * It only works because the engine is deterministic: no clock, no random numbers, one thread.
 */
@Service
class TimeMachine {

    private final OrdersLog log;
    private final Checkpoints checkpoints;

    TimeMachine(OrdersLog log, Checkpoints checkpoints) {
        this.log = log;
        this.checkpoints = checkpoints;
    }

    /** @param bid,ask best prices, null if nobody was there
     *  @param sizes   see {@link Layout}
     *  @param mine    the asked-for orders that were waiting */
    record Frame(Instant at, Long bid, Long ask, long[] sizes, List<Mine> mine) {
    }

    record Mine(long price, long quantity) {
    }

    record Film(String symbol, Instant since, Layout layout, List<Frame> frames) {
    }

    /** One command and what it did. {@code price} is 0 for a market order, {@code side} null for a cancellation. */
    record Step(long offset, Instant at, long orderId, String side, long price, long quantity, OrderState result,
                List<Deal> deals, Frame after) {
    }

    record Deal(long price, long quantity) {
    }

    Optional<Film> film(String symbol, Instant from, Instant to, int count, Collection<Long> orders) {
        return checkpoints.market(symbol).map(market -> {
            List<Instant> times = moments(from, to, count);
            List<BookSnapshot> books = new ArrayList<>(count);
            List<List<Mine>> mine = new ArrayList<>(count);
            try (Travel travel = new Travel(market.log())) {
                for (Instant time : times) {
                    travel.to(travel.reader.offsetAt(time.plusMillis(1)));
                    books.add(travel.engine.snapshot(symbol, Integer.MAX_VALUE));
                    mine.add(mine(travel.engine, symbol, orders));
                }
            }
            Layout layout = Layout.around(books);
            List<Frame> frames = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                frames.add(frame(times.get(i), books.get(i), layout, mine.get(i)));
            }
            return new Film(symbol, market.since(), layout, frames);
        });
    }

    /** The last {@code before} commands for this stock until {@code at}, and the first {@code after} ones that followed. */
    Optional<List<Step>> steps(String symbol, Instant at, int before, int after, Layout layout, Collection<Long> orders) {
        return checkpoints.market(symbol).map(market -> {
            try (Travel travel = new Travel(market.log())) {
                long now = travel.reader.offsetAt(at.plusMillis(1));
                travel.to(Math.max(0, now - 2 * Recorder.EVERY)); // other stocks share this log, so look back further
                ArrayDeque<Step> past = new ArrayDeque<>();
                List<Step> next = new ArrayList<>();
                long until = now + 2 * Recorder.EVERY;
                ConsumerRecord<String, String> record;
                while (next.size() < after && (record = travel.reader.next(until)) != null) {
                    OrderCommand command = Recorder.read(record);
                    if (command == null) continue;
                    List<EngineEvent> events = travel.engine.handle(command);
                    if (!command.symbol().equals(symbol) || events.isEmpty()) continue; // changed nothing here
                    boolean gone = record.offset() < now;
                    Step step = step(record, command, events, travel.engine, layout, orders);
                    if (!gone) next.add(step);
                    else {
                        past.add(step);
                        if (past.size() > before) past.poll();
                    }
                }
                List<Step> all = new ArrayList<>(past);
                all.addAll(next);
                return all;
            }
        });
    }

    private static Step step(ConsumerRecord<String, String> record, OrderCommand command, List<EngineEvent> events,
                             PartitionEngine engine, Layout layout, Collection<Long> orders) {
        Instant at = Instant.ofEpochMilli(record.timestamp());
        List<Deal> deals = events.stream().filter(TradeExecuted.class::isInstance).map(TradeExecuted.class::cast)
                .map(t -> new Deal(t.pricePaise(), t.quantity())).toList();
        OrderUpdated result = (OrderUpdated) events.getLast(); // always the incoming order itself
        Frame after = frame(at, engine.snapshot(command.symbol(), Integer.MAX_VALUE), layout, mine(engine, command.symbol(), orders));
        return command instanceof NewOrder n
                ? new Step(record.offset(), at, n.orderId(), n.side().name(), n.pricePaise(), n.quantity(), result.state(), deals, after)
                : new Step(record.offset(), at, command.orderId(), null, 0, result.releasedQuantity(), result.state(), deals, after);
    }

    private static List<Mine> mine(PartitionEngine engine, String symbol, Collection<Long> orders) {
        return engine.resting(symbol, orders).stream().map(l -> new Mine(l.price(), l.quantity())).toList();
    }

    private static Frame frame(Instant at, BookSnapshot book, Layout layout, List<Mine> mine) {
        return new Frame(at, best(book.bids()), best(book.asks()), layout.sizes(book), mine);
    }

    private static Long best(List<PriceLevel> side) {
        return side.isEmpty() ? null : side.getFirst().price();
    }

    /** Evenly spread, the first and the last included. */
    static List<Instant> moments(Instant from, Instant to, int count) {
        Duration length = Duration.between(from, to);
        List<Instant> moments = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            moments.add(count == 1 ? to : from.plus(length.multipliedBy(i).dividedBy(count - 1)));
        }
        return moments;
    }

    /** An engine that can be taken forward to any offset, the cheapest way. */
    private final class Travel implements AutoCloseable {

        final OrdersLog.Reader reader;
        private final int partition;
        PartitionEngine engine;
        private long position = -1;

        Travel(int partition) {
            this.partition = partition;
            this.reader = log.open(partition);
        }

        void to(long offset) {
            if (engine == null || offset - position > Recorder.EVERY) {
                Optional<EngineState> checkpoint = checkpoints.before(partition, offset);
                long start = checkpoint.map(EngineState::nextOffset).orElse(0L);
                if (start > position) { // it is a shortcut only if it is ahead of us
                    engine = checkpoint.map(PartitionEngine::new).orElseGet(PartitionEngine::new);
                    position = start;
                    reader.goTo(start);
                }
            }
            for (ConsumerRecord<String, String> record; (record = reader.next(offset)) != null; ) {
                OrderCommand command = Recorder.read(record);
                if (command != null) engine.handle(command);
            }
            position = Math.max(position, offset);
        }

        @Override
        public void close() {
            reader.close();
        }
    }
}
