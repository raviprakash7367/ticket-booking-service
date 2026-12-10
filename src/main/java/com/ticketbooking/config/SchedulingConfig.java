package com.ticketbooking.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Background jobs (outbox dispatcher, housekeeping). Disabled in tests, which trigger them explicitly. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "booking.scheduling-enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
