package com.ticketbooking.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.config.BookingProperties;
import com.ticketbooking.domain.IdempotencyRecord;
import com.ticketbooking.exception.ApiException;
import com.ticketbooking.exception.DuplicateIdempotencyKeyException;
import com.ticketbooking.exception.ErrorCodes;
import com.ticketbooking.repository.BookingRepository;
import com.ticketbooking.web.dto.BookingResponse;
import com.ticketbooking.web.dto.CreateBookingRequest;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Entry point for bookings. Adds idempotency replay and retry handling around
 * the transactional work in {@link BookingTransactions}.
 */
@Service
public class BookingService {

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);
    private static final Duration DUPLICATE_KEY_WAIT = Duration.ofSeconds(5);

    private final BookingTransactions transactions;
    private final IdempotencyLookup idempotencyLookup;
    private final BookingRepository bookingRepository;
    private final BookingProperties properties;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;
    private final Timer confirmTimer;

    public BookingService(BookingTransactions transactions, IdempotencyLookup idempotencyLookup,
                          BookingRepository bookingRepository, BookingProperties properties,
                          ObjectMapper objectMapper, MeterRegistry meterRegistry) {
        this.transactions = transactions;
        this.idempotencyLookup = idempotencyLookup;
        this.bookingRepository = bookingRepository;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
        this.confirmTimer = meterRegistry.timer("booking.confirm.duration");
    }

    /** Result of a booking call; {@code replayed=true} when served from the idempotency store. */
    public record BookingResult(BookingResponse booking, boolean replayed) {
    }

    public BookingResult createBooking(String idempotencyKey, CreateBookingRequest request) {
        validateKey(idempotencyKey);
        String hash = RequestHasher.hash(request);
        long deadline = System.nanoTime() + DUPLICATE_KEY_WAIT.toNanos();
        int optimisticRetries = 0;

        while (true) {
            // Fast path: this key was already processed -> replay the stored response.
            Optional<IdempotencyRecord> existing = idempotencyLookup.find(idempotencyKey);
            if (existing.isPresent()) {
                return replay(existing.get(), hash);
            }
            try {
                BookingResponse response = confirmTimer.record(() -> transactions.confirm(idempotencyKey, hash, request));
                count("confirmed");
                return new BookingResult(response, false);
            } catch (DuplicateIdempotencyKeyException e) {
                // A concurrent request with the same key won the race. Loop to replay its
                // response once it is committed (or to retry if it rolled back).
                if (System.nanoTime() > deadline) {
                    throw ApiException.conflict(ErrorCodes.REQUEST_IN_PROGRESS,
                            "A request with this Idempotency-Key is still being processed");
                }
                sleepQuietly(20);
            } catch (ObjectOptimisticLockingFailureException e) {
                // OPTIMISTIC strategy: someone changed the seat between our read and write.
                if (++optimisticRetries > properties.getOptimisticMaxRetries()) {
                    count("conflict");
                    throw ApiException.conflict(ErrorCodes.SEAT_UNAVAILABLE,
                            "Seat was modified concurrently, please retry");
                }
                log.debug("Optimistic lock conflict on seat {}, retry {}", request.seatId(), optimisticRetries);
            } catch (ApiException e) {
                if (e.getStatus() == HttpStatus.CONFLICT) {
                    count("conflict");
                }
                throw e;
            }
        }
    }

    public BookingResponse cancelBooking(UUID bookingId, String userId) {
        BookingResponse response = transactions.cancel(bookingId, userId);
        count("cancelled");
        return response;
    }

    @Transactional(readOnly = true)
    public BookingResponse getBooking(UUID bookingId) {
        return bookingRepository.findById(bookingId).map(BookingResponse::from).orElseThrow(() ->
                ApiException.notFound(ErrorCodes.BOOKING_NOT_FOUND, "Booking " + bookingId + " not found"));
    }

    @Transactional(readOnly = true)
    public List<BookingResponse> getBookingsForUser(String userId) {
        return bookingRepository.findByUserIdOrderByCreatedAtDesc(userId).stream().map(BookingResponse::from).toList();
    }

    private BookingResult replay(IdempotencyRecord record, String hash) {
        if (!record.getRequestHash().equals(hash)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCodes.IDEMPOTENCY_KEY_REUSED,
                    "Idempotency-Key was already used with a different request body");
        }
        if (!record.isCompleted()) {
            throw ApiException.conflict(ErrorCodes.REQUEST_IN_PROGRESS,
                    "A request with this Idempotency-Key is still being processed");
        }
        try {
            count("replayed");
            return new BookingResult(objectMapper.readValue(record.getResponseBody(), BookingResponse.class), true);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Corrupt idempotency record " + record.getKey(), e);
        }
    }

    private static void validateKey(String key) {
        if (key == null || key.isBlank() || key.length() > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.IDEMPOTENCY_KEY_MISSING,
                    "Header 'Idempotency-Key' is required (1-100 characters)");
        }
    }

    private void count(String result) {
        meterRegistry.counter("booking.requests", "result", result).increment();
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
