package com.stocks.options.deals;

import com.stocks.options.deals.Deal.Side;
import com.stocks.options.deals.Deal.Status;
import com.stocks.options.market.Contract;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

@Repository
public class DealStore {

    /** @param payoutPaise per unit */
    public record Settlement(String contract, long spotPaise, long payoutPaise, Instant fixedAt, Instant paidAt) {
    }

    private static final String COLUMNS = """
            id, request_id, trader, contract, expires_at, side, quantity, price_paise, spot_paise, status, reason,
            created_at, updated_at""";
    private static final RowMapper<Deal> DEAL = (rs, n) -> new Deal(rs.getLong("id"), rs.getString("request_id"),
            rs.getString("trader"), rs.getString("contract"), instant(rs.getObject("expires_at", LocalDateTime.class)),
            Side.valueOf(rs.getString("side")), rs.getLong("quantity"), rs.getLong("price_paise"), rs.getLong("spot_paise"),
            Status.valueOf(rs.getString("status")), rs.getString("reason"), instant(rs.getObject("created_at", LocalDateTime.class)),
            instant(rs.getObject("updated_at", LocalDateTime.class)));
    private static final RowMapper<Settlement> SETTLEMENT = (rs, n) -> new Settlement(rs.getString("contract"),
            rs.getLong("spot_paise"), rs.getLong("payout_paise"), instant(rs.getObject("fixed_at", LocalDateTime.class)),
            instant(rs.getObject("paid_at", LocalDateTime.class)));

    private final JdbcClient jdbc;

    public DealStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static LocalDateTime utc(Instant t) {
        return LocalDateTime.ofInstant(t, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }

    /** Writes a new PENDING deal. If this request was made before, returns that deal instead: a retry is not a second deal. */
    public Deal open(String trader, String requestId, Contract contract, Side side, long quantity, long pricePaise,
                     long spotPaise, Instant now) {
        try {
            jdbc.sql("""
                            INSERT INTO deals (request_id, trader, contract, expires_at, side, quantity, price_paise, spot_paise,
                                               status, created_at, updated_at)
                            VALUES (:request, :trader, :contract, :expires, :side, :quantity, :price, :spot, 'PENDING', :now, :now)""")
                    .param("request", requestId).param("trader", trader).param("contract", contract.name())
                    .param("expires", utc(contract.expiry())).param("side", side.name()).param("quantity", quantity)
                    .param("price", pricePaise).param("spot", spotPaise).param("now", utc(now)).update();
        } catch (DuplicateKeyException sameRequest) {
            // two copies of one request arrived at once; the other one wrote it
        }
        return find(trader, requestId).orElseThrow();
    }

    public Optional<Deal> find(String trader, String requestId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM deals WHERE trader = :trader AND request_id = :request")
                .param("trader", trader).param("request", requestId).query(DEAL).optional();
    }

    public Deal get(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM deals WHERE id = ?").param(id).query(DEAL).single();
    }

    /** Only a PENDING deal can end, and only once: whoever comes second (the sweeper or the request) changes nothing. */
    public boolean finish(long id, Status status, String reason, Instant now) {
        return jdbc.sql("UPDATE deals SET status = :status, reason = :reason, updated_at = :now WHERE id = :id AND status = 'PENDING'")
                .param("status", status.name()).param("reason", reason).param("now", utc(now)).param("id", id).update() == 1;
    }

    public List<Deal> pendingSince(Instant before) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM deals WHERE status = 'PENDING' AND created_at < ? ORDER BY id LIMIT 100")
                .param(utc(before)).query(DEAL).list();
    }

    /** Oldest first, so the average price can be worked out in order. */
    public List<Deal> doneBy(String trader) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM deals WHERE trader = ? AND status = 'DONE' ORDER BY id")
                .param(trader).query(DEAL).list();
    }

    public List<Deal> latestBy(String trader, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM deals WHERE trader = ? ORDER BY id DESC LIMIT ?")
                .param(trader).param(limit).query(DEAL).list();
    }

    /** Expired contracts that were ever traded and whose holders haven't been paid yet. */
    public List<String> expiredUnpaid(Instant now) {
        return jdbc.sql("""
                        SELECT DISTINCT d.contract FROM deals d LEFT JOIN settlements s ON s.contract = d.contract
                        WHERE d.expires_at <= :now AND d.status <> 'REFUSED' AND s.paid_at IS NULL""")
                .param("now", utc(now)).query(String.class).list();
    }

    public boolean anyPending(String contract) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM deals WHERE contract = ? AND status = 'PENDING')")
                .param(contract).query(Boolean.class).single();
    }

    public Optional<Settlement> settlement(String contract) {
        return jdbc.sql("SELECT * FROM settlements WHERE contract = ?").param(contract).query(SETTLEMENT).optional();
    }

    public List<Settlement> settlements(List<String> contracts) {
        if (contracts.isEmpty()) return List.of();
        return jdbc.sql("SELECT * FROM settlements WHERE contract IN (:contracts)").param("contracts", contracts).query(SETTLEMENT).list();
    }

    /** The first fixing wins. Returns the one that is stored, which can be an older one. */
    public Settlement fix(String contract, long spotPaise, long payoutPaise, Instant now) {
        jdbc.sql("INSERT IGNORE INTO settlements (contract, spot_paise, payout_paise, fixed_at) VALUES (?, ?, ?, ?)")
                .params(contract, spotPaise, payoutPaise, utc(now)).update();
        return settlement(contract).orElseThrow();
    }

    public void paid(String contract, Instant now) {
        jdbc.sql("UPDATE settlements SET paid_at = ? WHERE contract = ? AND paid_at IS NULL").params(utc(now), contract).update();
    }
}
