package com.ticketbooking.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "bookings")
public class Booking extends AssignedIdEntity<UUID> {

    @Id
    private UUID id;

    @Column(name = "event_id", nullable = false)
    private Long eventId;

    @Column(name = "seat_id", nullable = false)
    private Long seatId;

    /** Equals seatId while CONFIRMED, null once cancelled. Unique in the DB. */
    @Column(name = "active_seat_id")
    private Long activeSeatId;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private BookingStatus status;

    @Column(nullable = false)
    private BigDecimal amount;

    @Column(name = "idempotency_key", nullable = false)
    private String idempotencyKey;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    protected Booking() {
    }

    public static Booking confirm(Seat seat, String userId, String idempotencyKey, Instant now) {
        Booking b = new Booking();
        b.id = UUID.randomUUID();
        b.eventId = seat.getEventId();
        b.seatId = seat.getId();
        b.activeSeatId = seat.getId();
        b.userId = userId;
        b.status = BookingStatus.CONFIRMED;
        b.amount = seat.getPrice();
        b.idempotencyKey = idempotencyKey;
        b.createdAt = now;
        return b;
    }

    public void cancel(Instant now) {
        this.status = BookingStatus.CANCELLED;
        this.activeSeatId = null;
        this.cancelledAt = now;
    }

    @Override
    public UUID getId() { return id; }
    public Long getEventId() { return eventId; }
    public Long getSeatId() { return seatId; }
    public String getUserId() { return userId; }
    public BookingStatus getStatus() { return status; }
    public BigDecimal getAmount() { return amount; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getCancelledAt() { return cancelledAt; }
}
