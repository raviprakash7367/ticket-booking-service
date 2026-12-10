package com.ticketbooking.web.dto;

import com.ticketbooking.domain.Notification;
import java.time.Instant;
import java.util.UUID;

public record NotificationResponse(UUID id, String userId, String type, String message, Instant createdAt) {

    public static NotificationResponse from(Notification n) {
        return new NotificationResponse(n.getId(), n.getUserId(), n.getType(), n.getMessage(), n.getCreatedAt());
    }
}
