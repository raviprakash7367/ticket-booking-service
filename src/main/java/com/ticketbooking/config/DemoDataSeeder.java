package com.ticketbooking.config;

import com.ticketbooking.repository.EventRepository;
import com.ticketbooking.service.EventService;
import com.ticketbooking.web.dto.CreateEventRequest;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Creates one demo event (10 rows x 20 seats) on an empty database so the API is usable immediately. */
@Component
@ConditionalOnProperty(prefix = "booking", name = "seed-demo-data", havingValue = "true", matchIfMissing = true)
public class DemoDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

    private final EventRepository eventRepository;
    private final EventService eventService;
    private final Clock clock;

    public DemoDataSeeder(EventRepository eventRepository, EventService eventService, Clock clock) {
        this.eventRepository = eventRepository;
        this.eventService = eventService;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (eventRepository.count() > 0) {
            return;
        }
        var event = eventService.createEvent(new CreateEventRequest("Demo Concert", "City Arena",
                clock.instant().plus(Duration.ofDays(30)), 10, 20, new BigDecimal("49.99")));
        log.info("Seeded demo event id={} with {} seats", event.id(), event.totalSeats());
    }
}
