package com.ticketbooking.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.config.BookingProperties;
import com.ticketbooking.domain.Booking;
import com.ticketbooking.domain.BookingStatus;
import com.ticketbooking.domain.IdempotencyRecord;
import com.ticketbooking.domain.LockingStrategy;
import com.ticketbooking.domain.Seat;
import com.ticketbooking.domain.SeatStatus;
import com.ticketbooking.exception.ApiException;
import com.ticketbooking.exception.DuplicateIdempotencyKeyException;
import com.ticketbooking.exception.ErrorCodes;
import com.ticketbooking.repository.BookingRepository;
import com.ticketbooking.repository.IdempotencyRecordRepository;
import com.ticketbooking.repository.SeatRepository;
import com.ticketbooking.web.dto.BookingResponse;
import com.ticketbooking.web.dto.CreateBookingRequest;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The transactional unit of work for confirming and cancelling bookings.
 * <p>
 * Everything below happens in ONE database transaction, so it is all-or-nothing:
 * <ol>
 *   <li>insert the idempotency record (unique key - a concurrent duplicate blocks / fails here)</li>
 *   <li>lock the seat row (pessimistic FOR UPDATE, or optimistic @Version)</li>
 *   <li>verify the seat is free and the caller owns a valid hold</li>
 *   <li>mark the seat BOOKED, insert the booking (unique active_seat_id is a final safety net)</li>
 *   <li>insert the outbox event and store the response on the idempotency record</li>
 * </ol>
 */
@Component
public class BookingTransactions {

    private final SeatRepository seatRepository;
    private final BookingRepository bookingRepository;
    private final IdempotencyRecordRepository idempotencyRepository;
    private final OutboxWriter outboxWriter;
    private final BookingProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public BookingTransactions(SeatRepository seatRepository, BookingRepository bookingRepository,
                               IdempotencyRecordRepository idempotencyRepository, OutboxWriter outboxWriter,
                               BookingProperties properties, ObjectMapper objectMapper, Clock clock) {
        this.seatRepository = seatRepository;
        this.bookingRepository = bookingRepository;
        this.idempotencyRepository = idempotencyRepository;
        this.outboxWriter = outboxWriter;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional
    public BookingResponse confirm(String idempotencyKey, String requestHash, CreateBookingRequest req) {
        Instant now = clock.instant();

        // 1. Claim the idempotency key first. If another request with the same key is in flight,
        //    PostgreSQL makes this INSERT wait for it and then fail with a unique violation.
        IdempotencyRecord record = new IdempotencyRecord(idempotencyKey, requestHash, now);
        try {
            idempotencyRepository.saveAndFlush(record);
        } catch (DataIntegrityViolationException | PessimisticLockingFailureException e) {
            throw new DuplicateIdempotencyKeyException(idempotencyKey, e);
        }

        // 2. Lock the seat row.
        Seat seat = lockSeat(req.seatId());
        if (!seat.getEventId().equals(req.eventId())) {
            throw ApiException.notFound(ErrorCodes.SEAT_NOT_FOUND,
                    "Seat " + req.seatId() + " not found for event " + req.eventId());
        }

        // 3. Business checks - done while holding the lock, so they cannot go stale.
        if (seat.getStatus() == SeatStatus.BOOKED) {
            throw ApiException.conflict(ErrorCodes.SEAT_ALREADY_BOOKED, "Seat " + seat.label() + " is already booked");
        }
        boolean ownsHold = seat.isHeldBy(req.userId(), req.holdToken(), now);
        if (properties.isRequireHold() && !ownsHold) {
            throw ApiException.conflict(ErrorCodes.HOLD_INVALID,
                    "No valid hold for seat " + seat.label() + ": hold missing, expired or owned by another user");
        }
        if (!ownsHold && seat.isHeldAt(now)) {
            throw ApiException.conflict(ErrorCodes.SEAT_UNAVAILABLE,
                    "Seat " + seat.label() + " is currently held by another user");
        }

        // 4. Book it. Flush the seat UPDATE first: with OPTIMISTIC locking this is where the
        //    "where version=?" check fails for the loser (Hibernate would otherwise run INSERTs first).
        seat.markBooked(now);
        seatRepository.flush();
        Booking booking = Booking.confirm(seat, req.userId(), idempotencyKey, now);
        try {
            bookingRepository.saveAndFlush(booking);
        } catch (DataIntegrityViolationException e) {
            // unique(active_seat_id) - unreachable while locking works, kept as a safety net
            throw ApiException.conflict(ErrorCodes.SEAT_ALREADY_BOOKED, "Seat " + seat.label() + " is already booked");
        }

        // 5. Outbox event + stored response, committed atomically with the booking.
        outboxWriter.bookingEvent(BookingEventPayload.BOOKING_CONFIRMED, booking, seat, now);
        BookingResponse response = BookingResponse.from(booking);
        record.complete(HttpStatus.CREATED.value(), toJson(response));
        return response;
    }

    @Transactional
    public BookingResponse cancel(UUID bookingId, String userId) {
        Instant now = clock.instant();
        Booking booking = bookingRepository.findById(bookingId).orElseThrow(() ->
                ApiException.notFound(ErrorCodes.BOOKING_NOT_FOUND, "Booking " + bookingId + " not found"));
        if (!booking.getUserId().equals(userId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "Booking belongs to another user");
        }
        if (booking.getStatus() == BookingStatus.CANCELLED) {
            throw ApiException.conflict(ErrorCodes.BOOKING_ALREADY_CANCELLED, "Booking is already cancelled");
        }
        Seat seat = lockSeat(booking.getSeatId());
        booking.cancel(now);
        seat.markAvailable(now);
        seatRepository.flush();
        outboxWriter.bookingEvent(BookingEventPayload.BOOKING_CANCELLED, booking, seat, now);
        return BookingResponse.from(booking);
    }

    private Seat lockSeat(Long seatId) {
        var seat = properties.getLockingStrategy() == LockingStrategy.PESSIMISTIC
                ? seatRepository.findByIdForUpdate(seatId)   // SELECT ... FOR UPDATE
                : seatRepository.findById(seatId);           // version checked at flush
        return seat.orElseThrow(() -> ApiException.notFound(ErrorCodes.SEAT_NOT_FOUND, "Seat " + seatId + " not found"));
    }

    private String toJson(BookingResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
