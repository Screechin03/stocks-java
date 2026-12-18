package com.stocks.order.persistence;

import com.stocks.order.domain.OrderStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

/**
 * Spring Data: you declare an INTERFACE, Spring generates the implementation at startup
 * (save, findById, findAll, delete... all for free).
 */
interface OrderJpaRepository extends JpaRepository<OrderEntity, Long> {

    List<OrderEntity> findTop50ByTraderIdOrderByCreatedAtDesc(String traderId);

    List<OrderEntity> findTop200ByTraderIdAndSymbolAndStatusIn(String traderId, String symbol,
                                                               Collection<OrderStatus> statuses);
}
