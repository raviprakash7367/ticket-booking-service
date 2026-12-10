package com.ticketbooking.config;

import com.ticketbooking.domain.LockingStrategy;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * All tunables of the booking engine, bound from the {@code booking.*} keys in application.yml.
 * Mutable on purpose so tests can switch strategy at runtime.
 */
@ConfigurationProperties(prefix = "booking")
public class BookingProperties {

    /** How long a seat hold lasts before it is released automatically. */
    private Duration holdTtl = Duration.ofMinutes(5);

    /** Database locking used when confirming a booking. */
    private LockingStrategy lockingStrategy = LockingStrategy.PESSIMISTIC;

    /** When true a booking can only be confirmed with a valid, unexpired hold token. */
    private boolean requireHold = true;

    /** Retries after an optimistic-lock conflict before giving up. */
    private int optimisticMaxRetries = 3;

    /** Insert a demo event on start-up when the database is empty. */
    private boolean seedDemoData = true;

    private final Outbox outbox = new Outbox();
    private final Housekeeping housekeeping = new Housekeeping();

    public static class Outbox {
        private Duration pollInterval = Duration.ofSeconds(1);
        private int batchSize = 100;
        private int maxAttempts = 10;

        public Duration getPollInterval() { return pollInterval; }
        public void setPollInterval(Duration pollInterval) { this.pollInterval = pollInterval; }
        public int getBatchSize() { return batchSize; }
        public void setBatchSize(int batchSize) { this.batchSize = batchSize; }
        public int getMaxAttempts() { return maxAttempts; }
        public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }
    }

    public static class Housekeeping {
        private Duration interval = Duration.ofSeconds(30);
        private Duration idempotencyRetention = Duration.ofHours(24);
        private Duration outboxRetention = Duration.ofDays(7);

        public Duration getInterval() { return interval; }
        public void setInterval(Duration interval) { this.interval = interval; }
        public Duration getIdempotencyRetention() { return idempotencyRetention; }
        public void setIdempotencyRetention(Duration d) { this.idempotencyRetention = d; }
        public Duration getOutboxRetention() { return outboxRetention; }
        public void setOutboxRetention(Duration d) { this.outboxRetention = d; }
    }

    public Duration getHoldTtl() { return holdTtl; }
    public void setHoldTtl(Duration holdTtl) { this.holdTtl = holdTtl; }
    public LockingStrategy getLockingStrategy() { return lockingStrategy; }
    public void setLockingStrategy(LockingStrategy lockingStrategy) { this.lockingStrategy = lockingStrategy; }
    public boolean isRequireHold() { return requireHold; }
    public void setRequireHold(boolean requireHold) { this.requireHold = requireHold; }
    public int getOptimisticMaxRetries() { return optimisticMaxRetries; }
    public void setOptimisticMaxRetries(int n) { this.optimisticMaxRetries = n; }
    public boolean isSeedDemoData() { return seedDemoData; }
    public void setSeedDemoData(boolean seedDemoData) { this.seedDemoData = seedDemoData; }
    public Outbox getOutbox() { return outbox; }
    public Housekeeping getHousekeeping() { return housekeeping; }
}
