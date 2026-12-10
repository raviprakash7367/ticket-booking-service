package com.ticketbooking;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.domain.BookingStatus;
import com.ticketbooking.domain.LockingStrategy;
import com.ticketbooking.domain.SeatStatus;
import com.ticketbooking.exception.ApiException;
import com.ticketbooking.repository.BookingRepository;
import com.ticketbooking.service.BookingService;
import com.ticketbooking.web.dto.CreateBookingRequest;
import com.ticketbooking.web.dto.EventStatsResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The core guarantee: many users confirming the SAME seat at the SAME time -> exactly one booking.
 * Holds are switched off here so every thread really reaches the database locking code.
 */
class ConcurrentBookingTest extends IntegrationTestBase {

    private static final int THREADS = 64;

    @Autowired
    BookingService bookingService;
    @Autowired
    BookingRepository bookingRepository;

    @ParameterizedTest(name = "{0} locking")
    @EnumSource(LockingStrategy.class)
    void onlyOneOfManyConcurrentConfirmationsWins(LockingStrategy strategy) throws Exception {
        properties.setLockingStrategy(strategy);
        properties.setRequireHold(false);
        var event = newEvent(1, 5);
        var seat = firstSeat(event.id());

        AtomicInteger success = new AtomicInteger();
        AtomicInteger conflict = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<Void>> tasks = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            String userId = "user-" + i;
            tasks.add(() -> {
                start.await();
                try {
                    bookingService.createBooking(UUID.randomUUID().toString(),
                            new CreateBookingRequest(event.id(), seat.getId(), userId, null));
                    success.incrementAndGet();
                } catch (ApiException e) {
                    assertThat(e.getStatus().value()).isEqualTo(409);
                    conflict.incrementAndGet();
                }
                return null;
            });
        }

        try (ExecutorService pool = Executors.newFixedThreadPool(THREADS)) {
            List<Future<Void>> futures = tasks.stream().map(pool::submit).toList();
            start.countDown();
            for (Future<Void> f : futures) {
                f.get();
            }
        }

        assertThat(success.get()).isEqualTo(1);
        assertThat(conflict.get()).isEqualTo(THREADS - 1);
        assertThat(bookingRepository.countBySeatIdAndStatus(seat.getId(), BookingStatus.CONFIRMED)).isEqualTo(1);
        assertThat(seatRepository.findById(seat.getId()).orElseThrow().getStatus()).isEqualTo(SeatStatus.BOOKED);

        EventStatsResponse stats = eventService.getStats(event.id());
        assertThat(stats.doubleBookedSeats()).isZero();
        assertThat(stats.confirmedBookings()).isEqualTo(1);
        assertThat(stats.bookedSeats()).isEqualTo(1);
    }

    @ParameterizedTest(name = "{0} locking")
    @EnumSource(LockingStrategy.class)
    void manyUsersOnManySeatsAllSucceedWithoutDoubleBooking(LockingStrategy strategy) throws Exception {
        properties.setLockingStrategy(strategy);
        properties.setRequireHold(false);
        var event = newEvent(2, 10); // 20 seats
        var seats = seatRepository.findByEventIdOrderByRowLabelAscSeatNumberAsc(event.id());

        // 4 users compete for every seat -> exactly 20 winners
        AtomicInteger success = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(40)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int u = 0; u < 4; u++) {
                for (var seat : seats) {
                    String userId = "u" + u + "-" + seat.getId();
                    futures.add(pool.submit(() -> {
                        start.await();
                        try {
                            bookingService.createBooking(UUID.randomUUID().toString(),
                                    new CreateBookingRequest(event.id(), seat.getId(), userId, null));
                            success.incrementAndGet();
                        } catch (ApiException expected) {
                            // lost the race
                        }
                        return null;
                    }));
                }
            }
            start.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        }

        assertThat(success.get()).isEqualTo(seats.size());
        EventStatsResponse stats = eventService.getStats(event.id());
        assertThat(stats.bookedSeats()).isEqualTo(seats.size());
        assertThat(stats.confirmedBookings()).isEqualTo(seats.size());
        assertThat(stats.doubleBookedSeats()).isZero();
    }
}
