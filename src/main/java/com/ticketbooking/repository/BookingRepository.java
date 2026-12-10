package com.ticketbooking.repository;

import com.ticketbooking.domain.Booking;
import com.ticketbooking.domain.BookingStatus;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BookingRepository extends JpaRepository<Booking, UUID> {

    List<Booking> findByUserIdOrderByCreatedAtDesc(String userId);

    long countByEventIdAndStatus(Long eventId, BookingStatus status);

    long countBySeatIdAndStatus(Long seatId, BookingStatus status);

    /** Number of seats that have MORE than one confirmed booking. Must always be 0. */
    @Query(value = """
            select count(*) from (
                select seat_id from bookings
                 where event_id = :eventId and status = 'CONFIRMED'
                 group by seat_id having count(*) > 1
            ) dup
            """, nativeQuery = true)
    long countDoubleBookedSeats(@Param("eventId") Long eventId);
}
