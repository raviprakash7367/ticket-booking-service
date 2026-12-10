package com.ticketbooking.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.domain.Notification;
import com.ticketbooking.domain.OutboxEvent;
import com.ticketbooking.repository.NotificationRepository;
import com.ticketbooking.web.dto.NotificationResponse;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The "consumer" side of the outbox. Turns booking events into user notifications.
 * Idempotent: an event that was already handled (e.g. re-delivered after a crash) is ignored,
 * enforced by the unique outbox_event_id column.
 * In a real deployment this is where an e-mail / SMS / push provider would be called.
 */
@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationRepository repository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public NotificationService(NotificationRepository repository, ObjectMapper objectMapper, Clock clock) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /** Must run inside the dispatcher's transaction. Returns false when the event was a duplicate. */
    public boolean handle(OutboxEvent event) throws IOException {
        if (repository.existsByOutboxEventId(event.getId())) {
            return false;
        }
        BookingEventPayload p = objectMapper.readValue(event.getPayload(), BookingEventPayload.class);
        String message = switch (p.eventType()) {
            case BookingEventPayload.BOOKING_CONFIRMED -> "Your booking %s for seat %s is confirmed. Amount: %s"
                    .formatted(p.bookingId(), p.seatLabel(), p.amount());
            case BookingEventPayload.BOOKING_CANCELLED -> "Your booking %s for seat %s was cancelled."
                    .formatted(p.bookingId(), p.seatLabel());
            default -> "Booking update: " + p.eventType();
        };
        repository.save(new Notification(event.getId(), p.userId(), p.eventType(), message, clock.instant()));
        log.info("[notification] to={} type={} msg=\"{}\"", p.userId(), p.eventType(), message);
        return true;
    }

    @Transactional(readOnly = true)
    public List<NotificationResponse> forUser(String userId) {
        return repository.findByUserIdOrderByCreatedAtDesc(userId).stream().map(NotificationResponse::from).toList();
    }
}
