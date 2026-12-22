package com.stocks.order.persistence;

import com.stocks.contracts.OrderCommand;
import com.stocks.contracts.Purpose;
import com.stocks.contracts.ShortChanged;
import com.stocks.contracts.Side;
import com.stocks.order.domain.OrderRecord;
import com.stocks.order.domain.Trigger;
import com.stocks.order.domain.Trigger.Status;
import com.stocks.order.service.OrderStore;
import com.stocks.order.service.TriggerStore;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

/**
 * Plain SQL instead of JPA, because the whole design IS the SQL: every state change is one UPDATE whose WHERE clause
 * says which state it expects. "1 row changed" = we did it, "0 rows" = somebody was faster. That is compare-and-swap,
 * with the database as the referee, and it needs no locks and no version column.
 *
 * JdbcClient and JPA can share a transaction (complete() below relies on it): Spring's JpaTransactionManager hands the
 * same database connection to both.
 */
@Repository
class JdbcTriggerStore implements TriggerStore {

    private static final String REACHED = """
            status = 'WAITING' and symbol = :symbol and armed_at <= :tradedAt
            and (lower_paise >= :price or upper_paise <= :price)""";
    /** The last attempt may still hold shares in the ledger. Wait until HoldSweeper has given them back. */
    private static final String DUE = """
            status = 'FIRED' and next_attempt_at <= :now
            and not exists (select 1 from hold_intents h where h.order_id = triggers.order_id)""";

    private final JdbcClient jdbc;
    private final OrderStore orders;

    JdbcTriggerStore(JdbcClient jdbc, OrderStore orders) {
        this.jdbc = jdbc;
        this.orders = orders;
    }

    @Override
    public long create(String traderId, String symbol, Side side, Purpose purpose, long quantity, Long lower, Long upper, Instant now) {
        return insert(traderId, symbol, side, purpose, false, quantity, lower, upper, now);
    }

    private long insert(String traderId, String symbol, Side side, Purpose purpose, boolean forced, long quantity,
                        Long lower, Long upper, Instant now) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        jdbc.sql("""
                        insert into triggers (trader_id, symbol, side, purpose, forced, quantity, lower_paise, upper_paise, status,
                                              armed_at, created_at, updated_at)
                        values (:trader, :symbol, :side, :purpose, :forced, :quantity, :lower, :upper, 'WAITING', :now, :now, :now)""")
                .param("trader", traderId).param("symbol", symbol).param("side", side.name())
                .param("purpose", purpose.name()).param("forced", forced).param("quantity", quantity)
                .param("lower", lower).param("upper", upper).param("now", utc(now)).update(key);
        return key.getKey().longValue();
    }

    @Override
    public Optional<Trigger> find(String traderId, long id) {
        return jdbc.sql("select * from triggers where id = ? and trader_id = ?").params(id, traderId)
                .query(JdbcTriggerStore::row).optional();
    }

    @Override
    public List<Trigger> of(String traderId) {
        return jdbc.sql("""
                        (select * from triggers where trader_id = :trader and status in ('WAITING', 'FIRED'))
                        union all
                        (select * from triggers where trader_id = :trader and status in ('DONE', 'FAILED')
                         order by updated_at desc limit 10)
                        order by updated_at desc""")
                .param("trader", traderId).query(JdbcTriggerStore::row).list();
    }

    @Override
    public int countWaiting(String traderId) {
        return jdbc.sql("select count(*) from triggers where trader_id = ? and status = 'WAITING' and not forced").param(traderId)
                .query(Integer.class).single();
    }

    @Override
    public boolean change(String traderId, long id, long quantity, Long lower, Long upper, Instant now) {
        return jdbc.sql("""
                        update triggers set quantity = :quantity, lower_paise = :lower, upper_paise = :upper,
                                            armed_at = :now, updated_at = :now
                        where id = :id and trader_id = :trader and status = 'WAITING' and not forced""")
                .param("quantity", quantity).param("lower", lower).param("upper", upper).param("now", utc(now))
                .param("id", id).param("trader", traderId).update() == 1;
    }

    @Override
    public boolean cancel(String traderId, long id, Instant now) {
        return jdbc.sql("""
                        update triggers set status = 'CANCELLED', updated_at = :now
                        where id = :id and trader_id = :trader and status = 'WAITING' and not forced""")
                .param("now", utc(now)).param("id", id).param("trader", traderId).update() == 1;
    }

    /**
     * If the guard has just fired there is no WAITING one, and this arms a second. That's intended: should the first one
     * get nothing (no sellers), the second tries again at the next trade. If it gets everything, the next message says
     * "0 open" and removes the second.
     */
    @Override
    @Transactional
    public void guard(ShortChanged p, Instant now) {
        jdbc.sql("insert into short_versions (trader_id, symbol, version) values (:trader, :symbol, 0) on duplicate key update version = version")
                .param("trader", p.trader()).param("symbol", p.symbol()).update();
        int news = jdbc.sql("update short_versions set version = :version where trader_id = :trader and symbol = :symbol and version < :version")
                .param("version", p.version()).param("trader", p.trader()).param("symbol", p.symbol()).update();
        if (news == 0) {
            return;
        }
        String waiting = " where trader_id = :trader and symbol = :symbol and forced and status = 'WAITING'";
        if (p.openQuantity() == 0) {
            jdbc.sql("update triggers set status = 'CANCELLED', updated_at = :now" + waiting)
                    .param("now", utc(now)).param("trader", p.trader()).param("symbol", p.symbol()).update();
            return;
        }
        int changed = jdbc.sql("update triggers set quantity = :quantity, upper_paise = :limit, armed_at = :now, updated_at = :now" + waiting)
                .param("quantity", p.openQuantity()).param("limit", p.limitPaise()).param("now", utc(now))
                .param("trader", p.trader()).param("symbol", p.symbol()).update();
        if (changed == 0) {
            insert(p.trader(), p.symbol(), Side.BUY, Purpose.COVER, true, p.openQuantity(), null, p.limitPaise(), now);
        }
    }

    /** Runs for every batch of trades, and almost always finds nothing. A plain SELECT: it takes no locks. */
    @Override
    public boolean anyReached(String symbol, long lowest, long highest) {
        return jdbc.sql("""
                        select exists (select 1 from triggers where status = 'WAITING' and symbol = :symbol
                                       and (lower_paise >= :lowest or upper_paise <= :highest))""")
                .param("symbol", symbol).param("lowest", lowest).param("highest", highest)
                .query(Boolean.class).single();
    }

    @Override
    public int fire(String symbol, long price, Instant tradedAt, Instant now) {
        return jdbc.sql("update triggers set status = 'FIRED', fired_paise = :price, next_attempt_at = :now,"
                        + " updated_at = :now where " + REACHED)
                .param("symbol", symbol).param("price", price).param("tradedAt", utc(tradedAt)).param("now", utc(now))
                .update();
    }

    @Override
    public Optional<Trigger> lease(long orderId, Instant now, Instant until) {
        Optional<Long> id = jdbc.sql("select id from triggers where " + DUE + " order by next_attempt_at limit 1")
                .param("now", utc(now)).query(Long.class).optional();
        if (id.isEmpty()) {
            return Optional.empty();
        }
        int won = jdbc.sql("update triggers set order_id = :orderId, next_attempt_at = :until where id = :id and " + DUE)
                .param("orderId", orderId).param("until", utc(until)).param("id", id.get()).param("now", utc(now)).update();
        return won == 0 ? Optional.empty()
                : jdbc.sql("select * from triggers where id = ?").param(id.get()).query(JdbcTriggerStore::row).optional();
    }

    @Override
    @Transactional
    public void complete(long triggerId, OrderRecord order, OrderCommand command) {
        orders.insertWithCommand(order, command); // joins this transaction
        int done = jdbc.sql("""
                        update triggers set status = 'DONE', updated_at = :now
                        where id = :id and order_id = :orderId and status = 'FIRED'""")
                .param("now", utc(order.createdAt())).param("id", triggerId).param("orderId", order.id()).update();
        if (done != 1) {
            throw new IllegalStateException("another attempt took over trigger " + triggerId); // rolls back the order too
        }
    }

    @Override
    public void fail(long triggerId, long orderId, String reason, Instant now) {
        jdbc.sql("""
                        update triggers set status = 'FAILED', reason = :reason, updated_at = :now
                        where id = :id and order_id = :orderId and status = 'FIRED'""")
                .param("reason", reason).param("now", utc(now)).param("id", triggerId).param("orderId", orderId).update();
    }

    private static Trigger row(ResultSet rs, int n) throws SQLException {
        return new Trigger(rs.getLong("id"), rs.getString("trader_id"), rs.getString("symbol"),
                Side.valueOf(rs.getString("side")), Purpose.valueOf(rs.getString("purpose")),
                rs.getBoolean("forced"), rs.getLong("quantity"), rs.getObject("lower_paise", Long.class),
                rs.getObject("upper_paise", Long.class), Status.valueOf(rs.getString("status")),
                rs.getObject("fired_paise", Long.class), rs.getObject("order_id", Long.class), rs.getString("reason"),
                instant(rs, "created_at"), instant(rs, "updated_at"));
    }

    /** DATETIME has no time zone. A LocalDateTime passes through the driver untouched, a Timestamp would be shifted. */
    private static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, LocalDateTime.class).toInstant(ZoneOffset.UTC);
    }
}
