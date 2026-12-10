package com.ticketbooking.domain;

import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;

/**
 * For entities whose ID is assigned by the application (UUIDs, idempotency keys).
 * Without this, Spring Data's save() would call merge(), which SELECTs first and could
 * silently UPDATE an existing row. Here a new entity is always INSERTed, so a duplicate
 * key surfaces as a constraint violation - exactly what idempotency relies on.
 */
@MappedSuperclass
public abstract class AssignedIdEntity<ID> implements Persistable<ID> {

    @Transient
    private boolean isNew = true;

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }
}
