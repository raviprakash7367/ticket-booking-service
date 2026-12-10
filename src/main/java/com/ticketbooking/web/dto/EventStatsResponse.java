package com.ticketbooking.web.dto;

/** Consistency report. doubleBookedSeats must always be 0. */
public record EventStatsResponse(Long eventId, long totalSeats, long availableSeats, long heldSeats,
                                 long bookedSeats, long confirmedBookings, long doubleBookedSeats) {
}
