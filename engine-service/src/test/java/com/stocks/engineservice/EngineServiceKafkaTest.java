package com.stocks.engineservice;

import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.EngineEvent.OrderState;
import com.stocks.contracts.EngineEvent.OrderUpdated;
import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.OrderCommand;
import com.stocks.contracts.OrderCommand.NewOrder;
import com.stocks.contracts.OrderType;
import com.stocks.contracts.Side;
import com.stocks.contracts.Topics;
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

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The real engine-service with a real (embedded, in-JVM) Kafka broker. Proves the Kafka wiring, the transactional
 * publish, poison-message handling, and that a consumer restart rebuilds the books by replay WITHOUT re-publishing.
 */
@SpringBootTest(properties = "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}")
@EmbeddedKafka(partitions = Topics.PARTITIONS, brokerProperties = {
        // a single broker can't keep 3 copies of the transaction log
        "transaction.state.log.replication.factor=1",
        "transaction.state.log.min.isr=1"})
class EngineServiceKafkaTest {

    @Autowired EmbeddedKafkaBroker broker;
    @Autowired KafkaListenerEndpointRegistry registry;
    @Autowired BookSnapshots snapshots;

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

    @Test
    void healthReportsTheConsumerState() {
        EngineHealth health = new EngineHealth(registry);
        await().untilAsserted(() -> assertEquals("UP", health.health().getStatus().getCode()));
    }
}
