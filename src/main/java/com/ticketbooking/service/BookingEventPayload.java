package com.ticketbooking.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** JSON payload stored in the outbox for BookingConfirmed / BookingCancelled events. */
public record BookingEventPayload(String eventType, UUID bookingId, Long eventId, Long seatId,
                                  String seatLabel, String userId, BigDecimal amount, Instant occurredAt) {

    public static final String BOOKING_CONFIRMED = "BookingConfirmed";
    public static final String BOOKING_CANCELLED = "BookingCancelled";
}
