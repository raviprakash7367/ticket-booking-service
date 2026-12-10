package com.ticketbooking.service;

import com.ticketbooking.domain.IdempotencyRecord;
import com.ticketbooking.repository.IdempotencyRecordRepository;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Reads idempotency records in their own short read-only transaction. */
@Component
public class IdempotencyLookup {

    private final IdempotencyRecordRepository repository;

    public IdempotencyLookup(IdempotencyRecordRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public Optional<IdempotencyRecord> find(String key) {
        return repository.findById(key);
    }
}
