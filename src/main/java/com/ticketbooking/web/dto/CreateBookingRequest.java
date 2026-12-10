package com.ticketbooking.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/** holdToken is required unless booking.require-hold=false. */
public record CreateBookingRequest(
        @NotNull Long eventId,
        @NotNull Long seatId,
        @NotBlank @Size(max = 100) String userId,
        UUID holdToken) {
}
