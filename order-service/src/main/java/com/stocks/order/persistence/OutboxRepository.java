package com.stocks.order.persistence;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

interface OutboxRepository extends JpaRepository<OutboxMessage, Long> {

    /**
     * A "derived query": Spring parses the METHOD NAME into SQL:
     *   SELECT * FROM outbox WHERE published_at IS NULL ORDER BY id ASC LIMIT ?
     */
    List<OutboxMessage> findByPublishedAtIsNullOrderByIdAsc(Limit limit);

    /** One UPDATE for the whole batch, instead of loading and saving every entity. */
    @Transactional
    @Modifying
    @Query("update OutboxMessage m set m.publishedAt = :at where m.id in :ids")
    void markPublished(List<Long> ids, Instant at);
}
