package com.stocks.order.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "outbox")
public class OutboxMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY) // MySQL AUTO_INCREMENT
    private Long id;

    private String topic;
    private String messageKey;
    private String payload;
    private Instant createdAt;
    private Instant publishedAt;
    private Long newOrderId;
    private String traceParent;

    protected OutboxMessage() {
    }

    OutboxMessage(String topic, String messageKey, String payload, Instant createdAt, Long newOrderId, String traceParent) {
        this.topic = topic;
        this.messageKey = messageKey;
        this.payload = payload;
        this.createdAt = createdAt;
        this.newOrderId = newOrderId;
        this.traceParent = traceParent;
    }

    public Long id() { return id; }
    public String topic() { return topic; }
    public String messageKey() { return messageKey; }
    public String payload() { return payload; }
    public Instant createdAt() { return createdAt; }
    /** null for a cancel */
    public Long newOrderId() { return newOrderId; }
    public String traceParent() { return traceParent; }
}
