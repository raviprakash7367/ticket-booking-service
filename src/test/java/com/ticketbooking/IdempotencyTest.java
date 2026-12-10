package com.ticketbooking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.domain.BookingStatus;
import com.ticketbooking.repository.BookingRepository;
import com.ticketbooking.service.SeatHoldService;
import com.ticketbooking.web.dto.CreateBookingRequest;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@AutoConfigureMockMvc
class IdempotencyTest extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    SeatHoldService holdService;
    @Autowired
    BookingRepository bookingRepository;

    @Test
    void retryWithSameKeyReturnsSameBooking() throws Exception {
        var event = newEvent(1, 1);
        var seat = firstSeat(event.id());
        var hold = holdService.holdSeat(event.id(), seat.getId(), "alice");
        String body = json.writeValueAsString(new CreateBookingRequest(event.id(), seat.getId(), "alice", hold.holdToken()));
        String key = UUID.randomUUID().toString();

        MvcResult first = mvc.perform(post("/api/v1/bookings").header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "false"))
                .andReturn();
        String bookingId = json.readTree(first.getResponse().getContentAsString()).get("id").asText();

        // client retries (e.g. it timed out) -> same booking, no new row
        mvc.perform(post("/api/v1/bookings").header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(bookingId));

        assertThat(bookingRepository.countBySeatIdAndStatus(seat.getId(), BookingStatus.CONFIRMED)).isEqualTo(1);
    }

    @Test
    void sameKeyWithDifferentBodyIsRejected() throws Exception {
        var event = newEvent(1, 2);
        var seats = seatRepository.findByEventIdOrderByRowLabelAscSeatNumberAsc(event.id());
        var hold = holdService.holdSeat(event.id(), seats.get(0).getId(), "alice");
        String key = UUID.randomUUID().toString();

        mvc.perform(post("/api/v1/bookings").header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new CreateBookingRequest(event.id(), seats.get(0).getId(), "alice", hold.holdToken()))))
                .andExpect(status().isCreated());

        mvc.perform(post("/api/v1/bookings").header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new CreateBookingRequest(event.id(), seats.get(1).getId(), "alice", null))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void missingKeyIsRejected() throws Exception {
        mvc.perform(post("/api/v1/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new CreateBookingRequest(1L, 1L, "alice", null))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_MISSING"));
    }

    @Test
    void concurrentRetriesWithSameKeyCreateExactlyOneBooking() throws Exception {
        var event = newEvent(1, 1);
        var seat = firstSeat(event.id());
        var hold = holdService.holdSeat(event.id(), seat.getId(), "alice");
        String body = json.writeValueAsString(new CreateBookingRequest(event.id(), seat.getId(), "alice", hold.holdToken()));
        String key = UUID.randomUUID().toString();
        int threads = 20;
        CountDownLatch start = new CountDownLatch(1);

        Set<String> ids = new HashSet<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<MvcResult>> futures = IntStream.range(0, threads).mapToObj(i -> pool.submit(() -> {
                start.await();
                return mvc.perform(post("/api/v1/bookings").header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
            })).toList();
            start.countDown();
            for (Future<MvcResult> f : futures) {
                MvcResult r = f.get();
                assertThat(r.getResponse().getStatus()).isEqualTo(201);
                ids.add(json.readTree(r.getResponse().getContentAsString()).get("id").asText());
            }
        }
        assertThat(ids).hasSize(1);
        assertThat(bookingRepository.countBySeatIdAndStatus(seat.getId(), BookingStatus.CONFIRMED)).isEqualTo(1);
    }
}
