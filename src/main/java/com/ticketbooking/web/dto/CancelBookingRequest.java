package com.ticketbooking.web.dto;

import jakarta.validation.constraints.NotBlank;

public record CancelBookingRequest(@NotBlank String userId) {
}
