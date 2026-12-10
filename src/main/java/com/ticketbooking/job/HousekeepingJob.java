package com.ticketbooking.job;

import com.ticketbooking.config.BookingProperties;
import com.ticketbooking.repository.IdempotencyRecordRepository;
import com.ticketbooking.repository.OutboxEventRepository;
import com.ticketbooking.repository.SeatRepository;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Periodic cleanup. Not needed for correctness (expired holds are already ignored),
 * it only keeps the tables small.
 */
@Component
public class HousekeepingJob {

    private static final Logger log = LoggerFactory.getLogger(HousekeepingJob.class);

    private final SeatRepository seatRepository;
    private final IdempotencyRecordRepository idempotencyRepository;
    private final OutboxEventRepository outboxRepository;
    private final BookingProperties properties;
    private final TransactionTemplate tx;
    private final Clock clock;

    public HousekeepingJob(SeatRepository seatRepository, IdempotencyRecordRepository idempotencyRepository,
                           OutboxEventRepository outboxRepository, BookingProperties properties,
                           TransactionTemplate tx, Clock clock) {
        this.seatRepository = seatRepository;
        this.idempotencyRepository = idempotencyRepository;
        this.outboxRepository = outboxRepository;
        this.properties = properties;
        this.tx = tx;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${booking.housekeeping.interval:30s}", initialDelayString = "10s")
    public void run() {
        try {
            Instant now = clock.instant();
            var hk = properties.getHousekeeping();
            int holds = tx.execute(s -> seatRepository.clearExpiredHolds(now));
            int keys = tx.execute(s -> idempotencyRepository.deleteOlderThan(now.minus(hk.getIdempotencyRetention())));
            int events = tx.execute(s -> outboxRepository.deleteProcessedBefore(now.minus(hk.getOutboxRetention())));
            if (holds + keys + events > 0) {
                log.info("Housekeeping: cleared {} expired holds, {} idempotency records, {} outbox events",
                        holds, keys, events);
            }
        } catch (Exception e) {
            log.warn("Housekeeping failed: {}", e.getMessage());
        }
    }
}
