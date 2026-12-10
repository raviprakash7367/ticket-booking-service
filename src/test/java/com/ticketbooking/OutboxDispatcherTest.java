package com.ticketbooking;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.job.OutboxDispatcher;
import com.ticketbooking.repository.OutboxEventRepository;
import com.ticketbooking.service.BookingService;
import com.ticketbooking.service.NotificationService;
import com.ticketbooking.service.SeatHoldService;
import com.ticketbooking.web.dto.CreateBookingRequest;
import com.ticketbooking.web.dto.NotificationResponse;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class OutboxDispatcherTest extends IntegrationTestBase {

    @Autowired
    SeatHoldService holdService;
    @Autowired
    BookingService bookingService;
    @Autowired
    OutboxDispatcher dispatcher;
    @Autowired
    OutboxEventRepository outboxRepository;
    @Autowired
    NotificationService notificationService;
    @Autowired
    TransactionTemplate tx;

    @Test
    void bookingWritesOutboxEventThatBecomesExactlyOneNotification() throws Exception {
        var event = newEvent(1, 1);
        var seat = firstSeat(event.id());
        String user = "outbox-user-" + UUID.randomUUID();
        var hold = holdService.holdSeat(event.id(), seat.getId(), user);
        var booking = bookingService.createBooking(UUID.randomUUID().toString(),
                new CreateBookingRequest(event.id(), seat.getId(), user, hold.holdToken())).booking();

        // the event was committed together with the booking
        var events = outboxRepository.findByAggregateIdOrderByCreatedAt(booking.id().toString());
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getEventType()).isEqualTo("BookingConfirmed");
        assertThat(events.get(0).getProcessedAt()).isNull();

        dispatcher.dispatchBatch();

        List<NotificationResponse> notifications = notificationService.forUser(user);
        assertThat(notifications).hasSize(1);
        assertThat(notifications.get(0).message()).contains("confirmed").contains("A1");
        assertThat(outboxRepository.findById(events.get(0).getId()).orElseThrow().getProcessedAt()).isNotNull();

        // re-delivery of the same event (at-least-once) must not notify twice
        Boolean handledAgain = tx.execute(s -> {
            try {
                return notificationService.handle(outboxRepository.findById(events.get(0).getId()).orElseThrow());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(handledAgain).isFalse();
        dispatcher.dispatchBatch();
        assertThat(notificationService.forUser(user)).hasSize(1);
    }

    @Test
    void cancellationAlsoProducesNotification() {
        properties.setRequireHold(false);
        var event = newEvent(1, 1);
        var seat = firstSeat(event.id());
        String user = "cancel-user-" + UUID.randomUUID();
        var booking = bookingService.createBooking(UUID.randomUUID().toString(),
                new CreateBookingRequest(event.id(), seat.getId(), user, null)).booking();
        bookingService.cancelBooking(booking.id(), user);

        dispatcher.dispatchBatch();

        assertThat(notificationService.forUser(user)).extracting(NotificationResponse::type)
                .containsExactlyInAnyOrder("BookingConfirmed", "BookingCancelled");
    }
}
