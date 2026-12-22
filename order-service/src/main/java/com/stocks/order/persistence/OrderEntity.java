package com.stocks.order.persistence;

import com.stocks.contracts.OrderType;
import com.stocks.contracts.Purpose;
import com.stocks.contracts.Side;
import com.stocks.order.domain.OrderRecord;
import com.stocks.order.domain.OrderStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

/**
 * The JPA mapping of the orders table. Kept separate from OrderRecord on purpose:
 *  - JPA needs a MUTABLE class with a no-arg constructor (Hibernate creates it empty, then fills fields).
 *  - The rest of the code keeps working with the immutable OrderRecord.
 * Only this package knows about JPA. Column names come from Spring Boot's naming strategy: pricePaise → price_paise.
 */
@Entity
@Table(name = "orders")
public class OrderEntity {

    @Id
    private Long id;

    private String traderId;
    private String symbol;

    @Enumerated(EnumType.STRING) // store "BUY", not 0. ORDINAL breaks silently if someone reorders the enum.
    private Side side;

    @Enumerated(EnumType.STRING)
    private Purpose purpose;

    @Enumerated(EnumType.STRING)
    @Column(name = "order_type")
    private OrderType type;

    private long pricePaise;
    private long quantity;
    private long filledQuantity;

    @Enumerated(EnumType.STRING)
    private OrderStatus status;

    private String rejectReason;
    private long lastSequence;
    private Instant createdAt;
    private Instant updatedAt;

    /**
     * Optimistic locking: Hibernate adds "AND version = ?" to every UPDATE and increments it. If two transactions
     * loaded the same row and both try to save, the second one updates 0 rows and fails instead of silently
     * overwriting the first. A Long (not long) also tells Spring Data "null = new row → INSERT, don't SELECT first".
     */
    @Version
    private Long version;

    protected OrderEntity() {
        // for Hibernate
    }

    static OrderEntity from(OrderRecord r) {
        OrderEntity e = new OrderEntity();
        e.id = r.id();
        e.traderId = r.traderId();
        e.symbol = r.symbol();
        e.side = r.side();
        e.purpose = r.purpose();
        e.type = r.type();
        e.pricePaise = r.pricePaise();
        e.quantity = r.quantity();
        e.createdAt = r.createdAt();
        e.apply(r);
        return e;
    }

    /** Copies the fields that can change. Hibernate notices the changes ("dirty checking") and UPDATEs on commit. */
    void apply(OrderRecord r) {
        filledQuantity = r.filledQuantity();
        status = r.status();
        rejectReason = r.rejectReason();
        lastSequence = r.lastSequence();
        updatedAt = r.updatedAt();
    }

    OrderRecord toRecord() {
        return new OrderRecord(id, traderId, symbol, side, purpose, type, pricePaise, quantity, filledQuantity, status,
                rejectReason, lastSequence, createdAt, updatedAt);
    }
}
