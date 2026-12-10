package com.ticketbooking;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.service.RequestHasher;
import com.ticketbooking.web.dto.CreateBookingRequest;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RequestHasherTest {

    @Test
    void sameRequestSameHashDifferentRequestDifferentHash() {
        UUID token = UUID.randomUUID();
        var a = new CreateBookingRequest(1L, 2L, "alice", token);
        var b = new CreateBookingRequest(1L, 2L, "alice", token);
        var c = new CreateBookingRequest(1L, 3L, "alice", token);
        assertThat(RequestHasher.hash(a)).isEqualTo(RequestHasher.hash(b)).hasSize(64);
        assertThat(RequestHasher.hash(a)).isNotEqualTo(RequestHasher.hash(c));
    }
}
