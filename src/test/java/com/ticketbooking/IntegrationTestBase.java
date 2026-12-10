package com.ticketbooking;

import com.ticketbooking.config.BookingProperties;
import com.ticketbooking.domain.LockingStrategy;
import com.ticketbooking.domain.Seat;
import com.ticketbooking.repository.SeatRepository;
import com.ticketbooking.service.EventService;
import com.ticketbooking.web.dto.CreateEventRequest;
import com.ticketbooking.web.dto.EventResponse;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
@Import(IntegrationTestBase.TestClockConfig.class)
public abstract class IntegrationTestBase {

    @TestConfiguration
    static class TestClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock();
        }
    }

    @Autowired
    protected EventService eventService;
    @Autowired
    protected SeatRepository seatRepository;
    @Autowired
    protected BookingProperties properties;
    @Autowired
    protected MutableClock clock;

    @AfterEach
    void restoreDefaults() {
        properties.setLockingStrategy(LockingStrategy.PESSIMISTIC);
        properties.setRequireHold(true);
        properties.setHoldTtl(Duration.ofMinutes(5));
        clock.reset();
    }

    /** Every test gets its own event so tests never interfere with each other. */
    protected EventResponse newEvent(int rows, int seatsPerRow) {
        return eventService.createEvent(new CreateEventRequest("Test Event", "Test Venue",
                Instant.now().plus(Duration.ofDays(7)), rows, seatsPerRow, new BigDecimal("25.00")));
    }

    protected Seat firstSeat(Long eventId) {
        List<Seat> seats = seatRepository.findByEventIdOrderByRowLabelAscSeatNumberAsc(eventId);
        return seats.get(0);
    }
}
