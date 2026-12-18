package com.stocks.order.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.springframework.data.domain.Persistable;

import java.time.Instant;

/** See V2__hold_intents.sql. */
@Entity
@Table(name = "hold_intents")
public class HoldIntent implements Persistable<Long> {

    @Id
    private Long orderId;
    private boolean sweeping;
    private Instant createdAt;

    protected HoldIntent() {
    }

    HoldIntent(long orderId, Instant createdAt) {
        this.orderId = orderId;
        this.createdAt = createdAt;
    }

    @Override
    public Long getId() {
        return orderId;
    }

    /** We assign the ID ourselves, so tell Spring Data this is an INSERT. Otherwise save() runs a SELECT first. */
    @Override
    public boolean isNew() {
        return true;
    }
}
