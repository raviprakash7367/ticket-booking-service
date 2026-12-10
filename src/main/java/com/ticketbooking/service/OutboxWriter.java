package com.ticketbooking.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.domain.Booking;
import com.ticketbooking.domain.OutboxEvent;
import com.ticketbooking.domain.Seat;
import com.ticketbooking.repository.OutboxEventRepository;
import java.time.Instant;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes domain events to the outbox table inside the caller's transaction. */
@Component
public class OutboxWriter {

    private final OutboxEventRepository outboxRepository;
    private final ObjectMapper objectMapper;

    public OutboxWriter(OutboxEventRepository outboxRepository, ObjectMapper objectMapper) {
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void bookingEvent(String eventType, Booking booking, Seat seat, Instant now) {
        BookingEventPayload payload = new BookingEventPayload(eventType, booking.getId(), booking.getEventId(),
                booking.getSeatId(), seat.label(), booking.getUserId(), booking.getAmount(), now);
        try {
            outboxRepository.save(new OutboxEvent("Booking", booking.getId().toString(), eventType,
                    objectMapper.writeValueAsString(payload), now));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialise outbox payload", e);
        }
    }
}
