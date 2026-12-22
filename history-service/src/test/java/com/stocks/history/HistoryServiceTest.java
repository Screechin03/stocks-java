package com.stocks.history;

import com.stocks.contracts.Topics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.testcontainers.cassandra.CassandraContainer;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/**
 * The whole service with a real Cassandra (Docker) and a real Kafka broker (in this JVM). Test classes with the same
 * set-up share ONE running service: Spring keeps it and starts Cassandra only once.
 */
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}")
@EmbeddedKafka(partitions = Topics.PARTITIONS)
@AutoConfigureMockMvc
@Import(HistoryServiceTest.Containers.class)
public @interface HistoryServiceTest {

    class Containers {
        @Bean
        @ServiceConnection
        CassandraContainer cassandra() {
            return new CassandraContainer("cassandra:5.0")
                    .withEnv("MAX_HEAP_SIZE", "512M").withEnv("HEAP_NEWSIZE", "128M")
                    .withEnv("JVM_EXTRA_OPTS", "-Dcassandra.skip_wait_for_gossip_to_settle=0");
        }
    }
}
