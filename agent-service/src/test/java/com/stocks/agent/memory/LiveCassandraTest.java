package com.stocks.agent.memory;

import com.datastax.oss.driver.api.core.CqlSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.ai.vectorstore.cassandra.CassandraVectorStore;

import java.net.InetSocketAddress;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Against the Cassandra of ./dev.sh, with the production table shape: Spring AI creates the keyspace, the table and
 * the SAI indexes, and the point-in-time filter runs inside Cassandra's vector search. Off by default, because it
 * needs that Cassandra: mvn test -Dlive.cassandra=true
 */
@EnabledIfSystemProperty(named = "live.cassandra", matches = "true")
class LiveCassandraTest {

    @Test
    void theRealStoreFindsSimilarRunsAndKeepsTheHiddenPeriodHidden() throws Exception {
        try (CqlSession session = CqlSession.builder().addContactPoint(new InetSocketAddress("localhost", 9042)).withLocalDatacenter("datacenter1").build()) {
            session.execute(slow("DROP KEYSPACE IF EXISTS test_agents"));
            CassandraVectorStore store = MemoryConfig.build(new Words(), session, "test_agents", "research_memory");
            Memory memory = new Memory(() -> store);
            memory.remember(MemoryTest.finding("TCS", "Crossover 10 / 50", 1_000_000, 1_500_000, true), "Tata Consultancy Services", 1L);
            memory.remember(MemoryTest.finding("TCS", "Crossover 20 / 100", 1_800_000, 2_100_000, false), "Tata Consultancy Services", 2L);
            memory.remember(MemoryTest.finding("TCS", "Breakout 20 / 10", 2_050_000, 2_300_000, false), "Tata Consultancy Services", 3L);

            List<Memory.Recalled> found = memory.recall("trend rules on TCS", 2_000_000, 10);

            assertThat(found).extracting(r -> r.facts().lines().filter(l -> l.startsWith("Chosen")).findFirst().orElse(""))
                    .containsExactlyInAnyOrder("Chosen: Crossover 10 / 50. Reasons: It rides trends.", "Chosen: Crossover 20 / 100. Reasons: It rides trends.");
            assertThat(found).filteredOn(Memory.Recalled::verdictShown).singleElement().satisfies(r -> assertThat(r.heldUp()).isTrue());
            var indexes = session.execute("SELECT index_name FROM system_schema.indexes WHERE keyspace_name = 'test_agents'").all().stream()
                    .map(r -> r.getString("index_name")).toList();
            System.out.println("indexes in Cassandra: " + indexes);
            assertThat(indexes).hasSizeGreaterThanOrEqualTo(2); // the vector index and seen_to
            session.execute(slow("DROP KEYSPACE test_agents"));
        }
    }

    /** Schema changes wait for every node to agree: far longer than the driver's 2 second default. */
    private static com.datastax.oss.driver.api.core.cql.SimpleStatement slow(String cql) {
        return com.datastax.oss.driver.api.core.cql.SimpleStatement.newInstance(cql).setTimeout(java.time.Duration.ofSeconds(30));
    }
}
