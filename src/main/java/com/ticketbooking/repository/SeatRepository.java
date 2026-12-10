package com.ticketbooking.repository;

import com.ticketbooking.domain.Seat;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

public interface SeatRepository extends JpaRepository<Seat, Long> {

    List<Seat> findByEventIdOrderByRowLabelAscSeatNumberAsc(Long eventId);

    /** PESSIMISTIC strategy: {@code SELECT ... FOR UPDATE} - other confirmers wait for this row. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "5000"))
    @Query("select s from Seat s where s.id = :id")
    Optional<Seat> findByIdForUpdate(@Param("id") Long id);

    /**
     * Atomically places a hold. A single conditional UPDATE is race-free: the database
     * row lock serialises concurrent attempts and the WHERE clause is re-evaluated for
     * the waiter, so exactly one caller gets {@code 1} back.
     * The same user may refresh their own active hold.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update Seat s
               set s.heldBy = :userId, s.holdToken = :token, s.holdExpiresAt = :expiresAt,
                   s.version = s.version + 1, s.updatedAt = :now
             where s.id = :seatId and s.eventId = :eventId
               and s.status = com.ticketbooking.domain.SeatStatus.AVAILABLE
               and (s.holdExpiresAt is null or s.holdExpiresAt <= :now or s.heldBy = :userId)
            """)
    int tryHold(@Param("eventId") Long eventId, @Param("seatId") Long seatId, @Param("userId") String userId,
                @Param("token") UUID token, @Param("expiresAt") Instant expiresAt, @Param("now") Instant now);

    /** Releases a hold, but only if the caller owns it (token must match). */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update Seat s
               set s.heldBy = null, s.holdToken = null, s.holdExpiresAt = null,
                   s.version = s.version + 1, s.updatedAt = :now
             where s.id = :seatId and s.eventId = :eventId and s.holdToken = :token
               and s.status = com.ticketbooking.domain.SeatStatus.AVAILABLE
            """)
    int releaseHold(@Param("eventId") Long eventId, @Param("seatId") Long seatId,
                    @Param("token") UUID token, @Param("now") Instant now);

    /** Housekeeping: wipe holds that already expired (they are ignored anyway). */
    @Modifying
    @Query("""
            update Seat s
               set s.heldBy = null, s.holdToken = null, s.holdExpiresAt = null,
                   s.version = s.version + 1, s.updatedAt = :now
             where s.holdExpiresAt is not null and s.holdExpiresAt <= :now
            """)
    int clearExpiredHolds(@Param("now") Instant now);

    long countByEventId(Long eventId);

    @Query("select count(s) from Seat s where s.eventId = :eventId and s.status = com.ticketbooking.domain.SeatStatus.BOOKED")
    long countBooked(@Param("eventId") Long eventId);

    @Query("""
            select count(s) from Seat s where s.eventId = :eventId
               and s.status = com.ticketbooking.domain.SeatStatus.AVAILABLE and s.holdExpiresAt > :now
            """)
    long countHeld(@Param("eventId") Long eventId, @Param("now") Instant now);
}
