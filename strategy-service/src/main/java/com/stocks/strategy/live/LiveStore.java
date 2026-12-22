package com.stocks.strategy.live;

import com.stocks.engine.Side;
import com.stocks.strategy.Rule;
import com.stocks.strategy.live.LiveStrategy.Decision;
import com.stocks.strategy.live.LiveStrategy.Status;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

/** Live strategies and their orders in MySQL. Every step is written down BEFORE the next one, so a restart can go on. */
@Repository
public class LiveStore {

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    LiveStore(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public long create(String trader, String symbol, Rule rule, int seconds, long budget, Instant now) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        jdbc.sql("""
                        insert into strategies (trader_id, symbol, rule, seconds, budget_paise, cash_paise, quantity,
                                                last_bar, status, created_at, updated_at)
                        values (:trader, :symbol, :rule, :seconds, :budget, :budget, 0, 0, 'RUNNING', :now, :now)""")
                .param("trader", trader).param("symbol", symbol).param("rule", json.writerFor(Rule.class).writeValueAsString(rule))
                .param("seconds", seconds).param("budget", budget).param("now", utc(now)).update(key);
        return key.getKey().longValue();
    }

    public int countRunning(String trader) {
        return jdbc.sql("select count(*) from strategies where trader_id = :t and status = 'RUNNING'")
                .param("t", trader).query(Integer.class).single();
    }

    public List<LiveStrategy> of(String trader) {
        return jdbc.sql("select * from strategies where trader_id = :t order by id desc limit 20")
                .param("t", trader).query(this::strategy).list();
    }

    public Optional<LiveStrategy> find(long id) {
        return jdbc.sql("select * from strategies where id = :id").param("id", id).query(this::strategy).optional();
    }

    /** The running ones, and stopped ones with an order on the way: that order still has to be accounted for. */
    public List<LiveStrategy> busy() {
        return jdbc.sql("""
                        select * from strategies s where status = 'RUNNING'
                        or exists (select 1 from decisions d where d.open_for = s.id)""")
                .query(this::strategy).list();
    }

    public Optional<Decision> openDecision(long strategyId) {
        return jdbc.sql("select * from decisions where open_for = :id").param("id", strategyId)
                .query(LiveStore::decision).optional();
    }

    public List<Decision> decisions(long strategyId) {
        return jdbc.sql("select * from decisions where strategy_id = :id order by created_at desc limit 20")
                .param("id", strategyId).query(LiveStore::decision).list();
    }

    /** @return false if somebody else (a second instance, or the trader pressing stop) was faster */
    @Transactional
    public boolean sawBar(long id, long bar, Instant now) {
        return jdbc.sql("""
                        update strategies set last_bar = :bar, updated_at = :now
                        where id = :id and status = 'RUNNING' and last_bar < :bar""")
                .param("bar", bar).param("now", utc(now)).param("id", id).update() == 1;
    }

    /**
     * The decision and "I have seen this bar" belong together: with only one of them after a crash, the strategy would
     * skip its trade or make it twice. The order itself is NOT placed in here; no HTTP call inside a transaction.
     */
    @Transactional
    public void decide(LiveStrategy s, long bar, Side side, long quantity, Instant now) {
        if (!sawBar(s.id(), bar, now)) return;
        jdbc.sql("""
                        insert into decisions (request_id, strategy_id, open_for, side, quantity, created_at)
                        values (:request, :id, :id, :side, :quantity, :now)""")
                .param("request", "strategy-" + s.id() + "-" + bar).param("id", s.id())
                .param("side", side.name()).param("quantity", quantity).param("now", utc(now)).update();
    }

    @Transactional
    public void placed(String requestId, long orderId) {
        jdbc.sql("update decisions set order_id = :order where request_id = :request")
                .param("order", orderId).param("request", requestId).update();
    }

    /** "and open_for is not null" makes a second call change nothing, or the money would be counted twice. */
    @Transactional
    public void settled(Decision d, long filled, long value, Instant now) {
        int first = jdbc.sql("""
                        update decisions set open_for = null, filled = :filled, value_paise = :value
                        where request_id = :request and open_for is not null""")
                .param("filled", filled).param("value", value).param("request", d.requestId()).update();
        if (first == 0) return;
        int sign = d.side() == Side.BUY ? 1 : -1;
        jdbc.sql("""
                        update strategies set quantity = quantity + :shares, cash_paise = cash_paise + :cash, updated_at = :now
                        where id = :id""")
                .param("shares", sign * filled).param("cash", -sign * value).param("now", utc(now))
                .param("id", d.strategyId()).update();
    }

    @Transactional
    public void refused(Decision d, String reason, Instant now) {
        settled(d, 0, 0, now);
        jdbc.sql("""
                        update strategies set status = 'FAILED', reason = :reason, updated_at = :now
                        where id = :id and status = 'RUNNING'""")
                .param("reason", reason.length() > 255 ? reason.substring(0, 255) : reason).param("now", utc(now))
                .param("id", d.strategyId()).update();
    }

    @Transactional
    public boolean stop(String trader, long id, Instant now) {
        return jdbc.sql("""
                        update strategies set status = 'STOPPED', updated_at = :now
                        where id = :id and trader_id = :trader and status = 'RUNNING'""")
                .param("now", utc(now)).param("id", id).param("trader", trader).update() == 1;
    }

    private LiveStrategy strategy(ResultSet rs, int n) throws SQLException {
        return new LiveStrategy(rs.getLong("id"), rs.getString("trader_id"), rs.getString("symbol"),
                json.readValue(rs.getString("rule"), Rule.class), rs.getInt("seconds"), rs.getLong("budget_paise"),
                rs.getLong("cash_paise"), rs.getLong("quantity"), rs.getLong("last_bar"),
                Status.valueOf(rs.getString("status")), rs.getString("reason"), instant(rs, "created_at"));
    }

    private static Decision decision(ResultSet rs, int n) throws SQLException {
        return new Decision(rs.getString("request_id"), rs.getLong("strategy_id"), Side.valueOf(rs.getString("side")),
                rs.getLong("quantity"), rs.getObject("order_id", Long.class), rs.getObject("filled", Long.class),
                rs.getObject("value_paise", Long.class), instant(rs, "created_at"));
    }

    private static LocalDateTime utc(Instant t) {
        return LocalDateTime.ofInstant(t, ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, LocalDateTime.class).toInstant(ZoneOffset.UTC);
    }
}
