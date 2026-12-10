package com.ticketbooking.domain;

/** Persistent status of a seat. "HELD" is derived from the hold columns, see {@link Seat#displayStatus}. */
public enum SeatStatus {
    AVAILABLE,
    BOOKED
}
