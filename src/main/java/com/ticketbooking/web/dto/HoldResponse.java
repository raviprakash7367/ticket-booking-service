package com.ticketbooking.web.dto;

import java.time.Instant;
import java.util.UUID;

public record HoldResponse(Long eventId, Long seatId, String userId, UUID holdToken, Instant expiresAt) {
}
