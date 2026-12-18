package com.stocks.ledger.domain;

import com.stocks.contracts.Side;
import com.stocks.ledger.domain.LedgerExceptions.LedgerInvariantException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public class HoldRepository {

    private final JdbcClient jdbc;

    public HoldRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(Hold h) {
        jdbc.sql("""
                        INSERT INTO holds (order_id, owner, symbol, side, hold_price_paise, quantity, open_quantity)
                        VALUES (:id, :owner, :symbol, :side, :price, :qty, :qty)""")
                .param("id", h.orderId()).param("owner", h.owner()).param("symbol", h.symbol())
                .param("side", h.side().name()).param("price", h.holdPricePaise()).param("qty", h.quantity())
                .update();
    }

    /** Reads the hold and LOCKS its row until the transaction ends, so two events can't consume it at once. */
    Optional<Hold> lock(long orderId) {
        return jdbc.sql("SELECT * FROM holds WHERE order_id = :id FOR UPDATE")
                .param("id", orderId)
                .query((rs, n) -> new Hold(rs.getLong("order_id"), rs.getString("owner"), rs.getString("symbol"),
                        Side.valueOf(rs.getString("side")), rs.getLong("hold_price_paise"),
                        rs.getLong("quantity"), rs.getLong("open_quantity")))
                .optional();
    }

    void consume(long orderId, long shares) {
        int updated = jdbc.sql("""
                        UPDATE holds SET open_quantity = open_quantity - :qty
                        WHERE order_id = :id AND open_quantity >= :qty""")
                .param("qty", shares).param("id", orderId)
                .update();
        if (updated == 0) {
            throw new LedgerInvariantException("order " + orderId + " has less than " + shares + " open shares");
        }
    }
}
