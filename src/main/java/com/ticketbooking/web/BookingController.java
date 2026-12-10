package com.ticketbooking.web;

import com.ticketbooking.service.BookingService;
import com.ticketbooking.web.dto.BookingResponse;
import com.ticketbooking.web.dto.CancelBookingRequest;
import com.ticketbooking.web.dto.CreateBookingRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/bookings")
@Tag(name = "Bookings", description = "Confirm and cancel bookings")
public class BookingController {

    public static final String IDEMPOTENCY_HEADER = "Idempotency-Key";
    public static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private final BookingService bookingService;

    public BookingController(BookingService bookingService) {
        this.bookingService = bookingService;
    }

    @PostMapping
    @Operation(summary = "Confirm a booking for a held seat",
            description = "Requires an Idempotency-Key header. Retrying with the same key returns the original "
                    + "booking (header Idempotent-Replayed: true) instead of creating a second one.")
    public ResponseEntity<BookingResponse> create(
            @Parameter(description = "Unique key per booking attempt, e.g. a UUID")
            @RequestHeader(value = IDEMPOTENCY_HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody CreateBookingRequest request) {
        BookingService.BookingResult result = bookingService.createBooking(idempotencyKey, request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .location(URI.create("/api/v1/bookings/" + result.booking().id()))
                .header(REPLAYED_HEADER, String.valueOf(result.replayed()))
                .body(result.booking());
    }

    @GetMapping("/{bookingId}")
    @Operation(summary = "Get a booking")
    public BookingResponse get(@PathVariable UUID bookingId) {
        return bookingService.getBooking(bookingId);
    }

    @GetMapping
    @Operation(summary = "List a user's bookings")
    public List<BookingResponse> list(@RequestParam String userId) {
        return bookingService.getBookingsForUser(userId);
    }

    @PostMapping("/{bookingId}/cancel")
    @Operation(summary = "Cancel a booking and release the seat")
    public BookingResponse cancel(@PathVariable UUID bookingId, @Valid @RequestBody CancelBookingRequest request) {
        return bookingService.cancelBooking(bookingId, request.userId());
    }
}
