package com.stocks.order.persistence;

import com.stocks.order.domain.OrderStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/**
 * Spring Data: you declare an INTERFACE, Spring generates the implementation at startup
 * (save, findById, findAll, delete... all for free).
 */
interface OrderJpaRepository extends JpaRepository<OrderEntity, Long> {

    @Query("select coalesce(max(o.id), 0) from OrderEntity o") // reads one entry at the end of the primary key
    long highestId();

    List<OrderEntity> findTop50ByTraderIdOrderByCreatedAtDesc(String traderId);

    List<OrderEntity> findTop200ByTraderIdAndSymbolAndStatusIn(String traderId, String symbol,
                                                               Collection<OrderStatus> statuses);

    /** updated_at of a finished order is the moment it ended. The index on (trader_id, created_at) finds the rows. */
    @Query("""
            select o from OrderEntity o where o.traderId = :trader and o.symbol = :symbol and o.createdAt <= :to
            and (o.updatedAt >= :from or o.status in :active) order by o.createdAt desc limit 100""")
    List<OrderEntity> findAliveBetween(String trader, String symbol, Instant from, Instant to, Collection<OrderStatus> active);
}
