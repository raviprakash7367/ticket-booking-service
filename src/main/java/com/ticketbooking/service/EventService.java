package com.ticketbooking.service;

import com.ticketbooking.domain.BookingStatus;
import com.ticketbooking.domain.Event;
import com.ticketbooking.exception.ApiException;
import com.ticketbooking.exception.ErrorCodes;
import com.ticketbooking.repository.BookingRepository;
import com.ticketbooking.repository.EventRepository;
import com.ticketbooking.repository.SeatRepository;
import com.ticketbooking.web.dto.CreateEventRequest;
import com.ticketbooking.web.dto.EventResponse;
import com.ticketbooking.web.dto.EventStatsResponse;
import com.ticketbooking.web.dto.SeatResponse;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EventService {

    private static final String INSERT_SEAT = """
            INSERT INTO seats (event_id, row_label, seat_number, price, status, version, updated_at)
            VALUES (?, ?, ?, ?, 'AVAILABLE', 0, ?)
            """;

    private final EventRepository eventRepository;
    private final SeatRepository seatRepository;
    private final BookingRepository bookingRepository;
    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public EventService(EventRepository eventRepository, SeatRepository seatRepository,
                        BookingRepository bookingRepository, JdbcTemplate jdbcTemplate, Clock clock) {
        this.eventRepository = eventRepository;
        this.seatRepository = seatRepository;
        this.bookingRepository = bookingRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    /** Creates the event and its whole seat map in one transaction (seats are JDBC batch-inserted). */
    @Transactional
    public EventResponse createEvent(CreateEventRequest req) {
        Instant now = clock.instant();
        Event event = eventRepository.saveAndFlush(new Event(req.name(), req.venue(), req.startsAt(), now));

        List<Object[]> rows = new ArrayList<>(req.rows() * req.seatsPerRow());
        Timestamp ts = Timestamp.from(now);
        for (int r = 0; r < req.rows(); r++) {
            String rowLabel = String.valueOf((char) ('A' + r));
            for (int n = 1; n <= req.seatsPerRow(); n++) {
                rows.add(new Object[]{event.getId(), rowLabel, n, req.price(), ts});
            }
        }
        jdbcTemplate.batchUpdate(INSERT_SEAT, rows);
        return toResponse(event, rows.size());
    }

    @Transactional(readOnly = true)
    public Page<EventResponse> listEvents(Pageable pageable) {
        return eventRepository.findAll(pageable)
                .map(e -> toResponse(e, seatRepository.countByEventId(e.getId())));
    }

    @Transactional(readOnly = true)
    public EventResponse getEvent(Long eventId) {
        Event e = findEvent(eventId);
        return toResponse(e, seatRepository.countByEventId(eventId));
    }

    @Transactional(readOnly = true)
    public List<SeatResponse> getSeats(Long eventId, String statusFilter) {
        findEvent(eventId);
        Instant now = clock.instant();
        return seatRepository.findByEventIdOrderByRowLabelAscSeatNumberAsc(eventId).stream()
                .map(s -> SeatResponse.from(s, now))
                .filter(s -> statusFilter == null || statusFilter.equalsIgnoreCase(s.status()))
                .toList();
    }

    /** Consistency report used by the load test to prove "zero double bookings". */
    @Transactional(readOnly = true)
    public EventStatsResponse getStats(Long eventId) {
        findEvent(eventId);
        long total = seatRepository.countByEventId(eventId);
        long booked = seatRepository.countBooked(eventId);
        long held = seatRepository.countHeld(eventId, clock.instant());
        long confirmed = bookingRepository.countByEventIdAndStatus(eventId, BookingStatus.CONFIRMED);
        long doubleBooked = bookingRepository.countDoubleBookedSeats(eventId);
        return new EventStatsResponse(eventId, total, total - booked - held, held, booked, confirmed, doubleBooked);
    }

    private Event findEvent(Long eventId) {
        return eventRepository.findById(eventId).orElseThrow(() ->
                ApiException.notFound(ErrorCodes.EVENT_NOT_FOUND, "Event " + eventId + " not found"));
    }

    private static EventResponse toResponse(Event e, long totalSeats) {
        return new EventResponse(e.getId(), e.getName(), e.getVenue(), e.getStartsAt(), totalSeats);
    }
}
