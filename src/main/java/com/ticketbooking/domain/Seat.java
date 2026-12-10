package com.ticketbooking.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "seats")
public class Seat {

    @Id
    private Long id;

    @Column(name = "event_id", nullable = false)
    private Long eventId;

    @Column(name = "row_label", nullable = false)
    private String rowLabel;

    @Column(name = "seat_number", nullable = false)
    private int seatNumber;

    @Column(nullable = false)
    private BigDecimal price;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SeatStatus status;

    @Column(name = "held_by")
    private String heldBy;

    @Column(name = "hold_token")
    private UUID holdToken;

    @Column(name = "hold_expires_at")
    private Instant holdExpiresAt;

    /** Used by the OPTIMISTIC locking strategy. */
    @Version
    private long version;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Seat() {
    }

    public boolean isHeldAt(Instant now) {
        return holdExpiresAt != null && holdExpiresAt.isAfter(now);
    }

    public boolean isHeldBy(String userId, UUID token, Instant now) {
        return isHeldAt(now) && userId.equals(heldBy) && token != null && token.equals(holdToken);
    }

    /** AVAILABLE, HELD or BOOKED as seen by clients. */
    public String displayStatus(Instant now) {
        if (status == SeatStatus.BOOKED) {
            return "BOOKED";
        }
        return isHeldAt(now) ? "HELD" : "AVAILABLE";
    }

    public void markBooked(Instant now) {
        this.status = SeatStatus.BOOKED;
        clearHold();
        this.updatedAt = now;
    }

    public void markAvailable(Instant now) {
        this.status = SeatStatus.AVAILABLE;
        clearHold();
        this.updatedAt = now;
    }

    private void clearHold() {
        this.heldBy = null;
        this.holdToken = null;
        this.holdExpiresAt = null;
    }

    public String label() {
        return rowLabel + seatNumber;
    }

    public Long getId() { return id; }
    public Long getEventId() { return eventId; }
    public String getRowLabel() { return rowLabel; }
    public int getSeatNumber() { return seatNumber; }
    public BigDecimal getPrice() { return price; }
    public SeatStatus getStatus() { return status; }
    public String getHeldBy() { return heldBy; }
    public UUID getHoldToken() { return holdToken; }
    public Instant getHoldExpiresAt() { return holdExpiresAt; }
    public long getVersion() { return version; }
}
