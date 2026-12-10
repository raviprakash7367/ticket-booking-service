package com.ticketbooking.exception;

public final class ErrorCodes {
    public static final String EVENT_NOT_FOUND = "EVENT_NOT_FOUND";
    public static final String SEAT_NOT_FOUND = "SEAT_NOT_FOUND";
    public static final String BOOKING_NOT_FOUND = "BOOKING_NOT_FOUND";
    public static final String SEAT_UNAVAILABLE = "SEAT_UNAVAILABLE";
    public static final String SEAT_ALREADY_BOOKED = "SEAT_ALREADY_BOOKED";
    public static final String HOLD_INVALID = "HOLD_INVALID";
    public static final String HOLD_NOT_FOUND = "HOLD_NOT_FOUND";
    public static final String BOOKING_ALREADY_CANCELLED = "BOOKING_ALREADY_CANCELLED";
    public static final String FORBIDDEN = "FORBIDDEN";
    public static final String IDEMPOTENCY_KEY_REUSED = "IDEMPOTENCY_KEY_REUSED";
    public static final String IDEMPOTENCY_KEY_MISSING = "IDEMPOTENCY_KEY_MISSING";
    public static final String REQUEST_IN_PROGRESS = "REQUEST_IN_PROGRESS";
    public static final String VALIDATION_FAILED = "VALIDATION_FAILED";

    private ErrorCodes() {
    }
}
