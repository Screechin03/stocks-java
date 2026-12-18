package com.stocks.order.service;

import com.stocks.contracts.OrderCommand;
import com.stocks.contracts.Side;
import com.stocks.order.domain.OrderRecord;
import com.stocks.order.domain.Trigger;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Where triggers live. Every method is one atomic step; the rules between the steps are in TriggerService. */
public interface TriggerStore {

    long create(String traderId, String symbol, Side side, long quantity, Long lower, Long upper, Instant now);

    Optional<Trigger> find(String traderId, long id);

    /** All that are still waiting, plus the latest ones that are over. Newest change first. */
    List<Trigger> of(String traderId);

    int countWaiting(String traderId);

    /** @return false if it isn't waiting any more */
    boolean change(String traderId, long id, long quantity, Long lower, Long upper, Instant now);

    /** @return false if it isn't waiting any more */
    boolean cancel(String traderId, long id, Instant now);

    /** WAITING → FIRED for everything this trade reaches. @return how many */
    int fire(String symbol, long pricePaise, Instant tradedAt, Instant now);

    /**
     * Takes one FIRED trigger to place its order. Nobody else gets it before {@code until}; if we die, somebody does
     * after that. {@code orderId} marks this attempt: an older attempt that wakes up late can't finish any more.
     */
    Optional<Trigger> lease(long orderId, Instant now, Instant until);

    /** Saves the order, queues its command and sets the trigger to DONE, all or nothing. Throws if the lease is lost. */
    void complete(long triggerId, OrderRecord order, OrderCommand command);

    void fail(long triggerId, long orderId, String reason, Instant now);
}
