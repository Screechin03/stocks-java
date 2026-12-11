package com.stocks.order.api;

import com.jayway.jsonpath.JsonPath;
import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.EngineEvent.OrderState;
import com.stocks.contracts.EngineEvent.OrderUpdated;
import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.OrderCommand;
import com.stocks.contracts.OrderCommand.CancelOrder;
import com.stocks.contracts.OrderCommand.NewOrder;
import com.stocks.contracts.Side;
import com.stocks.contracts.Topics;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The whole order-service against a real embedded Kafka broker. The test plays the ENGINE's role:
 * it reads the commands order-service publishes, and publishes engine events back.
 */
@SpringBootTest(properties = "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}")
@EmbeddedKafka(partitions = Topics.PARTITIONS)
@AutoConfigureMockMvc
class OrderApiIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired EmbeddedKafkaBroker broker;

    private KafkaTemplate<String, String> engineProducer;
    private Consumer<String, String> commandReader;
    private final List<ConsumerRecord<String, String>> commands = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        Map<String, Object> pp = KafkaTestUtils.producerProps(broker);
        pp.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        pp.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        engineProducer = new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(pp));

        Map<String, Object> cp = KafkaTestUtils.consumerProps(broker, "test-engine", false);
        cp.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        cp.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        commandReader = new DefaultKafkaConsumerFactory<String, String>(cp).createConsumer();
        List<TopicPartition> all = IntStream.range(0, Topics.PARTITIONS)
                .mapToObj(p -> new TopicPartition(Topics.ORDERS, p)).toList();
        commandReader.assign(all);
        commandReader.seekToBeginning(all);
    }

    @AfterEach
    void tearDown() {
        commandReader.close();
    }

    // ---- helpers ----

    private ResultActions placeOrder(String trader, String json) throws Exception {
        return mvc.perform(post("/api/orders")
                .header("X-Trader-Id", trader)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private long placeAndGetId(String trader, String json) throws Exception {
        String body = placeOrder(trader, json).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    /** Waits until order-service has published a command for this order, and returns the Kafka record. */
    private ConsumerRecord<String, String> awaitCommand(long orderId, Class<? extends OrderCommand> type) {
        return await().atMost(Duration.ofSeconds(15)).until(() -> {
            commandReader.poll(Duration.ofMillis(100)).forEach(commands::add);
            return commands.stream()
                    .filter(r -> {
                        OrderCommand c = MessageCodec.decodeCommand(r.value());
                        return c.orderId() == orderId && type.isInstance(c);
                    })
                    .findFirst();
        }, Optional::isPresent).orElseThrow();
    }

    private void publish(EngineEvent event) {
        engineProducer.send(Topics.EXECUTIONS, event.symbol(), MessageCodec.encode(event));
    }

    private void awaitStatus(String trader, long id, String expected) {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                mvc.perform(get("/api/orders/{id}", id).header("X-Trader-Id", trader))
                        .andExpect(jsonPath("$.status").value(expected)));
    }

    // ---- tests ----

    @Test
    void orderIsPublishedToKafkaKeyedBySymbol() throws Exception {
        long id = placeAndGetId("alice", """
                {"symbol":"TCS","side":"SELL","type":"LIMIT","price":"3500.00","quantity":10}""");

        ConsumerRecord<String, String> record = awaitCommand(id, NewOrder.class);

        assertEquals("TCS", record.key(), "key = symbol is what keeps each symbol's orders in sequence");
        NewOrder command = (NewOrder) MessageCodec.decodeCommand(record.value());
        assertEquals(350_000, command.pricePaise());
        assertEquals(10, command.quantity());
    }

    @Test
    void engineEventsDriveTheOrderStatus() throws Exception {
        long sell = placeAndGetId("alice", """
                {"symbol":"INFY","side":"SELL","type":"LIMIT","price":"1500.00","quantity":10}""");
        long buy = placeAndGetId("bob", """
                {"symbol":"INFY","side":"BUY","type":"LIMIT","price":"1500.00","quantity":4}""");
        awaitCommand(buy, NewOrder.class);

        // what the engine would publish for these two orders
        publish(new OrderUpdated("INFY-1", "INFY", 1, sell, OrderState.OPEN, 10, 0, null));
        publish(new TradeExecuted("INFY-2", "INFY", 2, "INFY-1", 150_000, 4, buy, sell, Side.BUY, 0, 6));
        publish(new OrderUpdated("INFY-3", "INFY", 3, buy, OrderState.FILLED, 0, 0, null));

        awaitStatus("bob", buy, "FILLED");
        awaitStatus("alice", sell, "PARTIALLY_FILLED");

        // a redelivered duplicate changes nothing
        publish(new TradeExecuted("INFY-2", "INFY", 2, "INFY-1", 150_000, 4, buy, sell, Side.BUY, 0, 6));
        Thread.sleep(300); // give the duplicate time to be (not) applied; we're asserting that nothing happens
        mvc.perform(get("/api/orders/{id}", sell).header("X-Trader-Id", "alice"))
                .andExpect(jsonPath("$.filledQuantity").value(4));
    }

    @Test
    void cancelFlow() throws Exception {
        long id = placeAndGetId("carol", """
                {"symbol":"HDFCBANK","side":"BUY","type":"LIMIT","price":"1600.00","quantity":5}""");
        publish(new OrderUpdated("HDFCBANK-1", "HDFCBANK", 1, id, OrderState.OPEN, 5, 0, null));
        awaitStatus("carol", id, "OPEN");

        mvc.perform(delete("/api/orders/{id}", id).header("X-Trader-Id", "carol"))
                .andExpect(status().isAccepted());
        assertEquals("HDFCBANK", awaitCommand(id, CancelOrder.class).key(),
                "same key as the order, so the cancel can never overtake it");

        publish(new OrderUpdated("HDFCBANK-2", "HDFCBANK", 2, id, OrderState.CANCELLED, 0, 5, null));
        awaitStatus("carol", id, "CANCELLED");

        mvc.perform(delete("/api/orders/{id}", id).header("X-Trader-Id", "carol"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Order not cancellable"));
    }

    @Test
    void anotherTradersOrderLooksNotFound() throws Exception {
        long id = placeAndGetId("alice", """
                {"symbol":"RELIANCE","side":"BUY","type":"LIMIT","price":"1.00","quantity":1}""");

        mvc.perform(get("/api/orders/{id}", id).header("X-Trader-Id", "mallory"))
                .andExpect(status().isNotFound());
    }

    @Test
    void placeReturns202WithLocationAndPendingStatus() throws Exception {
        placeOrder("alice", """
                {"symbol":"INFY","side":"BUY","type":"LIMIT","price":"1500.05","quantity":1}""")
                .andExpect(status().isAccepted())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status").value("PENDING_NEW"))
                .andExpect(jsonPath("$.price").value(1500.05));
    }

    @Test
    void shapeValidationFailsWith400ProblemDetail() throws Exception {
        placeOrder("alice", """
                {"symbol":"","side":"BUY","type":"LIMIT","price":"100","quantity":0}""")
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Content-Type", MediaType.APPLICATION_PROBLEM_JSON_VALUE));
    }

    @Test
    void businessRuleFailsWith400AndExplains() throws Exception {
        placeOrder("alice", """
                {"symbol":"RELIANCE","side":"BUY","type":"LIMIT","price":"100.03","quantity":1}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Order rejected"))
                .andExpect(jsonPath("$.detail").value("price must be a multiple of ₹0.05 (tick size)"));
    }

    @Test
    void missingTraderHeaderIs400() throws Exception {
        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void actuatorHealthIsUp() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
