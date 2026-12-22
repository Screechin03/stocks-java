package com.stocks.ledger;

import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.EngineEvent.OrderState;
import com.stocks.contracts.EngineEvent.OrderUpdated;
import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.contracts.FillRecorded;
import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.Side;
import com.stocks.contracts.Topics;
import com.stocks.ledger.domain.Hold;
import com.stocks.ledger.domain.LedgerService;
import com.stocks.ledger.domain.LedgerService.Balance;
import com.stocks.ledger.domain.Reconciliation;
import com.stocks.ledger.messaging.LedgerKafkaConfig;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/** The ledger consuming real Kafka events into a real MySQL. */
@SpringBootTest(properties = "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}")
@EmbeddedKafka(partitions = Topics.PARTITIONS, topics = Topics.EXECUTIONS)
@Import(MySqlContainerConfig.class)
class LedgerKafkaTest {

    @Autowired EmbeddedKafkaBroker broker;
    @Autowired LedgerService ledger;
    @Autowired Reconciliation reconciliation;
    @Autowired JdbcClient jdbc;

    private void publish(EngineEvent event) {
        Map<String, Object> props = KafkaTestUtils.producerProps(broker);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        new KafkaTemplate<String, String>(new DefaultKafkaProducerFactory<>(props))
                .send(Topics.EXECUTIONS, event.symbol(), MessageCodec.encode(event));
    }

    private long available(String owner, String asset) {
        return ledger.balances(owner).stream().filter(b -> b.asset().equals(asset))
                .mapToLong(Balance::available).sum();
    }

    @Test
    void tradeEventsSettleAndDuplicatesAreIgnored() {
        ledger.deposit("k-alice", "TCS", 10, "k1");
        ledger.deposit("k-bob", "INR", 10_000_000, "k2");
        ledger.placeHold(new Hold(501, "k-alice", "TCS", Side.SELL, 0, 10, 10));
        ledger.placeHold(new Hold(502, "k-bob", "TCS", Side.BUY, 350_000, 4, 4));

        TradeExecuted trade = new TradeExecuted("TCS-2", "TCS", 2, "TCS-1", 350_000, 4, 502, 501, Side.BUY, 0, 6);
        publish(trade);
        publish(trade); // duplicate delivery
        publish(new OrderUpdated("TCS-3", "TCS", 3, 501, OrderState.CANCELLED, 0, 6, null)); // alice cancels the rest

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            assertEquals(4, available("k-bob", "TCS"));
            assertEquals(1_400_000, available("k-alice", "INR"));
            assertEquals(6, available("k-alice", "TCS"), "the 6 unsold shares were released");
        });
        assertTrue(reconciliation.run().ok());

        // ...and the ledger tells the world who traded: one fill per side, although the trade arrived twice.
        Map<String, FillRecorded> fills = new HashMap<>();
        List<String> received = new ArrayList<>();
        try (Consumer<String, String> reader = reader("fills-reader")) {
            reader.subscribe(List.of(Topics.FILLS));
            await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
                reader.poll(Duration.ofMillis(200)).forEach(r -> {
                    received.add(r.key());
                    fills.put(r.key(), MessageCodec.decodeFill(r.value()));
                });
                assertEquals(Set.of("k-alice", "k-bob"), fills.keySet());
            });
        }
        assertEquals(2, received.size());
        assertEquals(Side.BUY, fills.get("k-bob").side());
        assertEquals(350_000, fills.get("k-alice").pricePaise());
        await().untilAsserted(() -> assertEquals(0L, jdbc.sql("SELECT COUNT(*) FROM fills WHERE published_at IS NULL")
                .query(Long.class).single()));
    }

    private Consumer<String, String> reader(String group) {
        Map<String, Object> props = KafkaTestUtils.consumerProps(broker, group, false);
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        return new DefaultKafkaConsumerFactory<String, String>(props).createConsumer();
    }

    @Test
    void eventsThatCannotBeProcessedGoToTheDeadLetterTopic() {
        ledger.deposit("k-carol", "INFY", 10, "k3");
        ledger.placeHold(new Hold(601, "k-carol", "INFY", Side.SELL, 0, 10, 10));
        publish(new OrderUpdated("INFY-8", "INFY", 8, 601, OrderState.OPEN, 10, 0, null));
        // A trade for orders the ledger has never seen: no hold exists, so it can't be settled.
        publish(new TradeExecuted("INFY-9", "INFY", 9, "INFY-ghost", 150_000, 1, 991, 992, Side.BUY, 0, 0));
        publish(new OrderUpdated("INFY-10", "INFY", 10, 601, OrderState.CANCELLED, 0, 10, null));

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertEquals(10, available("k-carol", "INFY"), "its neighbours are settled all the same"));

        try (Consumer<String, String> dlt = reader("dlt-reader")) {
            dlt.subscribe(List.of(LedgerKafkaConfig.DEAD_LETTERS));
            ConsumerRecord<String, String> dead = KafkaTestUtils.getSingleRecord(dlt, LedgerKafkaConfig.DEAD_LETTERS,
                    Duration.ofSeconds(20));
            assertTrue(dead.value().contains("INFY-ghost"));
            assertNotNull(dead.headers().lastHeader("kafka_dlt-exception-message"), "the DLT record says WHY it failed");
        }
    }
}
