package com.ticketbooking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketbooking.exception.ApiException;
import com.ticketbooking.exception.ErrorCodes;
import com.ticketbooking.service.BookingService;
import com.ticketbooking.service.SeatHoldService;
import com.ticketbooking.web.dto.CreateBookingRequest;
import com.ticketbooking.web.dto.HoldResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class SeatHoldTest extends IntegrationTestBase {

    @Autowired
    SeatHoldService holdService;
    @Autowired
    BookingService bookingService;

    @Test
    void onlyOneOfManyConcurrentHoldsWins() throws Exception {
        var event = newEvent(1, 1);
        var seat = firstSeat(event.id());
        int threads = 64;
        AtomicInteger won = new AtomicInteger();
        AtomicInteger lost = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                String user = "user-" + i;
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        holdService.holdSeat(event.id(), seat.getId(), user);
                        won.incrementAndGet();
                    } catch (ApiException e) {
                        assertThat(e.getCode()).isEqualTo(ErrorCodes.SEAT_UNAVAILABLE);
                        lost.incrementAndGet();
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        }
        assertThat(won.get()).isEqualTo(1);
        assertThat(lost.get()).isEqualTo(threads - 1);
    }

    @Test
    void holderCanBookOthersCannot() {
        var event = newEvent(1, 2);
        var seat = firstSeat(event.id());
        HoldResponse hold = holdService.holdSeat(event.id(), seat.getId(), "alice");

        // bob has no hold
        assertThatThrownBy(() -> bookingService.createBooking(UUID.randomUUID().toString(),
                new CreateBookingRequest(event.id(), seat.getId(), "bob", null)))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCodes.HOLD_INVALID);
        // bob steals alice's token -> still rejected, the token is bound to alice
        assertThatThrownBy(() -> bookingService.createBooking(UUID.randomUUID().toString(),
                new CreateBookingRequest(event.id(), seat.getId(), "bob", hold.holdToken())))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCodes.HOLD_INVALID);

        var result = bookingService.createBooking(UUID.randomUUID().toString(),
                new CreateBookingRequest(event.id(), seat.getId(), "alice", hold.holdToken()));
        assertThat(result.booking().status()).isEqualTo("CONFIRMED");

        // a booked seat cannot be held any more
        assertThatThrownBy(() -> holdService.holdSeat(event.id(), seat.getId(), "carol"))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCodes.SEAT_ALREADY_BOOKED);
    }

    @Test
    void expiredHoldIsReleasedAutomatically() {
        properties.setHoldTtl(Duration.ofMinutes(5));
        var event = newEvent(1, 1);
        var seat = firstSeat(event.id());
        HoldResponse aliceHold = holdService.holdSeat(event.id(), seat.getId(), "alice");

        assertThatThrownBy(() -> holdService.holdSeat(event.id(), seat.getId(), "bob"))
                .isInstanceOf(ApiException.class);

        clock.advance(Duration.ofMinutes(6)); // alice never confirmed

        HoldResponse bobHold = holdService.holdSeat(event.id(), seat.getId(), "bob");
        assertThat(bobHold.holdToken()).isNotEqualTo(aliceHold.holdToken());

        // alice's stale token is useless now
        assertThatThrownBy(() -> bookingService.createBooking(UUID.randomUUID().toString(),
                new CreateBookingRequest(event.id(), seat.getId(), "alice", aliceHold.holdToken())))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCodes.HOLD_INVALID);
        assertThat(bookingService.createBooking(UUID.randomUUID().toString(),
                new CreateBookingRequest(event.id(), seat.getId(), "bob", bobHold.holdToken())).booking())
                .isNotNull();
    }

    @Test
    void ownerCanReleaseHoldEarly() {
        var event = newEvent(1, 1);
        var seat = firstSeat(event.id());
        HoldResponse hold = holdService.holdSeat(event.id(), seat.getId(), "alice");

        assertThatThrownBy(() -> holdService.releaseHold(event.id(), seat.getId(), UUID.randomUUID()))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCodes.HOLD_NOT_FOUND);

        holdService.releaseHold(event.id(), seat.getId(), hold.holdToken());
        assertThat(holdService.holdSeat(event.id(), seat.getId(), "bob")).isNotNull();
    }
}
