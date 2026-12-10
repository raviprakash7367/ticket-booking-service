package com.ticketbooking.web.dto;

import com.ticketbooking.domain.Booking;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record BookingResponse(UUID id, Long eventId, Long seatId, String userId, String status,
                              BigDecimal amount, Instant createdAt, Instant cancelledAt) {

    public static BookingResponse from(Booking b) {
        return new BookingResponse(b.getId(), b.getEventId(), b.getSeatId(), b.getUserId(),
                b.getStatus().name(), b.getAmount(), b.getCreatedAt(), b.getCancelledAt());
    }
}
