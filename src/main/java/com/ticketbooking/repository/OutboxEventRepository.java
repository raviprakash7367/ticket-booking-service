package com.ticketbooking.repository;

import com.ticketbooking.domain.OutboxEvent;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    /**
     * Claims a batch of pending events with {@code FOR UPDATE SKIP LOCKED}
     * (lock timeout -2 = SKIP LOCKED in Hibernate). Several application
     * instances can poll concurrently without processing the same event twice.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("""
            select o from OutboxEvent o
             where o.processedAt is null and o.attempts < :maxAttempts
             order by o.createdAt
            """)
    List<OutboxEvent> claimPending(@Param("maxAttempts") int maxAttempts, Limit limit);

    long countByProcessedAtIsNull();

    List<OutboxEvent> findByAggregateIdOrderByCreatedAt(String aggregateId);

    @Modifying
    @Query("delete from OutboxEvent o where o.processedAt is not null and o.processedAt < :cutoff")
    int deleteProcessedBefore(@Param("cutoff") Instant cutoff);
}
