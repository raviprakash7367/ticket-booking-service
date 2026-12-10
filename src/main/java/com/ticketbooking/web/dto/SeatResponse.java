package com.ticketbooking.web.dto;

import com.ticketbooking.domain.Seat;
import java.math.BigDecimal;
import java.time.Instant;

public record SeatResponse(Long id, Long eventId, String label, String row, int number,
                           BigDecimal price, String status, Instant holdExpiresAt) {

    public static SeatResponse from(Seat s, Instant now) {
        String status = s.displayStatus(now);
        return new SeatResponse(s.getId(), s.getEventId(), s.label(), s.getRowLabel(), s.getSeatNumber(),
                s.getPrice(), status, "HELD".equals(status) ? s.getHoldExpiresAt() : null);
    }
}
