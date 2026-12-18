package com.stocks.order.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;

interface HoldIntentRepository extends JpaRepository<HoldIntent, Long> {

    /** 1 = the order may be saved. 0 = the sweeper got there first and is releasing the hold. */
    @Modifying
    @Query("delete from HoldIntent h where h.orderId = :orderId and h.sweeping = false")
    int complete(long orderId);

    @Modifying
    @Query("update HoldIntent h set h.sweeping = true where h.orderId = :orderId")
    int claimForSweep(long orderId);

    @Modifying
    @Query("delete from HoldIntent h where h.orderId = :orderId")
    int remove(long orderId);

    @Query("select h.orderId from HoldIntent h where h.createdAt < :before order by h.createdAt limit 100")
    List<Long> findAbandoned(Instant before);
}
