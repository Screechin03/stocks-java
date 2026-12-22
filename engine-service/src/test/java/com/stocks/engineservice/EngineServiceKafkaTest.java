package com.stocks.engineservice;

import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.EngineEvent.OrderState;
import com.stocks.contracts.EngineEvent.OrderUpdated;
import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.contracts.EngineTimes;
import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.OrderCommand;
import com.stocks.contracts.OrderCommand.NewOrder;
import com.stocks.contracts.OrderType;
import com.stocks.contracts.Side;
import com.stocks.contracts.Topics;
import com.stocks.replay.EngineState;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.RecordsToDelete;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;
import java.util.stream.StreamSupport;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The real engine-service with a real (embedded, in-JVM) Kafka broker. Proves the Kafka wiring, the transactional
 * publish, poison-message handling, and that a consumer restart rebuilds the books by replay WITHOUT re-publishing.
 */
@SpringBootTest(properties = {"spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}", "engine.snapshot-every=3"})
@EmbeddedKafka(partitions = Topics.PARTITIONS, brokerProperties = {
        // a single broker can't keep 3 copies of the transaction log
        "transaction.state.log.replication.factor=1",
        "transaction.state.log.min.isr=1"})
class EngineServiceKafkaTest {

    @Autowired EmbeddedKafkaBroker broker;
    @Autowired KafkaListenerEndpointRegistry registry;
    @Autowired BookSnapshots snapshots;
    @Autowired EngineStateStore states;

    private KafkaTemplate<String, String> producer;   // plays the role of order-service
    private Consumer<String, String> consumer;        // plays the role of anyone reading executions
    private final List<EngineEvent> seen = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        // KafkaTestUtils defaults to Integer keys; our key is the symbol, a String.
        Map<String, Object> producerProps = KafkaTestUtils.producerProps(broker);
        producerProps.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        producerProps.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        producer = new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(producerProps));

        Map<String, Object> props = KafkaTestUtils.consumerProps(broker, "test-reader", false);
        props.put(ConsumerConfig.ISOLATION_LEVEL_CONFIG, "read_committed");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        consumer = new DefaultKafkaConsumerFactory<String, String>(props).createConsumer();
        List<TopicPartition> all = IntStream.range(0, Topics.PARTITIONS)
                .mapToObj(p -> new TopicPartition(Topics.EXECUTIONS, p)).toList();
        consumer.assign(all);
        consumer.seekToBeginning(all);
    }

    @AfterEach
    void tearDown() {
        consumer.close();
    }

    private void send(OrderCommand command) {
        producer.send(new ProducerRecord<>(Topics.ORDERS, command.symbol(), MessageCodec.encode(command)));
    }

    /** Reads whatever has arrived since the last call, and returns every event seen so far for this symbol. */
    private List<EngineEvent> eventsFor(String symbol) {
        for (ConsumerRecord<String, String> r : consumer.poll(Duration.ofMillis(100))) {
            seen.add(MessageCodec.decodeEvent(r.value()));
        }
        return seen.stream().filter(e -> e.symbol().equals(symbol)).toList();
    }

    @Test
    void ordersInTradesOut() {
        send(new NewOrder(1, "TCS", Side.SELL, OrderType.LIMIT, 350_000, 10));
        send(new NewOrder(2, "TCS", Side.BUY, OrderType.LIMIT, 350_000, 4));

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertEquals(3, eventsFor("TCS").size()));

        List<EngineEvent> events = eventsFor("TCS");
        assertEquals(OrderState.OPEN, ((OrderUpdated) events.get(0)).state());
        TradeExecuted trade = (TradeExecuted) events.get(1);
        assertEquals(4, trade.quantity());
        assertEquals(6, trade.sellRemaining());
        assertEquals(OrderState.FILLED, ((OrderUpdated) events.get(2)).state());

        await().untilAsserted(() -> assertEquals(6, snapshots.get("TCS").orElseThrow().asks().getFirst().quantity()));
    }

    @Test
    void everyEventSaysHowLongItTookAndBelongsToTheSameTrace() {
        String trace = "4bf92f3577b34da6a3ce929d0e0e4736";
        NewOrder order = new NewOrder(1, "POSTMARK", Side.SELL, OrderType.LIMIT, 350_000, 10);
        var record = new ProducerRecord<>(Topics.ORDERS, order.symbol(), MessageCodec.encode(order));
        record.headers().add("traceparent", ("00-" + trace + "-00f067aa0ba902b7-01").getBytes(StandardCharsets.US_ASCII));
        producer.send(record);

        ConsumerRecord<String, String> event = await().atMost(Duration.ofSeconds(15)).until(() ->
                StreamSupport.stream(consumer.poll(Duration.ofMillis(100)).spliterator(), false)
                        .filter(r -> r.key().equals("POSTMARK")).findFirst(), Optional::isPresent).orElseThrow();

        EngineTimes times = EngineTimes.fromBytes(event.headers().lastHeader(EngineTimes.HEADER).value());
        assertEquals(System.currentTimeMillis(), times.receivedAtMicros() / 1_000, 15_000);
        assertTrue(times.handledInNanos() > 0);
        String next = new String(event.headers().lastHeader("traceparent").value(), StandardCharsets.US_ASCII);
        assertTrue(next.startsWith("00-" + trace + "-"));
        assertFalse(next.contains("00f067aa0ba902b7"), "a new span, whose parent is the one we got");
    }

    @Test
    void badMessagesNeverBlockTheOrdersBehindThem() {
        producer.send(Topics.ORDERS, "INFY", "this is not json");
        send(new NewOrder(10, "INFY", Side.BUY, OrderType.LIMIT, 150_000, 0)); // quantity 0: invalid
        send(new NewOrder(11, "INFY", Side.BUY, OrderType.LIMIT, 150_000, 5)); // valid, must still be processed

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertEquals(2, eventsFor("INFY").size()));

        assertEquals(OrderState.REJECTED, ((OrderUpdated) eventsFor("INFY").get(0)).state());
        assertEquals(OrderState.OPEN, ((OrderUpdated) eventsFor("INFY").get(1)).state());
    }

    @Test
    void restartRebuildsBooksByReplayWithoutRepublishing() {
        send(new NewOrder(20, "HDFCBANK", Side.SELL, OrderType.LIMIT, 160_000, 5));
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertEquals(1, eventsFor("HDFCBANK").size()));

        // Simulate a crash: stop the consumer (partitions revoked, books discarded) and start it again.
        MessageListenerContainer container = registry.getListenerContainer(OrderCommandListener.LISTENER_ID);
        container.stop();
        assertTrue(snapshots.get("HDFCBANK").isEmpty(), "books are gone with the revoked partition");
        container.start();

        // The book comes back purely from replaying the orders topic...
        await().atMost(Duration.ofSeconds(15)).ignoreExceptions().untilAsserted(() ->
                assertEquals(5, snapshots.get("HDFCBANK").orElseThrow().asks().getFirst().quantity()));

        // ...and a new buy matches the rebuilt resting sell.
        send(new NewOrder(21, "HDFCBANK", Side.BUY, OrderType.LIMIT, 160_000, 5));
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertEquals(3, eventsFor("HDFCBANK").size()));

        List<EngineEvent> events = eventsFor("HDFCBANK");
        assertEquals(20, ((TradeExecuted) events.get(1)).sellOrderId());
        assertEquals(events.size(), new HashSet<>(events.stream().map(EngineEvent::eventId).toList()).size(),
                "replay must not re-publish events that were already published");
        assertEquals(List.of(1L, 2L, 3L), events.stream().map(EngineEvent::sequence).toList());
    }

    /**
     * The strongest proof that a restart uses the snapshot: we DELETE the commands it covers. A full replay is now
     * impossible, yet the book, its time priority and its event numbers all come back.
     */
    @Test
    void restartWorksFromASnapshotEvenWhenTheOldOrdersAreGone() throws Exception {
        String symbol = "SNAPSHOT-TEST";
        for (int id = 100; id < 106; id++) {
            send(new NewOrder(id, symbol, Side.SELL, OrderType.LIMIT, 160_000, 5)); // enough for a snapshot (every 3)
        }
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertEquals(6, eventsFor(symbol).size()));
        TopicPartition orders = new TopicPartition(Topics.ORDERS, partitionOf(symbol));
        EngineState snapshot = states.load(orders.partition(), Long.MAX_VALUE).orElseThrow();

        MessageListenerContainer container = registry.getListenerContainer(OrderCommandListener.LISTENER_ID);
        container.stop();
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", broker.getBrokersAsString()))) {
            admin.deleteRecords(Map.of(orders, RecordsToDelete.beforeOffset(snapshot.nextOffset()))).all().get();
        }
        container.start();

        await().atMost(Duration.ofSeconds(15)).ignoreExceptions().untilAsserted(() ->
                assertEquals(30, snapshots.get(symbol).orElseThrow().asks().getFirst().quantity()));
        send(new NewOrder(106, symbol, Side.BUY, OrderType.LIMIT, 160_000, 5));
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertEquals(8, eventsFor(symbol).size()));
        TradeExecuted trade = (TradeExecuted) eventsFor(symbol).get(6);
        assertEquals(100, trade.sellOrderId(), "the oldest order still goes first");
        assertEquals(7, trade.sequence(), "event numbers continue");
    }

    private int partitionOf(String symbol) {
        return consumer.assignment().stream().map(TopicPartition::partition)
                .filter(p -> states.load(p, Long.MAX_VALUE).map(s -> s.sequences().containsKey(symbol)).orElse(false))
                .findFirst().orElseThrow();
    }

    /**
     * Regression test. The laptop went to sleep in the middle of a Kafka transaction. Kafka gave up on it and "fenced" the
     * producer, so the commit failed after waking up. The books had changed, the events were gone, and the listener just
     * went on with the next orders: four orders waited for an answer for ever. Fencing it on purpose has the same effect.
     */
    @Test
    void aFailedCommitNeverLosesEvents() throws Exception {
        String symbol = "FENCED";
        send(new NewOrder(200, symbol, Side.SELL, OrderType.LIMIT, 160_000, 5));
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertEquals(1, eventsFor(symbol).size()));

        try (Admin admin = Admin.create(Map.of("bootstrap.servers", broker.getBrokersAsString()))) {
            admin.fenceProducers(IntStream.range(0, 10).mapToObj(i -> "engine-tx-" + i).toList()).all().get();
        }
        send(new NewOrder(201, symbol, Side.BUY, OrderType.LIMIT, 160_000, 2)); // its commit will fail
        Thread.sleep(500);
        send(new NewOrder(202, symbol, Side.BUY, OrderType.LIMIT, 160_000, 3));

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertEquals(5, eventsFor(symbol).size()));
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L), eventsFor(symbol).stream().map(EngineEvent::sequence).toList(),
                "every event once, in order");
        assertEquals(List.of(201L, 202L), eventsFor(symbol).stream().filter(TradeExecuted.class::isInstance)
                .map(e -> ((TradeExecuted) e).buyOrderId()).toList());
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertEquals("UP", new EngineHealth(registry).health().getStatus().getCode(), "and it healed itself"));
    }

    @Test
    void healthReportsTheConsumerState() {
        EngineHealth health = new EngineHealth(registry);
        await().untilAsserted(() -> assertEquals("UP", health.health().getStatus().getCode()));
    }
}
