package com.stocks.history.past;

import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.OrderCommand;
import com.stocks.contracts.OrderCommand.CancelOrder;
import com.stocks.contracts.OrderCommand.NewOrder;
import com.stocks.contracts.OrderType;
import com.stocks.contracts.Side;
import com.stocks.contracts.Topics;
import com.stocks.history.HistoryServiceTest;
import com.stocks.history.past.TimeMachine.Film;
import com.stocks.history.past.TimeMachine.Step;
import com.stocks.replay.BookSnapshot;
import com.stocks.replay.EngineState;
import com.stocks.replay.PartitionEngine;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 6000 random orders for two stocks that share a partition. The truth is simple: one engine that starts empty and reads
 * everything. The time machine takes every shortcut it has and must say the same.
 */
@HistoryServiceTest
class TimeMachineTest {

    private static final Instant START = Instant.parse("2026-12-01T04:00:00Z");
    private static final int COUNT = 6_000;
    private static final int PARTITION = 1;

    private record Placed(Instant at, OrderCommand command) {
    }

    private static final List<Placed> ORDERS = new ArrayList<>();

    @Autowired TimeMachine machine;
    @Autowired Checkpoints checkpoints;
    @Autowired MockMvc mvc;

    @BeforeAll
    static void trade(@Autowired EmbeddedKafkaBroker broker, @Autowired Checkpoints checkpoints) {
        Random random = new Random(42);
        for (int i = 0; i < COUNT; i++) {
            // One order each second, but in the middle nobody trades for a night.
            Instant at = START.plusSeconds(i).plus(i < COUNT / 2 ? Duration.ZERO : Duration.ofHours(10));
            String symbol = random.nextInt(4) == 0 ? "INFY" : "TCS";
            long id = 1_000_000_000L + i * 1_000_000L; // IDs are time, in microseconds
            OrderCommand command = random.nextInt(4) == 0 && i > 50
                    ? new CancelOrder(1_000_000_000L + (i - 1 - random.nextInt(50)) * 1_000_000L, symbol)
                    : new NewOrder(id, symbol, random.nextBoolean() ? Side.BUY : Side.SELL,
                    random.nextInt(10) == 0 ? OrderType.MARKET : OrderType.LIMIT,
                    random.nextInt(10) == 0 ? 0 : 10_000 + 5L * random.nextInt(40), 1 + random.nextInt(20));
            ORDERS.add(new Placed(at, command));
        }
        var producers = new DefaultKafkaProducerFactory<>(KafkaTestUtils.producerProps(broker), new StringSerializer(), new StringSerializer());
        var kafka = new KafkaTemplate<>(producers);
        for (Placed p : ORDERS) {
            kafka.send(new ProducerRecord<>(Topics.ORDERS, PARTITION, p.at().toEpochMilli(), p.command().symbol(), MessageCodec.encode(p.command())));
        }
        kafka.flush();
        producers.destroy();
        await().atMost(Duration.ofSeconds(30)).until(() -> checkpoints.before(PARTITION, COUNT).map(EngineState::nextOffset).orElse(0L) == COUNT - 1_000);
    }

    /** What really happened, the slow way. */
    private static BookSnapshot truth(String symbol, Instant at) {
        PartitionEngine engine = new PartitionEngine();
        ORDERS.stream().filter(p -> !p.at().isAfter(at)).forEach(p -> engine.handle(p.command()));
        return engine.snapshot(symbol, Integer.MAX_VALUE);
    }

    private void assertFilmIsTrue(String symbol, Instant from, Instant to, int frames) {
        Film film = machine.film(symbol, from, to, frames, Set.of()).orElseThrow();
        assertEquals(frames, film.frames().size());
        assertEquals(to, film.frames().getLast().at());
        for (TimeMachine.Frame frame : film.frames()) {
            BookSnapshot book = truth(symbol, frame.at());
            assertArrayEquals(film.layout().sizes(book), frame.sizes(), symbol + " at " + frame.at());
            assertEquals(book.bids().isEmpty() ? null : book.bids().getFirst().price(), frame.bid());
            assertEquals(book.asks().isEmpty() ? null : book.asks().getFirst().price(), frame.ask());
        }
    }

    @Test
    void everyMomentLooksAsIfWeHadReplayedEverything() {
        Instant end = ORDERS.getLast().at();
        assertFilmIsTrue("TCS", START.minusSeconds(60), end.plusSeconds(60), 40);  // all of it: jumps over checkpoints
        assertFilmIsTrue("INFY", START.plusSeconds(1_950), START.plusSeconds(2_060), 12); // close-up around a checkpoint
        assertFilmIsTrue("TCS", START.plusSeconds(3_010), START.plusSeconds(7_200), 5); // at night: the book just waits
        assertFilmIsTrue("TCS", START.minusSeconds(900), START.minusSeconds(600), 3); // before the first order
    }

    @Test
    void stepsShowEachOrderAndWhatItDid() {
        Instant at = START.plusSeconds(2_500);
        Film film = machine.film("TCS", at.minusSeconds(60), at.plusSeconds(60), 20, Set.of()).orElseThrow();
        List<Step> steps = machine.steps("TCS", at, 15, 10, film.layout(), Set.of()).orElseThrow();
        assertEquals(25, steps.size());
        assertEquals(15, steps.stream().filter(s -> !s.at().isAfter(at)).count());
        for (Step s : steps) {
            assertArrayEquals(film.layout().sizes(truth("TCS", s.at())), s.after().sizes(), "after the order of " + s.at());
            Placed placed = ORDERS.get((int) s.offset());
            assertEquals(placed.command().orderId(), s.orderId());
            assertEquals(placed.command() instanceof NewOrder n ? n.side().name() : null, s.side());
        }
    }

    @Test
    void yourOwnOrdersArePointedOut() {
        Instant at = START.plusSeconds(1_500);
        PartitionEngine engine = new PartitionEngine();
        ORDERS.stream().filter(p -> !p.at().isAfter(at)).forEach(p -> engine.handle(p.command()));
        var book = engine.state(0).books().stream().filter(b -> b.symbol().equals("TCS")).findFirst().orElseThrow();
        var buy = book.bids().getLast();
        var sell = book.asks().getLast();

        Film film = machine.film("TCS", at.minusSeconds(1), at, 2, Set.of(buy.id(), sell.id(), 5L)).orElseThrow();
        assertEquals(Set.of(new TimeMachine.Mine(buy.price(), buy.remaining()), new TimeMachine.Mine(sell.price(), -sell.remaining())),
                Set.copyOf(film.frames().getLast().mine()));
    }

    /** After a restart the recorder goes on from a checkpoint. Nothing may be different then. */
    @Test
    void aCheckpointIsTheWholeTruth() {
        EngineState stored = checkpoints.before(PARTITION, 4_321).orElseThrow();
        PartitionEngine engine = new PartitionEngine();
        for (int i = 0; i < stored.nextOffset(); i++) engine.handle(ORDERS.get(i).command());
        assertEquals(4_000, stored.nextOffset());
        assertEquals(engine.state(4_000), stored);
        assertTrue(checkpoints.before(PARTITION, 999).isEmpty());
        assertEquals(new Checkpoints.Market(PARTITION, ORDERS.stream().filter(p -> p.command().symbol().equals("INFY")).findFirst().orElseThrow().at()),
                checkpoints.market("INFY").orElseThrow());
    }

    @Test
    void theApiAnswersAndRefusesNonsense() throws Exception {
        String from = START.plusSeconds(100).toString();
        String to = START.plusSeconds(200).toString();
        String film = "/api/past/TCS/film?from=" + from + "&to=" + to + "&frames=";
        mvc.perform(get(film + 5)).andExpect(status().isUnauthorized());
        mvc.perform(get(film + 5 + "&mine=1,2").with(jwt())).andExpect(status().isOk())
                .andExpect(jsonPath("$.frames.length()").value(5))
                .andExpect(header().string("Cache-Control", "max-age=3600, private"));
        mvc.perform(get(film.replace("TCS", "NOPE") + 5).with(jwt())).andExpect(status().isNotFound());
        for (String bad : List.of(film + 1, film + 500, "/api/past/TCS/film?from=" + to + "&to=" + from + "&frames=5",
                "/api/past/TCS/film?from=2020-01-01T00:00:00Z&to=" + to + "&frames=5",
                "/api/past/TCS/steps?at=" + to + "&first=0&step=0&columns=5")) {
            mvc.perform(get(bad).with(jwt())).andExpect(status().isBadRequest());
        }
    }
}
