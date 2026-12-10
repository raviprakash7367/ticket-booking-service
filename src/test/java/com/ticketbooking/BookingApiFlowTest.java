package com.ticketbooking;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** End-to-end happy path + main error cases through the REST API. */
@AutoConfigureMockMvc
class BookingApiFlowTest extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;

    @Test
    void fullBookingLifecycle() throws Exception {
        // create event
        JsonNode event = read(mvc.perform(post("/api/v1/events").contentType(MediaType.APPLICATION_JSON).content("""
                {"name":"Rock Night","venue":"Hall 1","startsAt":"2030-01-01T20:00:00Z",
                 "rows":2,"seatsPerRow":5,"price":30.00}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalSeats").value(10)).andReturn().getResponse().getContentAsString());
        long eventId = event.get("id").asLong();

        // seat map
        JsonNode seats = read(mvc.perform(get("/api/v1/events/{id}/seats", eventId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(10))
                .andExpect(jsonPath("$[0].status").value("AVAILABLE"))
                .andReturn().getResponse().getContentAsString());
        long seatId = seats.get(0).get("id").asLong();

        // hold
        JsonNode hold = read(mvc.perform(post("/api/v1/events/{e}/seats/{s}/hold", eventId, seatId)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"alice\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        String token = hold.get("holdToken").asText();

        // someone else can't hold it
        mvc.perform(post("/api/v1/events/{e}/seats/{s}/hold", eventId, seatId)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"bob\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SEAT_UNAVAILABLE"));

        mvc.perform(get("/api/v1/events/{id}/seats?status=HELD", eventId))
                .andExpect(jsonPath("$.length()").value(1));

        // confirm
        JsonNode booking = read(mvc.perform(post("/api/v1/bookings").header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventId\":%d,\"seatId\":%d,\"userId\":\"alice\",\"holdToken\":\"%s\"}"
                                .formatted(eventId, seatId, token)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.amount").value(30.0))
                .andReturn().getResponse().getContentAsString());
        String bookingId = booking.get("id").asText();

        mvc.perform(get("/api/v1/bookings/{id}", bookingId)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/bookings?userId=alice")).andExpect(jsonPath("$[0].id").value(bookingId));
        mvc.perform(get("/api/v1/events/{id}/stats", eventId))
                .andExpect(jsonPath("$.bookedSeats").value(1))
                .andExpect(jsonPath("$.doubleBookedSeats").value(0));

        // only the owner can cancel
        mvc.perform(post("/api/v1/bookings/{id}/cancel", bookingId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":\"bob\"}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/bookings/{id}/cancel", bookingId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":\"alice\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(post("/api/v1/bookings/{id}/cancel", bookingId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":\"alice\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BOOKING_ALREADY_CANCELLED"));

        // seat is free again and can be re-booked
        mvc.perform(get("/api/v1/events/{id}/seats?status=AVAILABLE", eventId))
                .andExpect(jsonPath("$.length()").value(10));
        JsonNode hold2 = read(mvc.perform(post("/api/v1/events/{e}/seats/{s}/hold", eventId, seatId)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"bob\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        mvc.perform(delete("/api/v1/events/{e}/seats/{s}/hold?holdToken={t}", eventId, seatId, hold2.get("holdToken").asText()))
                .andExpect(status().isNoContent());
    }

    @Test
    void errorsAreProblemDetails() throws Exception {
        mvc.perform(get("/api/v1/events/999999")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
        mvc.perform(post("/api/v1/events").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v1/bookings/" + UUID.randomUUID())).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BOOKING_NOT_FOUND"));
    }

    private JsonNode read(String s) throws Exception {
        return json.readTree(s);
    }
}
