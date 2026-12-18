package com.stocks.history;

import com.stocks.contracts.FillRecorded;
import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.Side;
import com.stocks.contracts.Topics;
import com.stocks.history.FillStore.Cursor;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.cassandra.CassandraContainer;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;

import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The whole service with a real Cassandra (Docker) and a real Kafka broker (in this JVM). */
@SpringBootTest(properties = "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}")
@EmbeddedKafka(partitions = Topics.PARTITIONS)
@AutoConfigureMockMvc
class HistoryTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class Containers {
        @Bean
        @ServiceConnection
        CassandraContainer cassandra() {
            return new CassandraContainer("cassandra:5.0")
                    .withEnv("MAX_HEAP_SIZE", "512M").withEnv("HEAP_NEWSIZE", "128M")
                    .withEnv("JVM_EXTRA_OPTS", "-Dcassandra.skip_wait_for_gossip_to_settle=0");
        }
    }

    private static final Instant NOON = Instant.parse("2026-12-18T12:00:00Z");

    @Autowired FillStore store;
    @Autowired MockMvc mvc;
    @Autowired EmbeddedKafkaBroker broker;

    private static FillRecorded fill(long id, String trader, String symbol, Instant at) {
        return new FillRecorded(id, symbol + "-" + id, 1_000 + id, trader, symbol, Side.BUY, 5, 250_000, at);
    }

    private List<Long> ids(String trader, String scope, int pageSize) {
        List<Long> all = new ArrayList<>();
        Cursor from = Cursor.NEWEST;
        while (true) {
            FillStore.Page page = store.page(trader, scope, from, pageSize);
            assertTrue(page.fills().size() <= pageSize);
            page.fills().forEach(f -> all.add(f.fillId()));
            if (page.next() == null) return all;
            from = Cursor.parse(page.next());
        }
    }

    @Test
    void pagesWalkBackOverDaysWithoutGapsOrRepeats() {
        // 23 fills: 10 today, 10 yesterday, 3 a year ago. Page sizes that end inside a day and exactly on its edge.
        List<FillRecorded> fills = new ArrayList<>();
        for (long id = 1; id <= 23; id++) {
            Duration ago = id <= 3 ? Duration.ofDays(365) : id <= 13 ? Duration.ofDays(1) : Duration.ZERO;
            fills.add(fill(id, "walker", id % 2 == 0 ? "TCS" : "INFY", NOON.minus(ago)));
        }
        store.save(fills);

        List<Long> newestFirst = LongStream.rangeClosed(1, 23).map(i -> 24 - i).boxed().toList();
        for (int pageSize : new int[]{1, 4, 10, 23, 50}) {
            assertEquals(newestFirst, ids("walker", FillStore.ALL, pageSize), "page size " + pageSize);
        }
        assertEquals(newestFirst.stream().filter(i -> i % 2 == 0).toList(), ids("walker", "TCS", 4));
    }

    @Test
    void savingTheSameFillTwiceKeepsOne() {
        FillRecorded f = fill(50, "twice", "TCS", NOON);
        store.save(List.of(f, f));
        store.save(List.of(f));
        assertEquals(List.of(f), store.page("twice", FillStore.ALL, Cursor.NEWEST, 10).fills());
    }

    @Test
    void fromKafkaToTheApiAndOnlyForTheirOwner() throws Exception {
        var props = KafkaTestUtils.producerProps(broker);
        var producers = new DefaultKafkaProducerFactory<>(props, new StringSerializer(), new StringSerializer());
        var kafka = new KafkaTemplate<>(producers);
        kafka.send(Topics.FILLS, "meera", "this is not json"); // must not block what comes after it
        for (long id = 70; id < 73; id++) {
            kafka.send(Topics.FILLS, "meera", MessageCodec.encode(fill(id, "meera", "TCS", NOON)));
        }

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                mvc.perform(get("/api/history/trades").with(jwt().jwt(j -> j.subject("meera"))))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.trades", hasSize(3)))
                        .andExpect(jsonPath("$.trades[0].tradeId").value("TCS-72"))
                        .andExpect(jsonPath("$.next").isEmpty()));
        mvc.perform(get("/api/history/trades?limit=2").with(jwt().jwt(j -> j.subject("meera"))))
                .andExpect(jsonPath("$.next").value("2026-12-18.71"));
        mvc.perform(get("/api/history/trades").with(jwt().jwt(j -> j.subject("nosy"))))
                .andExpect(jsonPath("$.trades", hasSize(0)));
        producers.destroy();
    }

    @Test
    void badRequestsAreExplainedAndStrangersStayOut() throws Exception {
        mvc.perform(get("/api/history/trades")).andExpect(status().isUnauthorized());
        for (String query : List.of("before=yesterday", "limit=0", "limit=1000")) {
            mvc.perform(get("/api/history/trades?" + query).with(jwt())).andExpect(status().isBadRequest());
        }
    }
}
