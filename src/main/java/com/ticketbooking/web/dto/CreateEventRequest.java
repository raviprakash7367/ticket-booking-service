package com.ticketbooking.web.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;

/** Creates an event with a rectangular seat map: rows A..Z x seatsPerRow. */
public record CreateEventRequest(
        @NotBlank @Size(max = 200) String name,
        @NotBlank @Size(max = 200) String venue,
        @NotNull Instant startsAt,
        @Min(1) @Max(26) int rows,
        @Min(1) @Max(1000) int seatsPerRow,
        @NotNull @DecimalMin("0.00") BigDecimal price) {
}
