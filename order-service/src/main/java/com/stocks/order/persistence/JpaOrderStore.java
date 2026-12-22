package com.stocks.order.persistence;

import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.OrderCommand;
import com.stocks.contracts.Topics;
import com.stocks.order.domain.OrderRecord;
import com.stocks.order.metrics.Traces;
import com.stocks.order.persistence.OutboxRelay.OutboxFilled;
import com.stocks.order.domain.OrderStatus;
import com.stocks.order.service.OrderExceptions.HoldExpiredException;
import com.stocks.order.service.OrderStore;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * MySQL-backed OrderStore. Each public method is one transaction.
 *
 * Note WHERE @Transactional sits: on this bean's public methods, called FROM OrderService (another bean).
 * Calls between beans go through Spring's proxy, so the transaction really starts. If OrderService had a
 * @Transactional method calling another @Transactional method on ITSELF, the second annotation would be
 * silently ignored (self-invocation skips the proxy). Putting transactional boundaries on a separate bean
 * avoids that trap by design.
 */
@Repository
public class JpaOrderStore implements OrderStore {

    private static final List<OrderStatus> ACTIVE =
            Arrays.stream(OrderStatus.values()).filter(OrderStatus::isActive).toList();

    private final OrderJpaRepository orders;
    private final OutboxRepository outbox;
    private final HoldIntentRepository holds;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    private final Traces traces;

    public JpaOrderStore(OrderJpaRepository orders, OutboxRepository outbox,
                         HoldIntentRepository holds, Clock clock, Traces traces,
                         ApplicationEventPublisher events) {
        this.orders = orders;
        this.outbox = outbox;
        this.holds = holds;
        this.clock = clock;
        this.traces = traces;
        this.events = events;
    }

    @Override
    @Transactional(readOnly = true)
    public long highestId() {
        return orders.highestId();
    }

    @Override
    @Transactional
    public void beginHold(long orderId) {
        holds.save(new HoldIntent(orderId, clock.instant()));
    }

    @Override
    @Transactional
    public void forgetHold(long orderId) {
        holds.remove(orderId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> abandonedHolds(Instant before) {
        return holds.findAbandoned(before);
    }

    @Override
    @Transactional
    public boolean claimAbandonedHold(long orderId) {
        return holds.claimForSweep(orderId) == 1;
    }

    /**
     * THE OUTBOX PATTERN. The order row and the outbox row are written in ONE MySQL transaction.
     * There is no moment where the order exists but its Kafka message doesn't (or vice versa).
     * Getting it to Kafka is now the OutboxRelay's job, and it can retry for as long as it takes.
     */
    @Override
    @Transactional
    public void insertWithCommand(OrderRecord order, OrderCommand command) {
        if (holds.complete(order.id()) != 1) {
            throw new HoldExpiredException(order.id());
        }
        orders.save(OrderEntity.from(order));
        queue(command);
    }

    @Override
    @Transactional
    public void appendCommand(OrderCommand command) {
        queue(command);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<OrderRecord> findById(long id) {
        return orders.findById(id).map(OrderEntity::toRecord);
    }

    @Override
    @Transactional(readOnly = true)
    public List<OrderRecord> findRecent(String traderId) {
        return orders.findTop50ByTraderIdOrderByCreatedAtDesc(traderId).stream().map(OrderEntity::toRecord).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<OrderRecord> findActive(String traderId, String symbol) {
        return orders.findTop200ByTraderIdAndSymbolAndStatusIn(traderId, symbol, ACTIVE).stream()
                .map(OrderEntity::toRecord).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<OrderRecord> findAliveBetween(String traderId, String symbol, Instant from, Instant to) {
        return orders.findAliveBetween(traderId, symbol, from, to, ACTIVE).stream().map(OrderEntity::toRecord).toList();
    }

    /**
     * Load → change → Hibernate writes the difference at commit ("dirty checking"; no explicit save() call).
     * @Version guards against a concurrent writer: the loser gets an OptimisticLockingFailureException.
     *
     * One SELECT for all of them. Calling findById in a loop would be the "N+1 queries" problem. The UPDATEs at the end
     * travel together too, see hibernate.jdbc.batch_size and rewriteBatchedStatements in application.yml.
     */
    @Override
    @Transactional
    public void update(Map<Long, UnaryOperator<OrderRecord>> changes) {
        for (OrderEntity entity : orders.findAllById(changes.keySet())) {
            OrderRecord before = entity.toRecord();
            OrderRecord after = changes.get(before.id()).apply(before);
            if (!after.equals(before)) {
                entity.apply(after);
            }
        }
    }

    private void queue(OrderCommand command) {
        // Key = symbol, exactly as before: the relay preserves it, so per-symbol ordering survives the outbox.
        outbox.save(new OutboxMessage(Topics.ORDERS, command.symbol(), MessageCodec.encode(command), clock.instant(),
                command instanceof OrderCommand.NewOrder n ? n.orderId() : null, traces.current()));
        events.publishEvent(new OutboxFilled()); // wakes the relay, once this transaction has committed
    }
}
