# Concurrency Design: why this service can't double-book

The guarantee: **for any seat, at most one booking is ever `CONFIRMED` at a time**, regardless of how many users, threads or app instances try at once, and regardless of client retries.

It is enforced in **layers**. Each layer is enough on its own for its job, and the lower layers catch anything the upper ones miss.

```
Layer 1  Seat hold (atomic conditional UPDATE + TTL)      → only one user gets to try to book
Layer 2  Row lock on confirm (pessimistic or optimistic)  → only one transaction can change the seat
Layer 3  UNIQUE(active_seat_id) on bookings               → the database refuses a 2nd confirmed booking
Layer 4  Idempotency key (unique, same transaction)       → retries replay instead of re-booking
Layer 5  Transactional outbox + idempotent consumer       → exactly one notification per booking
```

---

## 1. Seat holds with a TTL

A hold is three columns on the seat row: `held_by`, `hold_token`, `hold_expires_at`.

```sql
UPDATE seats
   SET held_by = :user, hold_token = :newToken, hold_expires_at = :now + ttl, version = version + 1
 WHERE id = :seatId AND event_id = :eventId
   AND status = 'AVAILABLE'
   AND (hold_expires_at IS NULL OR hold_expires_at <= :now OR held_by = :user)
```

**Why it's race-free:** PostgreSQL takes a row lock for the `UPDATE`. A second concurrent `UPDATE` on the same row waits; once the first commits, PostgreSQL **re-evaluates the `WHERE` clause** against the new row version. The hold is now active, so the condition is false and 0 rows are updated. Exactly one caller sees `1 row updated`.

**Auto-release:** a hold is valid only while `hold_expires_at > now`. When it passes, every query treats the seat as free. No job has to run for this to be correct. `HousekeepingJob` only wipes the stale columns to keep things tidy.

**Token binding:** confirmation requires the `userId` and `holdToken` to match, so a leaked token can't be used by anyone else.

> **Test:** `SeatHoldTest.onlyOneOfManyConcurrentHoldsWins` (64 threads → 1 winner), `expiredHoldIsReleasedAutomatically` (moves an injected `Clock` past the TTL).

## 2. Locking on confirmation

Holds alone aren't enough. A hold can **expire in the middle of a confirmation** while another user grabs it, and when holds are disabled (`BOOKING_REQUIRE_HOLD=false`) everyone races straight to confirmation. So confirmation re-checks everything **under a row lock**:

### Pessimistic (default): `BOOKING_LOCKING_STRATEGY=PESSIMISTIC`

```sql
SELECT ... FROM seats WHERE id = :seatId FOR NO KEY UPDATE   -- Hibernate's PESSIMISTIC_WRITE
```

Concurrent confirmers **queue** on the row. Each one, when it gets the lock, reads the *latest committed* row. The first sees `AVAILABLE` and books; the rest see `BOOKED` and get `409 SEAT_ALREADY_BOOKED`. (`FOR NO KEY UPDATE` is the lighter variant PostgreSQL offers. It still conflicts with itself, but doesn't block inserts of rows that reference the seat.)

*Best when:* contention is high (a hot seat). Nobody wastes work, they just wait in line.

### Optimistic: `BOOKING_LOCKING_STRATEGY=OPTIMISTIC`

The seat is read with no lock, and the update carries a version check:

```sql
UPDATE seats SET status='BOOKED', ..., version = version + 1 WHERE id = :id AND version = :readVersion
```

If someone else changed the row first, 0 rows are updated. Hibernate throws `ObjectOptimisticLockingFailureException`, and `BookingService` retries (up to 3×) in a **new** transaction. The retry sees `BOOKED` and returns 409.

*Best when:* contention is low. No locks are held while reading.

**Implementation detail that matters:** Hibernate normally flushes `INSERT`s before `UPDATE`s. Then the booking `INSERT` would run before the seat's version check, and races would be settled by Layer 3 instead. The code calls `seatRepository.flush()` straight after marking the seat `BOOKED`, so the version check (or the lock) is always what decides. This was found by running the concurrency tests against real PostgreSQL with SQL logging on.

> **Test:** `ConcurrentBookingTest` runs 64 threads on one seat for **both** strategies, plus 4 users per seat across 20 seats. Exactly one winner per seat.

## 3. Database constraint: last line of defence

```sql
active_seat_id BIGINT,                                  -- = seat_id while CONFIRMED, NULL once CANCELLED
CONSTRAINT uq_bookings_active_seat UNIQUE (active_seat_id)
```

`UNIQUE` allows any number of `NULL`s, so cancelled bookings don't block re-booking. But two *confirmed* bookings for the same seat are physically impossible, even if a future code change broke the locking. (It is written this way instead of as a partial index, so the same migration runs on PostgreSQL and on H2.)

## 4. Idempotency keys

Problem: the client sends `POST /bookings`, the booking commits, and the response is lost (timeout, mobile network). The client retries. Without protection the retry would fail confusingly (`SEAT_ALREADY_BOOKED`, by yourself!) or, for things like payments, do the work twice.

Solution: an `Idempotency-Key` header, recorded **in the same transaction** as the booking:

```
BookingService.createBooking(key, request)
 ├─ hash = SHA-256(eventId|seatId|userId|holdToken)
 ├─ record = SELECT idempotency_records WHERE key = ?
 │    ├─ exists, hash differs   → 422 IDEMPOTENCY_KEY_REUSED
 │    └─ exists, COMPLETED      → replay stored response (Idempotent-Replayed: true)
 └─ BookingTransactions.confirm (one transaction)
      ├─ INSERT idempotency_records(key, hash, IN_PROGRESS)   ← FIRST statement
      ├─ ... lock seat, book, outbox ...
      └─ UPDATE idempotency_records SET COMPLETED, response_body = <json>
```

**Concurrent retries with the same key:** transaction B's `INSERT` of the same key **blocks** on A's uncommitted row (PostgreSQL unique-index behaviour).
- If A commits, B gets a unique violation, `BookingService` catches it, re-reads the now-committed record and replays it.
- If A rolls back (for example, the seat was taken), B's insert goes ahead and B is processed normally.

The record and the booking commit together, so you can never have "booking without record" or "record without booking".

Only **successful** results are stored. A 409 isn't cached, so a retry after a failure is evaluated fresh. Records are deleted after 24 h by `HousekeepingJob`.

> **Test:** `IdempotencyTest`: sequential replay, body mismatch (422), missing key (400), and 20 concurrent same-key requests → one booking, 20 identical responses.

## 5. Transactional outbox

Problem: "save booking, then send event" isn't atomic. A crash between the two loses the event; sending first and then failing to commit sends an event for a booking that doesn't exist.

Solution: the event is a row in `outbox_events`, inserted **in the booking transaction**. So the event exists if and only if the booking exists.

Delivery (`OutboxDispatcher`, every 1 s):

```sql
SELECT * FROM outbox_events
 WHERE processed_at IS NULL AND attempts < 10
 ORDER BY created_at
 LIMIT 100
 FOR UPDATE SKIP LOCKED
```

- `SKIP LOCKED` means several instances can poll in parallel, each claiming a different batch.
- Delivery is **at-least-once** (a crash after handling but before commit redelivers the event).
- The consumer (`NotificationService`) is **idempotent**: `UNIQUE(outbox_event_id)` on `notifications`, plus an existence check. At-least-once delivery plus an idempotent consumer gives an **effectively exactly-once** result.
- Failed events get `attempts++` and are retried until `max-attempts`. You could add a dead-letter table here.

> **Test:** `OutboxDispatcherTest`: the event is committed with the booking, it becomes one notification, and redelivery is a no-op.

---

## Failure scenarios walk-through

| Scenario | Outcome |
|---|---|
| 1,000 users click "hold" on seat A1 together | 1 gets `201`, 999 get `409 SEAT_UNAVAILABLE` |
| Hold expires while the user is on the payment page | Seat is free again. If someone else holds it, the original user's confirm gets `409 HOLD_INVALID` |
| Hold expires *during* the confirm transaction | The confirm re-checks the hold under the row lock, so the check can't be stale |
| Client times out and retries the confirm | Same booking is returned, with `Idempotent-Replayed: true` |
| Client double-clicks, sending 2 identical requests together | The second waits on the key insert, then replays the first |
| Client reuses a key for a different seat | `422 IDEMPOTENCY_KEY_REUSED` |
| App crashes right after commit | Booking, idempotency record and outbox event are all saved. The event is delivered after restart |
| App crashes before commit | Nothing is saved. The client retries with the same key and it's processed fresh |
| Two app instances poll the outbox | `SKIP LOCKED` hands them different events |
| Bug bypasses locking | `UNIQUE(active_seat_id)` rejects the second booking |

## Transaction isolation

PostgreSQL's default **READ COMMITTED** is enough here. Correctness comes from row locks (`FOR UPDATE` / conditional `UPDATE`) and unique constraints, not from snapshot isolation. That avoids the serialization-failure retries that `SERIALIZABLE` would cause under heavy contention.
