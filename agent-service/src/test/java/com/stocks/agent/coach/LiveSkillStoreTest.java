package com.stocks.agent.coach;

import com.stocks.agent.core.Cassandra;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The profile table in the Cassandra of ./dev.sh. Off by default: mvn test -Dlive.cassandra=true */
@EnabledIfSystemProperty(named = "live.cassandra", matches = "true")
class LiveSkillStoreTest {

    @Test
    void rowsRoundTripAndEachLearnerIsOnePartition() {
        try (Cassandra cassandra = new Cassandra("localhost:9042", "datacenter1", "test_coach")) {
            cassandra.session().execute(Cassandra.schema("DROP TABLE IF EXISTS test_coach.skills"));
            CassandraSkillStore store = new CassandraSkillStore(cassandra, "skills");
            Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS); // Cassandra keeps milliseconds
            var suggested = new SkillStore.Row("ai-1", "Set a stop on every buy", "teaches", "reason",
                    List.of(new Skill.Step("Buy a few shares.", "trade"), new Skill.Step("Think first.", null)),
                    new Goal(Goal.Kind.SMALL_LOSSES, 5, null, 1.5), now, null, 2);
            store.save("asha", suggested);
            store.save("asha", new SkillStore.Row("basic-limit", null, null, null, null, null, null, now, 1));
            store.save("ravi", new SkillStore.Row("basic-cancel", null, null, null, null, null, null, null, 0));

            assertThat(store.of("asha")).containsExactlyInAnyOrder(suggested,
                    new SkillStore.Row("basic-limit", null, null, null, null, null, null, now, 1));
            store.save("asha", suggested.progress(5, now)); // an insert is an upsert
            assertThat(store.of("asha")).filteredOn(r -> r.id().equals("ai-1")).singleElement().satisfies(r -> {
                assertThat(r.have()).isEqualTo(5);
                assertThat(r.doneAt()).isEqualTo(now);
            });
            store.delete("asha", "ai-1");
            assertThat(store.of("asha")).extracting(SkillStore.Row::id).containsExactly("basic-limit");
            assertThat(store.of("ravi")).hasSize(1);
            cassandra.session().execute(Cassandra.schema("DROP KEYSPACE test_coach"));
        }
    }
}
