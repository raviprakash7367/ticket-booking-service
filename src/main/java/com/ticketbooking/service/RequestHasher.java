package com.ticketbooking.service;

import com.ticketbooking.web.dto.CreateBookingRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Fingerprint of a booking request, used to detect an Idempotency-Key reused with a different body. */
public final class RequestHasher {

    private RequestHasher() {
    }

    public static String hash(CreateBookingRequest r) {
        String canonical = r.eventId() + "|" + r.seatId() + "|" + r.userId() + "|" + r.holdToken();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
