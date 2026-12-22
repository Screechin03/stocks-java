package com.stocks.ledger.domain;

import com.stocks.contracts.Purpose;
import com.stocks.contracts.Side;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Repository
public class HoldRepository {

    private final JdbcClient jdbc;
    private final JdbcTemplate batches;

    public HoldRepository(JdbcClient jdbc, JdbcTemplate batches) {
        this.jdbc = jdbc;
        this.batches = batches;
    }

    void insert(Hold h) {
        jdbc.sql("""
                        INSERT INTO holds (order_id, owner, symbol, side, purpose, hold_price_paise, quantity, open_quantity)
                        VALUES (:id, :owner, :symbol, :side, :purpose, :price, :qty, :qty)""")
                .param("id", h.orderId()).param("owner", h.owner()).param("symbol", h.symbol())
                .param("side", h.side().name()).param("purpose", h.purpose().name()).param("price", h.holdPricePaise()).param("qty", h.quantity())
                .update();
    }

    /**
     * Reads the holds and LOCKS their rows until the transaction ends, so two events can't consume one at once.
     * Always in ascending ID order, like everyone else who locks several rows: that's how deadlocks are avoided.
     *
     * @return by order ID; unknown orders are missing
     */
    Map<Long, Hold> lock(Collection<Long> orderIds) {
        if (orderIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Hold> result = new HashMap<>();
        jdbc.sql("SELECT * FROM holds WHERE order_id IN (:ids) ORDER BY order_id FOR UPDATE")
                .param("ids", orderIds)
                .query((rs, n) -> new Hold(rs.getLong("order_id"), rs.getString("owner"), rs.getString("symbol"),
                        Side.valueOf(rs.getString("side")), Purpose.valueOf(rs.getString("purpose")), rs.getLong("hold_price_paise"),
                        rs.getLong("quantity"), rs.getLong("open_quantity")))
                .list().forEach(h -> result.put(h.orderId(), h));
        return result;
    }

    void saveOpenQuantities(List<Hold> locked) {
        batches.batchUpdate("UPDATE holds SET open_quantity = ? WHERE order_id = ?",
                locked.stream().map(h -> new Object[]{h.openQuantity(), h.orderId()}).toList());
    }
}
