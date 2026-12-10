package com.ticketbooking.job;

import com.ticketbooking.config.BookingProperties;
import com.ticketbooking.domain.OutboxEvent;
import com.ticketbooking.repository.OutboxEventRepository;
import com.ticketbooking.service.NotificationService;
import java.time.Clock;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Polls the transactional outbox and delivers pending events to the {@link NotificationService}.
 * <p>
 * Batches are claimed with {@code FOR UPDATE SKIP LOCKED}, so any number of application instances
 * can run this job in parallel without double-processing. Delivery is at-least-once; the consumer
 * is idempotent, which makes the end result exactly-once.
 */
@Component
public class OutboxDispatcher {

    private static final Logger log = LoggerFactory.getLogger(OutboxDispatcher.class);

    private final OutboxEventRepository outboxRepository;
    private final NotificationService notificationService;
    private final BookingProperties properties;
    private final TransactionTemplate tx;
    private final Clock clock;

    public OutboxDispatcher(OutboxEventRepository outboxRepository, NotificationService notificationService,
                            BookingProperties properties, TransactionTemplate tx, Clock clock) {
        this.outboxRepository = outboxRepository;
        this.notificationService = notificationService;
        this.properties = properties;
        this.tx = tx;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${booking.outbox.poll-interval:1s}", initialDelayString = "2s")
    public void poll() {
        try {
            int processed;
            do {
                processed = dispatchBatch();
            } while (processed == properties.getOutbox().getBatchSize());
        } catch (Exception e) {
            log.warn("Outbox dispatch failed, will retry: {}", e.getMessage());
        }
    }

    /** Processes one batch in one transaction. Returns how many events were claimed. */
    public int dispatchBatch() {
        Integer claimed = tx.execute(status -> {
            List<OutboxEvent> batch = outboxRepository.claimPending(
                    properties.getOutbox().getMaxAttempts(), Limit.of(properties.getOutbox().getBatchSize()));
            for (OutboxEvent event : batch) {
                try {
                    notificationService.handle(event);
                    event.markProcessed(clock.instant());
                } catch (Exception e) {
                    event.recordFailedAttempt();
                    log.warn("Outbox event {} failed (attempt {}): {}", event.getId(), event.getAttempts(), e.getMessage());
                }
            }
            return batch.size();
        });
        return claimed == null ? 0 : claimed;
    }
}
