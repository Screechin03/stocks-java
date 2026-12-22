package com.stocks.order.persistence;

import com.stocks.contracts.OrderCommand;
import com.stocks.order.domain.OrderRecord;
import com.stocks.order.service.OrderStore;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/** Which request led to which order. See V5__order_requests.sql. */
@Repository
public class OrderRequests {

    private final JdbcClient jdbc;
    private final OrderStore orders;

    OrderRequests(JdbcClient jdbc, OrderStore orders) {
        this.jdbc = jdbc;
        this.orders = orders;
    }

    public Optional<Long> orderOf(String requestId) {
        return jdbc.sql("select order_id from order_requests where request_id = :id").param("id", requestId)
                .query(Long.class).optional();
    }

    /**
     * Both or none, in one transaction.
     *
     * @throws org.springframework.dao.DuplicateKeyException an identical request was faster; nothing has been saved
     */
    @Transactional
    public void save(String requestId, OrderRecord order, OrderCommand command) {
        jdbc.sql("insert into order_requests (request_id, order_id) values (:id, :order)")
                .param("id", requestId).param("order", order.id()).update();
        orders.insertWithCommand(order, command); // joins this transaction
    }
}
