package com.ticketbooking.domain;

/** How the seat row is protected while a booking is being confirmed. */
public enum LockingStrategy {
    /** {@code SELECT ... FOR UPDATE}: concurrent confirmations queue on the row lock. */
    PESSIMISTIC,
    /** {@code @Version} check on update: losers get a conflict and are retried / rejected. */
    OPTIMISTIC
}
