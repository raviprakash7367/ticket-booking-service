package com.ticketbooking.service;

import com.ticketbooking.config.BookingProperties;
import com.ticketbooking.domain.Seat;
import com.ticketbooking.domain.SeatStatus;
import com.ticketbooking.exception.ApiException;
import com.ticketbooking.exception.ErrorCodes;
import com.ticketbooking.repository.SeatRepository;
import com.ticketbooking.web.dto.HoldResponse;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Temporary seat holds with a TTL.
 * A hold is stored on the seat row (held_by, hold_token, hold_expires_at). It is valid only while
 * hold_expires_at is in the future, so an unconfirmed hold is released automatically when it
 * expires - no background job is needed for correctness.
 */
@Service
public class SeatHoldService {

    private final SeatRepository seatRepository;
    private final BookingProperties properties;
    private final Clock clock;
    private final Counter holdSuccess;
    private final Counter holdConflict;

    public SeatHoldService(SeatRepository seatRepository, BookingProperties properties, Clock clock,
                           MeterRegistry meterRegistry) {
        this.seatRepository = seatRepository;
        this.properties = properties;
        this.clock = clock;
        this.holdSuccess = meterRegistry.counter("booking.seat.holds", "result", "success");
        this.holdConflict = meterRegistry.counter("booking.seat.holds", "result", "conflict");
    }

    @Transactional
    public HoldResponse holdSeat(Long eventId, Long seatId, String userId) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(properties.getHoldTtl());
        UUID token = UUID.randomUUID();

        int updated = seatRepository.tryHold(eventId, seatId, userId, token, expiresAt, now);
        if (updated == 1) {
            holdSuccess.increment();
            return new HoldResponse(eventId, seatId, userId, token, expiresAt);
        }

        holdConflict.increment();
        Seat seat = seatRepository.findById(seatId)
                .filter(s -> s.getEventId().equals(eventId))
                .orElseThrow(() -> ApiException.notFound(ErrorCodes.SEAT_NOT_FOUND,
                        "Seat " + seatId + " not found for event " + eventId));
        if (seat.getStatus() == SeatStatus.BOOKED) {
            throw ApiException.conflict(ErrorCodes.SEAT_ALREADY_BOOKED, "Seat " + seat.label() + " is already booked");
        }
        throw ApiException.conflict(ErrorCodes.SEAT_UNAVAILABLE,
                "Seat " + seat.label() + " is currently held by another user");
    }

    @Transactional
    public void releaseHold(Long eventId, Long seatId, UUID holdToken) {
        int updated = seatRepository.releaseHold(eventId, seatId, holdToken, clock.instant());
        if (updated == 0) {
            throw ApiException.notFound(ErrorCodes.HOLD_NOT_FOUND, "No hold with this token on seat " + seatId);
        }
    }
}
