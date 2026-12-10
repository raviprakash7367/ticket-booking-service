package com.ticketbooking.exception;

/** Internal signal: another request already inserted this idempotency key. */
public class DuplicateIdempotencyKeyException extends RuntimeException {

    public DuplicateIdempotencyKeyException(String key, Throwable cause) {
        super("Idempotency key already used: " + key, cause);
    }
}
