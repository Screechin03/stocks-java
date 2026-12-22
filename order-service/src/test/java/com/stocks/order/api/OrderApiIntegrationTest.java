package com.stocks.order.api;

import com.jayway.jsonpath.JsonPath;
import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.EngineEvent.OrderState;
import com.stocks.contracts.EngineEvent.OrderUpdated;
import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.contracts.EngineTimes;
import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.OrderCommand;
import com.stocks.contracts.OrderCommand.CancelOrder;
import com.stocks.contracts.OrderCommand.NewOrder;
import com.stocks.contracts.Purpose;
import com.stocks.contracts.ShortChanged;
import com.stocks.contracts.Side;
import com.stocks.contracts.Topics;
import com.stocks.order.ledger.LedgerClient;
import com.stocks.order.ledger.LedgerClient.HoldOutcome;
import com.stocks.order.ledger.LedgerClient.HoldRequest;
import com.stocks.order.ledger.LedgerClient.LedgerUnavailableException;
import com.stocks.order.domain.OrderRecord;
import com.stocks.order.service.OrderExceptions.HoldExpiredException;
import com.stocks.order.service.OrderStore;
import com.stocks.order.service.TriggerStore;
import com.stocks.order.support.MySqlContainerConfig;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;

import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The whole order-service: real MySQL (Testcontainers), real Kafka (embedded), and a MOCKED ledger.
 * The test plays the ENGINE's role: it reads the commands order-service publishes (via the outbox relay),
 * and publishes engine events back.
 */
@SpringBootTest(properties = {"spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
        "ledger.abandoned-after=2s", "ledger.sweep-interval-ms=300", "triggers.lease=1s"})
@EmbeddedKafka(partitions = Topics.PARTITIONS, brokerProperties = { // transactions on a single broker
        "transaction.state.log.replication.factor=1", "transaction.state.log.min.isr=1"})
@AutoConfigureMockMvc
@Import(MySqlContainerConfig.class)
class OrderApiIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired EmbeddedKafkaBroker broker;
    @Autowired OrderStore store;
    @Autowired TriggerStore triggers;

    /** Replaces the real HttpLedgerClient bean in the context with a Mockito mock we control per test. */
    @MockitoBean LedgerClient ledger;

    private KafkaTemplate<String, String> engineProducer;
    private Consumer<String, String> commandReader;
    private final List<ConsumerRecord<String, String>> commands = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        when(ledger.placeHold(any())).thenReturn(HoldOutcome.HELD);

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

    /** Pretends the request carried a valid JWT for this trader. */
    private static RequestPostProcessor trader(String name) {
        return jwt().jwt(j -> j.subject(name));
    }

    private ResultActions placeOrder(String trader, String json) throws Exception {
        return mvc.perform(post("/api/orders")
                .with(trader(trader))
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
                mvc.perform(get("/api/orders/{id}", id).with(trader(trader)))
                        .andExpect(jsonPath("$.status").value(expected)));
    }

    // ---- tests ----

    @Test
    void orderIsPublishedToKafkaKeyedBySymbol() throws Exception {
        long id = placeAndGetId("alice", """
                {"symbol":"TCS","side":"SELL","type":"LIMIT","price":"3500.00","quantity":10}""");

        ConsumerRecord<String, String> record = awaitCommand(id, NewOrder.class);

        assertEquals("TCS", record.key(), "key = symbol is what keeps each symbol's orders in sequence");
        verify(ledger).placeHold(new HoldRequest(id, "alice", "TCS", Side.SELL, 10, 0));
        NewOrder command = (NewOrder) MessageCodec.decodeCommand(record.value());
        assertEquals(350_000, command.pricePaise());
        assertEquals(10, command.quantity());
    }

    @Test
    void theTraceOfTheRequestContinuesBehindTheOutbox() throws Exception {
        String trace = "4bf92f3577b34da6a3ce929d0e0e4736";
        String body = mvc.perform(post("/api/orders").with(trader("alice"))
                        .header("traceparent", "00-" + trace + "-00f067aa0ba902b7-01")
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"symbol":"TCS","side":"SELL","type":"LIMIT","price":"3500.00","quantity":10}"""))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(body, "$.id")).longValue();

        Header header = awaitCommand(id, NewOrder.class).headers().lastHeader("traceparent");

        assertNotNull(header, "another thread sends it later, but it is still the same story");
        assertTrue(new String(header.value(), StandardCharsets.US_ASCII).startsWith("00-" + trace + "-"));
    }

    @Test
    void reportsHowFastItIs() throws Exception {
        long id = placeAndGetId("alice", """
                {"symbol":"TCS","side":"SELL","type":"LIMIT","price":"3500.00","quantity":10}""");
        awaitCommand(id, NewOrder.class);
        var answer = new ProducerRecord<>(Topics.EXECUTIONS, "TCS",
                MessageCodec.encode(new OrderUpdated("TCS-900", "TCS", 900, id, OrderState.OPEN, 10, 0, null)));
        Instant now = Instant.now();
        answer.headers().add(EngineTimes.HEADER, new EngineTimes(now.getEpochSecond() * 1_000_000 + now.getNano() / 1_000, 500).toBytes());
        engineProducer.send(answer);

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> mvc.perform(get("/api/speed").with(trader("bob")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stages[?(@.stage=='RESERVE')].count").value(org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.greaterThan(0))))
                .andExpect(jsonPath("$.stages[?(@.stage=='TOTAL')].count").value(org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.greaterThan(0))))
                .andExpect(jsonPath("$.ordersPerSecond.length()").value(60)));
        mvc.perform(get("/api/speed").param("seconds", "5").with(trader("bob"))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/speed")).andExpect(status().isUnauthorized());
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
        mvc.perform(get("/api/orders/{id}", sell).with(trader("alice")))
                .andExpect(jsonPath("$.filledQuantity").value(4));
    }

    @Test
    void cancelFlow() throws Exception {
        long id = placeAndGetId("carol", """
                {"symbol":"HDFCBANK","side":"BUY","type":"LIMIT","price":"1600.00","quantity":5}""");
        publish(new OrderUpdated("HDFCBANK-1", "HDFCBANK", 1, id, OrderState.OPEN, 5, 0, null));
        awaitStatus("carol", id, "OPEN");

        mvc.perform(delete("/api/orders/{id}", id).with(trader("carol")))
                .andExpect(status().isAccepted());
        assertEquals("HDFCBANK", awaitCommand(id, CancelOrder.class).key(),
                "same key as the order, so the cancel can never overtake it");

        publish(new OrderUpdated("HDFCBANK-2", "HDFCBANK", 2, id, OrderState.CANCELLED, 0, 5, null));
        awaitStatus("carol", id, "CANCELLED");

        mvc.perform(delete("/api/orders/{id}", id).with(trader("carol")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Order not cancellable"));
    }

    @Test
    void anotherTradersOrderLooksNotFound() throws Exception {
        long id = placeAndGetId("alice", """
                {"symbol":"RELIANCE","side":"BUY","type":"LIMIT","price":"2500.00","quantity":1}""");

        mvc.perform(get("/api/orders/{id}", id).with(trader("mallory")))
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
    void insufficientFundsIs400() throws Exception {
        when(ledger.placeHold(any())).thenReturn(HoldOutcome.INSUFFICIENT_FUNDS);

        placeOrder("alice", """
                {"symbol":"TCS","side":"BUY","type":"LIMIT","price":"3500.00","quantity":1000}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("insufficient funds"));
    }

    @Test
    void ledgerDownIs503() throws Exception {
        when(ledger.placeHold(any())).thenThrow(new LedgerUnavailableException("connection refused", null));

        placeOrder("alice", """
                {"symbol":"TCS","side":"BUY","type":"LIMIT","price":"3500.00","quantity":1}""")
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void priceOutsideTheBandIsRejected() throws Exception {
        placeOrder("alice", """
                {"symbol":"RELIANCE","side":"BUY","type":"LIMIT","price":"3500.00","quantity":1}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("price outside today's band ₹2000.00 to ₹3000.00"));
    }

    @Test
    void noTokenIs401EvenWithTheOldTraderHeader() throws Exception {
        mvc.perform(get("/api/orders").header("X-Trader-Id", "alice"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void listsOnlyMyOrdersAndFiltersActiveOnes() throws Exception {
        long id = placeAndGetId("lister", """
                {"symbol":"TCS","side":"BUY","type":"LIMIT","price":"3400.00","quantity":2}""");

        mvc.perform(get("/api/orders").with(trader("lister")))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(id));
        // Looking back: still open, so it also waits an hour from now. But it didn't exist yet on 1 January.
        Instant later = Instant.now().plusSeconds(3600);
        mvc.perform(get("/api/orders").param("symbol", "TCS").param("from", later.toString()).param("to", later.toString()).with(trader("lister")))
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].id").value(id));
        mvc.perform(get("/api/orders").param("symbol", "TCS").param("from", "2026-01-01T00:00:00Z").param("to", "2026-01-02T00:00:00Z").with(trader("lister")))
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/orders").param("activeIn", "TCS").with(trader("lister")))
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/orders").param("activeIn", "INFY").with(trader("lister")))
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void aTimedOutHoldIsSweptAndTheOrderCanNeverBeSavedAfterwards() {
        store.beginHold(42);
        assertTrue(store.abandonedHolds(Instant.now().plusSeconds(1)).contains(42L));

        assertTrue(store.claimAbandonedHold(42));

        OrderRecord late = OrderRecord.newOrder(42, "alice", "TCS", Side.BUY, com.stocks.contracts.OrderType.LIMIT,
                350_000, 1, Instant.now());
        assertThrows(HoldExpiredException.class, () -> store.insertWithCommand(late, new CancelOrder(42, "TCS")));
        assertTrue(store.findById(42).isEmpty());
        store.forgetHold(42);
        assertFalse(store.claimAbandonedHold(42), "no intent any more: the sweeper must leave the hold alone");
    }

    @Test
    void actuatorHealthIsUp() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    // ---- stop-loss and target ----

    private static TradeExecuted trade(String symbol, long price) {
        return new TradeExecuted(symbol + "-x", symbol, 1, symbol + "-x", price, 1, 1, 2, Side.BUY, 0, 0);
    }

    private ResultActions trigger(String trader, String json) throws Exception {
        return mvc.perform(post("/api/triggers").with(trader(trader)).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private long triggerId(String trader, String json) throws Exception {
        String body = trigger(trader, json).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private void awaitTrigger(String trader, String status) {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> mvc.perform(get("/api/triggers").with(trader(trader)))
                .andExpect(jsonPath("$[0].status").value(status)));
    }

    @Test
    void stopAndTargetPlaceOneMarketOrderBetweenThem() throws Exception {
        triggerId("stella", """
                {"symbol":"TCS","side":"SELL","quantity":5,"lower":"3400.00","upper":"3600.00"}""");

        publish(trade("TCS", 350_000));
        publish(trade("TCS", 339_500)); // through the stop
        publish(trade("TCS", 360_500)); // and through the target, a moment later
        awaitTrigger("stella", "DONE");
        Thread.sleep(600); // time for a second order, which must not come

        List<OrderRecord> placed = store.findRecent("stella");
        assertEquals(1, placed.size(), "the shares are sold once");
        assertEquals(com.stocks.contracts.OrderType.MARKET, placed.getFirst().type());
        assertEquals(5, placed.getFirst().quantity());
        awaitCommand(placed.getFirst().id(), NewOrder.class);
        mvc.perform(get("/api/triggers").with(trader("stella")))
                .andExpect(jsonPath("$[0].firedPrice").value(3395.00))
                .andExpect(jsonPath("$[0].orderId").value(placed.getFirst().id()));
    }

    @Test
    void aTradeFromBeforeTheTriggerDoesNotFireIt() throws Exception {
        triggerId("olga", """
                {"symbol":"INFY","side":"SELL","quantity":1,"lower":"1300.00"}""");
        engineProducer.send(Topics.EXECUTIONS, null, System.currentTimeMillis() - 60_000, "INFY",
                MessageCodec.encode(trade("INFY", 125_000)));
        Thread.sleep(800);
        awaitTrigger("olga", "WAITING");
    }

    @Test
    void ifTheLedgerIsDownTheOrderIsPlacedLaterAndOnlyOnce() throws Exception {
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        when(ledger.placeHold(any())).thenAnswer(i -> {
            if (calls.incrementAndGet() == 1) throw new LedgerUnavailableException("read timed out", null);
            return HoldOutcome.HELD;
        });
        triggerId("lena", """
                {"symbol":"HDFCBANK","side":"SELL","quantity":2,"upper":"1900.00"}""");
        publish(trade("HDFCBANK", 190_000));

        awaitTrigger("lena", "DONE");
        assertEquals(1, store.findRecent("lena").size());
        assertEquals(2, calls.get());
        verify(ledger).releaseHold(org.mockito.ArgumentMatchers.longThat(id -> id != store.findRecent("lena").getFirst().id()));
    }

    @Test
    void withoutSharesItFailsAndSaysWhy() throws Exception {
        when(ledger.placeHold(any())).thenReturn(HoldOutcome.INSUFFICIENT_FUNDS);
        triggerId("nora", """
                {"symbol":"HDFCBANK","side":"SELL","quantity":2,"lower":"1450.00"}""");
        publish(trade("HDFCBANK", 144_000));

        awaitTrigger("nora", "FAILED");
        mvc.perform(get("/api/triggers").with(trader("nora"))).andExpect(jsonPath("$[0].reason").value("insufficient shares"));
    }

    /** The scary case: a process freezes after taking the trigger, another one takes over, then the first wakes up. */
    @Test
    void anAttemptThatLostItsLeaseCannotPlaceASecondOrder() {
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS).minusSeconds(100);
        long id = triggers.create("fred", "FROZEN", Side.SELL, com.stocks.contracts.Purpose.NORMAL, 1, 100L, null, now);
        assertEquals(1, triggers.fire("FROZEN", 90, now, now.plusSeconds(1000))); // not due yet for the real runner
        Instant due = now.plusSeconds(1000);
        assertTrue(triggers.lease(71, due, due.plusSeconds(5)).isPresent());
        assertTrue(triggers.lease(72, due, due.plusSeconds(5)).isEmpty(), "taken");
        assertTrue(triggers.lease(72, due.plusSeconds(6), due.plusSeconds(11)).isPresent(), "the lease ran out");

        store.beginHold(71);
        // Thrown as IllegalStateException. @Repository translates it into Spring's own data access exceptions on the way out.
        assertThrows(org.springframework.dao.InvalidDataAccessApiUsageException.class, () -> triggers.complete(id, record(71), new NewOrder(71, "FROZEN", Side.SELL,
                com.stocks.contracts.OrderType.MARKET, 0, 1)));
        assertTrue(store.findById(71).isEmpty(), "rolled back together with the trigger update");

        store.beginHold(72);
        triggers.complete(id, record(72), new CancelOrder(72, "FROZEN"));
        assertTrue(store.findById(72).isPresent());
    }

    private static OrderRecord record(long id) {
        return OrderRecord.newOrder(id, "fred", "FROZEN", Side.SELL, com.stocks.contracts.OrderType.MARKET, 0, 1,
                Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS));
    }

    @Test
    void triggersCanBeChangedAndCancelledByTheirOwnerOnly() throws Exception {
        long id = triggerId("carl", """
                {"symbol":"RELIANCE","side":"SELL","quantity":3,"lower":"2100.00"}""");
        String moved = """
                {"quantity":3,"lower":"2150.00","upper":"2900.00"}""";

        mvc.perform(put("/api/triggers/{id}", id).with(trader("mallory")).contentType(MediaType.APPLICATION_JSON).content(moved))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/triggers/{id}", id).with(trader("mallory"))).andExpect(status().isNotFound());
        mvc.perform(put("/api/triggers/{id}", id).with(trader("carl")).contentType(MediaType.APPLICATION_JSON).content(moved))
                .andExpect(status().isOk()).andExpect(jsonPath("$.lower").value(2150.00)).andExpect(jsonPath("$.upper").value(2900.00));
        mvc.perform(delete("/api/triggers/{id}", id).with(trader("carl"))).andExpect(status().isNoContent());
        mvc.perform(delete("/api/triggers/{id}", id).with(trader("carl"))).andExpect(status().isConflict());
    }

    @Test
    void nonsenseTriggersAreRefused() throws Exception {
        for (String json : new String[]{
                """
                {"symbol":"RELIANCE","side":"SELL","quantity":3}""",
                """
                {"symbol":"RELIANCE","side":"SELL","quantity":3,"lower":"2600.00","upper":"2500.00"}""",
                """
                {"symbol":"RELIANCE","side":"SELL","quantity":3,"lower":"1000.00"}""",
                """
                {"symbol":"RELIANCE","side":"SELL","quantity":0,"lower":"2100.00"}"""}) {
            trigger("carl", json).andExpect(status().isBadRequest());
        }
    }

    // ---- borrowed shares ----

    @Autowired org.springframework.beans.factory.ObjectProvider<org.springframework.kafka.listener.CommonErrorHandler> errorHandlers;

    /** With two of them Spring Boot silently uses its own, which gives up after 10 tries: a guard could miss its price. */
    @Test
    void thereIsExactlyOneErrorHandler() {
        org.junit.jupiter.api.Assertions.assertNotNull(errorHandlers.getIfUnique());
    }

    @Test
    void aShortSaleAsksForADepositAndABuyBackForNothing() throws Exception {
        long sale = placeAndGetId("sara", """
                {"symbol":"TCS","side":"SELL","purpose":"SHORT","type":"LIMIT","price":"3500.00","quantity":10}""");
        verify(ledger).placeHold(new HoldRequest(sale, "sara", "TCS", Side.SELL, Purpose.SHORT, 10, 400_000));
        long cover = placeAndGetId("sara", """
                {"symbol":"TCS","side":"BUY","purpose":"COVER","type":"MARKET","quantity":10}""");
        verify(ledger).placeHold(new HoldRequest(cover, "sara", "TCS", Side.BUY, Purpose.COVER, 10, 0));
        mvc.perform(get("/api/orders/{id}", sale).with(trader("sara"))).andExpect(jsonPath("$.purpose").value("SHORT"));
        assertEquals(new NewOrder(sale, "TCS", Side.SELL, com.stocks.contracts.OrderType.LIMIT, 350_000, 10),
                MessageCodec.decodeCommand(awaitCommand(sale, NewOrder.class).value()), "the engine doesn't know that they are borrowed");

        when(ledger.placeHold(any())).thenReturn(HoldOutcome.OWNS_SHARES);
        placeOrder("sara", """
                {"symbol":"TCS","side":"SELL","purpose":"SHORT","type":"MARKET","quantity":1}""")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail").value("sell the shares you own first"));
    }

    @Test
    void purposeAndSideMustFit() throws Exception {
        for (String json : new String[]{
                """
                {"symbol":"TCS","side":"BUY","purpose":"SHORT","type":"MARKET","quantity":1}""",
                """
                {"symbol":"TCS","side":"SELL","purpose":"COVER","type":"MARKET","quantity":1}""",
                """
                {"symbol":"TCS","side":"BUY","purpose":"COVER","type":"LIMIT","price":"3500.00","quantity":1}"""}) {
            placeOrder("sara", json).andExpect(status().isBadRequest());
        }
        trigger("sara", """
                {"symbol":"TCS","side":"SELL","purpose":"COVER","quantity":1,"lower":"3400.00"}""").andExpect(status().isBadRequest());
    }

    private void owes(String trader, long open, long limit, long version) {
        ShortChanged change = new ShortChanged(trader, "INFY", open, limit, version);
        engineProducer.send(Topics.SHORTS, change.key(), MessageCodec.encode(change));
    }

    private void awaitGuard(String trader, int quantity, double limit) {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> mvc.perform(get("/api/triggers").with(trader(trader)))
                .andExpect(jsonPath("$[0].status").value("WAITING")).andExpect(jsonPath("$[0].forced").value(true))
                .andExpect(jsonPath("$[0].quantity").value(quantity)).andExpect(jsonPath("$[0].upper").value(limit)));
    }

    @Test
    void theExchangeBuysBorrowedSharesBackBeforeTheSecurityIsUsedUp() throws Exception {
        owes("shon", 10, 163_600, 1);
        awaitGuard("shon", 10, 1636.00);
        owes("shon", 6, 170_000, 3);
        awaitGuard("shon", 6, 1700.00);
        owes("shon", 10, 163_600, 1); // Kafka delivers an old message again
        Thread.sleep(500);
        awaitGuard("shon", 6, 1700.00);
        long guard = ((Number) JsonPath.read(mvc.perform(get("/api/triggers").with(trader("shon"))).andReturn().getResponse()
                .getContentAsString(), "$[0].id")).longValue();
        mvc.perform(delete("/api/triggers/{id}", guard).with(trader("shon"))).andExpect(status().isBadRequest());

        publish(trade("INFY", 165_000)); // high, but not high enough
        publish(trade("INFY", 170_500));
        awaitTrigger("shon", "DONE");

        OrderRecord order = store.findRecent("shon").getFirst();
        assertEquals(List.of(Side.BUY, Purpose.COVER, 6L), List.of(order.side(), order.purpose(), order.quantity()));
        assertEquals(1, store.findRecent("shon").size());

        owes("shon", 2, 168_000, 5);  // there were only 4 sellers: it tries again
        awaitGuard("shon", 2, 1680.00);
        owes("shon", 0, 0, 7);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> mvc.perform(get("/api/triggers").with(trader("shon")))
                .andExpect(jsonPath("$[?(@.status == 'WAITING')]").isEmpty()));
    }

    // ---- listings ----

    private ResultActions list(String who, String symbol, String source) throws Exception {
        return mvc.perform(put("/api/instruments/{s}", symbol).with(trader(who)).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"name":"NIFTY 50","source":"%s","lower":2000000,"upper":3000000}""".formatted(source)));
    }

    @Test
    void onlyTheListingAgentCanAddInstrumentsAndThenTheyAreTradable() throws Exception {
        list("alice", "NIFTY50", "^NSEI").andExpect(status().isForbidden());
        list("bot-maker", "NIFTY50", "^NSEI").andExpect(status().isNoContent());
        list("bot-maker", "NIFTY50", "^NSEI").andExpect(status().isNoContent()); // saying it twice is fine
        list("bot-maker", "NIFTYAGAIN", "^NSEI").andExpect(status().isBadRequest());
        list("bot-maker", "TCS", "TCS.NS").andExpect(status().isBadRequest());

        mvc.perform(get("/api/instruments")).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.symbol == 'NIFTY50')].source").value("^NSEI"))
                .andExpect(jsonPath("$.length()").value(5));
        placeAndGetId("alice", """
                {"symbol":"NIFTY50","side":"BUY","type":"LIMIT","price":"25700.00","quantity":1}""");
    }

    // ---- orders on behalf of a trader ----

    @Test
    void theSameRequestIsOneOrderEvenWhenItArrivesManyTimesAtOnce() throws Exception {
        String body = """
                {"requestId":"strategy-1-500","trader":"meera","symbol":"TCS","side":"BUY","quantity":3}""";
        List<String> answers = new CopyOnWriteArrayList<>();
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(6)) {
            for (int i = 0; i < 6; i++) {
                pool.submit(() -> answers.add(mvc.perform(post("/internal/orders").contentType(MediaType.APPLICATION_JSON)
                        .content(body)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()));
            }
        }
        assertEquals(6, answers.size());
        assertEquals(1, answers.stream().map(a -> (Long) JsonPath.read(a, "$.id")).distinct().count());
        assertEquals(1, store.findRecent("meera").size());

        // Whoever lost the race had already reserved money. All of that, and only that, is given back.
        long winner = store.findRecent("meera").getFirst().id();
        await().atMost(Duration.ofSeconds(10)).until(() -> store.abandonedHolds(Instant.now()).isEmpty());
        int reserved = (int) org.mockito.Mockito.mockingDetails(ledger).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("placeHold")).count();
        verify(ledger, org.mockito.Mockito.times(reserved - 1)).releaseHold(org.mockito.ArgumentMatchers.longThat(id -> id != winner));
        verify(ledger, org.mockito.Mockito.never()).releaseHold(winner);
    }

    @Test
    void onlyInternalPathsWorkWithoutAToken() throws Exception {
        mvc.perform(get("/api/orders")).andExpect(status().isUnauthorized());
        mvc.perform(get("/internal/orders/meera/1")).andExpect(status().isNotFound());
    }
}
