package com.ticketbooking.web;

import com.ticketbooking.service.EventService;
import com.ticketbooking.service.SeatHoldService;
import com.ticketbooking.web.dto.CreateEventRequest;
import com.ticketbooking.web.dto.EventResponse;
import com.ticketbooking.web.dto.EventStatsResponse;
import com.ticketbooking.web.dto.HoldRequest;
import com.ticketbooking.web.dto.HoldResponse;
import com.ticketbooking.web.dto.SeatResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/events")
@Tag(name = "Events & Seats", description = "Events, seat maps and seat holds")
public class EventController {

    private final EventService eventService;
    private final SeatHoldService holdService;

    public EventController(EventService eventService, SeatHoldService holdService) {
        this.eventService = eventService;
        this.holdService = holdService;
    }

    @PostMapping
    @Operation(summary = "Create an event with a rows x seatsPerRow seat map")
    public ResponseEntity<EventResponse> create(@Valid @RequestBody CreateEventRequest request) {
        EventResponse event = eventService.createEvent(request);
        return ResponseEntity.created(URI.create("/api/v1/events/" + event.id())).body(event);
    }

    @GetMapping
    @Operation(summary = "List events (paged)")
    public Page<EventResponse> list(@PageableDefault(size = 20, sort = "startsAt", direction = Sort.Direction.ASC)
                                    Pageable pageable) {
        return eventService.listEvents(pageable);
    }

    @GetMapping("/{eventId}")
    @Operation(summary = "Get one event")
    public EventResponse get(@PathVariable Long eventId) {
        return eventService.getEvent(eventId);
    }

    @GetMapping("/{eventId}/seats")
    @Operation(summary = "Seat map with live status (AVAILABLE, HELD, BOOKED)")
    public List<SeatResponse> seats(@PathVariable Long eventId,
                                    @RequestParam(required = false) String status) {
        return eventService.getSeats(eventId, status);
    }

    @GetMapping("/{eventId}/stats")
    @Operation(summary = "Consistency report - doubleBookedSeats must always be 0")
    public EventStatsResponse stats(@PathVariable Long eventId) {
        return eventService.getStats(eventId);
    }

    @PostMapping("/{eventId}/seats/{seatId}/hold")
    @Operation(summary = "Hold a seat for a few minutes (TTL). Returns a holdToken needed to book.")
    public ResponseEntity<HoldResponse> hold(@PathVariable Long eventId, @PathVariable Long seatId,
                                             @Valid @RequestBody HoldRequest request) {
        return ResponseEntity.status(201).body(holdService.holdSeat(eventId, seatId, request.userId()));
    }

    @DeleteMapping("/{eventId}/seats/{seatId}/hold")
    @Operation(summary = "Release your hold early")
    public ResponseEntity<Void> release(@PathVariable Long eventId, @PathVariable Long seatId,
                                        @RequestParam UUID holdToken) {
        holdService.releaseHold(eventId, seatId, holdToken);
        return ResponseEntity.noContent().build();
    }
}
