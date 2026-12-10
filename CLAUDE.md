# CLAUDE.md: project context

This file gives AI coding assistants (and new contributors) the context needed to work on this repo. Keep it up to date when you change architecture or conventions.

## What this is

**Concurrent Ticket Booking Service**: a Spring Boot backend that books event seats and **must never double-book**, even under thousands of concurrent requests for the same seat. It is a portfolio project, so correctness, clarity and measured performance matter more than features.

**Stack:** Java 21 · Spring Boot 3.5 (Web, Data JPA, Validation, Actuator) · PostgreSQL 16 · Flyway · springdoc-openapi · JUnit 5 + H2 (tests) · k6 (load tests).
**Deliberately not used:** Redis, Kafka, Docker. All coordination is done in PostgreSQL to keep the project simple to run.

## Commands

```bash
./mvnw test                                   # 17 tests, in-memory H2 (PostgreSQL mode), no setup needed
./mvnw spring-boot:run                        # needs PostgreSQL db "ticket_booking" (postgres/postgres)
./mvnw clean package -DskipTests && java -jar target/ticket-booking-service.jar
k6 run load-test/same-seat-contention.js      # app must be running
```

Tests against real PostgreSQL: add `-Dspring.datasource.url=jdbc:postgresql://localhost:5432/ticket_booking_test -Dspring.datasource.username=postgres -Dspring.datasource.password=postgres`.

## Core invariants (do not break)

1. **At most one CONFIRMED booking per seat.** It is enforced by:
   - the row lock in `BookingTransactions.confirm` (`findByIdForUpdate` for PESSIMISTIC, `@Version` for OPTIMISTIC)
   - `UNIQUE(bookings.active_seat_id)`, where `active_seat_id` is the seat id while confirmed and `NULL` after cancel.
2. **Seat holds are atomic and self-expiring.** `SeatRepository.tryHold` is one conditional `UPDATE`. A hold is valid only while `hold_expires_at > now`. Never check-then-update holds in two statements.
3. **Idempotency record is inserted FIRST, in the same transaction as the booking.** `BookingTransactions.confirm` does `saveAndFlush(IdempotencyRecord)` before anything else. A concurrent duplicate key blocks and then fails, and `BookingService` replays the stored response.
4. **Outbox event is written in the booking transaction** (`OutboxWriter`, `Propagation.MANDATORY`). Delivery is at-least-once via `OutboxDispatcher` (`SKIP LOCKED`). `NotificationService.handle` must stay idempotent (`UNIQUE(outbox_event_id)`).
5. **Flush the seat UPDATE before inserting the booking** (`seatRepository.flush()` in `confirm`). Hibernate orders INSERTs before UPDATEs, and without the explicit flush the optimistic version check would run after the booking insert.
6. Entities with app-assigned IDs extend `AssignedIdEntity` so `save()` always INSERTs (never `merge`). This is required for idempotency-key uniqueness.

## Layout

```
src/main/java/com/ticketbooking/
  config/      BookingProperties (booking.* config), AppConfig (Clock, OpenAPI), SchedulingConfig, DemoDataSeeder
  domain/      Event, Seat, Booking, IdempotencyRecord, OutboxEvent, Notification, enums, AssignedIdEntity
  repository/  Spring Data repos (locking queries: SeatRepository, OutboxEventRepository)
  service/     EventService, SeatHoldService, BookingService (facade: idempotency + retries),
               BookingTransactions (@Transactional confirm/cancel), OutboxWriter, NotificationService, RequestHasher
  job/         OutboxDispatcher (1s), HousekeepingJob (30s)
  web/         controllers, dto/ (records), GlobalExceptionHandler (RFC 7807 + "code")
  exception/   ApiException, ErrorCodes, DuplicateIdempotencyKeyException
src/main/resources/db/migration/   Flyway SQL (portable: must run on PostgreSQL AND H2)
src/test/java/com/ticketbooking/   IntegrationTestBase (MutableClock, fresh event per test) + tests
load-test/                         k6 scripts (lib.js, same-seat-contention.js, booking-throughput.js) + results/
docs/                              SETUP_AND_RUN, API, ARCHITECTURE, CONCURRENCY_DESIGN, LOAD_TEST_RESULTS
postman/                           Postman v2.1 collection
```

## Conventions

- Constructor injection, no Lombok. DTOs are Java `record`s in `web/dto`.
- Business errors: throw `ApiException` with a constant from `ErrorCodes`. The handler maps it to problem+json with `code`.
- Time: always use the injected `Clock` (tests swap in `MutableClock` to simulate hold expiry). Never call `Instant.now()` in main code.
- Schema changes: add a new `V{n}__description.sql` and never edit an applied migration. Use SQL that works on both PostgreSQL and H2 (no partial indexes, `jsonb`, or `generate_series`).
- Transactions: the retry/replay logic lives *outside* transactions (`BookingService`), and the work lives *inside* (`BookingTransactions`). Background jobs use `TransactionTemplate`.
- Tests: extend `IntegrationTestBase`, create a fresh event per test with `newEvent(rows, seatsPerRow)`, and use random idempotency keys. The DB is shared across tests.
- Config defaults live in `application.yml`, overridable through env vars (`DB_URL`, `BOOKING_HOLD_TTL`, `BOOKING_LOCKING_STRATEGY`, `BOOKING_REQUIRE_HOLD`, …).

## Known quirks

- H2's row locking is weaker than PostgreSQL's. On H2 some concurrency races are stopped by the `UNIQUE(active_seat_id)` safety net rather than the lock. The outcome is still correct (tests pass), but quote concurrency behaviour from PostgreSQL runs.
- `SqlExceptionHelper` logging is turned off in the test profile, because the race tests cause expected constraint violations.
- `BOOKING_REQUIRE_HOLD=false` exists for the direct-race load test (every request reaches the DB lock). Keep it `true` in normal use.

## Measured results (2026-12-10, 4 vCPU VM, app + PostgreSQL + k6 on one box)

Same-seat hold race: 5,421 req/s, p95 175 ms · direct pessimistic: 2,067 req/s · direct optimistic: 2,328 req/s · realistic mix: 1,611 req/s · **0 double bookings in 371,909 requests**. Details are in `docs/LOAD_TEST_RESULTS.md`.

## Possible next steps

Spring Security + JWT (userId from the token) · PENDING_PAYMENT state · publish outbox events to a broker · per-user rate limiting · dead-letter table for outbox events that exceed `max-attempts`.
