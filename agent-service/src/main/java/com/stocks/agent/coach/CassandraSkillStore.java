package com.stocks.agent.coach;

import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.stocks.agent.core.Cassandra;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The profile in Cassandra, modelled for its one question: "all skills of this learner". The learner is the
 * partition key, so that question reads one partition on one node, with no index and no scatter-gather; the skill
 * id is the clustering key, so a learner's skills sit together on disk, sorted.
 *
 * <pre>
 * CREATE TABLE skills (username text, id text, ..., PRIMARY KEY ((username), id))
 * </pre>
 *
 * Steps are a list of "page|text" strings and the goal four plain columns: Cassandra has collection and
 * user-defined types, but plain columns keep the table readable in cqlsh and easy to change.
 */
@Component
class CassandraSkillStore implements SkillStore {

    private final Cassandra cassandra;
    private final String table;
    private volatile Statements statements;

    CassandraSkillStore(Cassandra cassandra, @Value("${agents.coach.table}") String table) {
        this.cassandra = cassandra;
        this.table = table;
    }

    private record Statements(CqlSession session, PreparedStatement select, PreparedStatement upsert, PreparedStatement delete) {
    }

    /** The table and the prepared statements, made on first use (parsed once by Cassandra, then sent as an id). */
    private Statements statements() {
        Statements s = statements;
        if (s != null) return s;
        synchronized (this) {
            if (statements != null) return statements;
            CqlSession session = cassandra.session();
            String t = cassandra.keyspace() + "." + table;
            session.execute(Cassandra.schema("CREATE TABLE IF NOT EXISTS " + t + " (username text, id text, name text, teaches text, reason text, "
                    + "steps list<text>, goal_kind text, goal_count int, goal_symbol text, goal_percent double, "
                    + "created_at timestamp, done_at timestamp, have int, PRIMARY KEY ((username), id))"));
            statements = new Statements(session,
                    session.prepare("SELECT * FROM " + t + " WHERE username = ?"),
                    session.prepare("INSERT INTO " + t + " (username, id, name, teaches, reason, steps, goal_kind, goal_count, goal_symbol, goal_percent, "
                            + "created_at, done_at, have) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"),
                    session.prepare("DELETE FROM " + t + " WHERE username = ? AND id = ?"));
            return statements;
        }
    }

    @Override
    public List<SkillStore.Row> of(String user) {
        Statements s = statements();
        return s.session().execute(s.select().bind(user)).all().stream().map(CassandraSkillStore::row).toList();
    }

    private static SkillStore.Row row(com.datastax.oss.driver.api.core.cql.Row r) {
        List<String> steps = r.getList("steps", String.class);
        String kind = r.getString("goal_kind");
        Goal goal = kind == null ? null : new Goal(Goal.Kind.valueOf(kind), r.getInt("goal_count"), r.getString("goal_symbol"),
                r.isNull("goal_percent") ? null : r.getDouble("goal_percent"));
        return new SkillStore.Row(r.getString("id"), r.getString("name"), r.getString("teaches"), r.getString("reason"),
                steps == null || steps.isEmpty() ? null : steps.stream().map(CassandraSkillStore::step).toList(), goal,
                r.getInstant("created_at"), r.getInstant("done_at"), r.getInt("have"));
    }

    private static Skill.Step step(String s) {
        int bar = s.indexOf('|');
        String page = s.substring(0, bar);
        return new Skill.Step(s.substring(bar + 1), page.isEmpty() ? null : page);
    }

    /** An INSERT in Cassandra is an upsert: writing a row that exists replaces its columns. No read before write. */
    @Override
    public void save(String user, SkillStore.Row row) {
        Statements s = statements();
        Goal g = row.goal();
        s.session().execute(s.upsert().bind(user, row.id(), row.name(), row.teaches(), row.reason(),
                row.steps() == null ? null : row.steps().stream().map(st -> (st.page() == null ? "" : st.page()) + "|" + st.text()).toList(),
                g == null ? null : g.kind().name(), g == null ? null : g.count(), g == null ? null : g.symbol(), g == null ? null : g.percent(),
                row.createdAt(), row.doneAt(), row.have()));
    }

    @Override
    public void delete(String user, String id) {
        Statements s = statements();
        s.session().execute(s.delete().bind(user, id));
    }
}
