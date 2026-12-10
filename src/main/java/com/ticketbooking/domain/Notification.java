package com.ticketbooking.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "notifications")
public class Notification extends AssignedIdEntity<UUID> {

    @Id
    private UUID id;

    @Column(name = "outbox_event_id", nullable = false)
    private UUID outboxEventId;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(nullable = false)
    private String type;

    @Column(nullable = false)
    private String message;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Notification() {
    }

    public Notification(UUID outboxEventId, String userId, String type, String message, Instant now) {
        this.id = UUID.randomUUID();
        this.outboxEventId = outboxEventId;
        this.userId = userId;
        this.type = type;
        this.message = message;
        this.createdAt = now;
    }

    @Override
    public UUID getId() { return id; }
    public UUID getOutboxEventId() { return outboxEventId; }
    public String getUserId() { return userId; }
    public String getType() { return type; }
    public String getMessage() { return message; }
    public Instant getCreatedAt() { return createdAt; }
}
