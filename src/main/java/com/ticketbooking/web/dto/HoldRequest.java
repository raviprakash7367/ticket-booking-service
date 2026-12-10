package com.ticketbooking.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record HoldRequest(@NotBlank @Size(max = 100) String userId) {
}
