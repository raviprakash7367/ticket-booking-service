# Architecture

## Overview

A single, **stateless** Spring Boot service backed by **PostgreSQL**. Every piece of coordination (holds, locks, idempotency, event delivery) happens in the database, so you can run as many instances as you like behind a load balancer with no extra infrastructure.

```
                 ┌───────────────────────── Booking Service (N stateless instances) ─────────────────────────┐
                 │                                                                                           │
 HTTP ──────────►│  web/            EventController · BookingController · NotificationController            │
                 │                  GlobalExceptionHandler (RFC 7807)                                        │
                 │      │                                                                                    │
                 │  service/        SeatHoldService ── atomic conditional UPDATE                             │
                 │                  BookingService  ── idempotency replay + retries                          │
                 │                  BookingTransactions ── @Transactional confirm / cancel                   │
                 │                  OutboxWriter ── event row in the same transaction                        │
                 │      │                                                                                    │
                 │  job/            OutboxDispatcher (1 s, SKIP LOCKED) ──► NotificationService (idempotent) │
                 │                  HousekeepingJob (30 s) clears expired holds / old keys / old events      │
                 └──────┼────────────────────────────────────────────────────────────────────────────────────┘
                        ▼
                 ┌────────────── PostgreSQL ──────────────┐
                 │ events · seats · bookings               │
                 │ idempotency_records · outbox_events     │
                 │ notifications                           │
                 └─────────────────────────────────────────┘
```

## Data model

```
events 1 ──── * seats 1 ──── * bookings
                  │
                  └─ hold lives on the seat row: held_by, hold_token, hold_expires_at

idempotency_records   (idempotency_key PK, request_hash, status, response_status, response_body)
outbox_events         (id, aggregate_type, aggregate_id, event_type, payload, processed_at, attempts)
notifications         (id, outbox_event_id UNIQUE, user_id, type, message)
```

| Table | Key constraints / indexes | Why |
|---|---|---|
| `seats` | `UNIQUE(event_id, row_label, seat_number)`, `version` column, index `(event_id, status)` | identity, optimistic locking, fast seat maps |
| `bookings` | **`UNIQUE(active_seat_id)`**, index on `user_id`, `event_id` | `active_seat_id = seat_id` while confirmed and `NULL` once cancelled, so the DB itself forbids two confirmed bookings for one seat |
| `idempotency_records` | PK on key | a second insert of the same key blocks, then fails |
| `outbox_events` | index `(processed_at, created_at)` | fast polling of pending events |
| `notifications` | `UNIQUE(outbox_event_id)` | consumer idempotency |

The schema is owned by **Flyway** (`src/main/resources/db/migration`). Hibernate only validates it (`ddl-auto: validate`).

## Package layout

| Package | Responsibility |
|---|---|
| `config` | `BookingProperties` (typed config), OpenAPI, `Clock` bean, scheduling switch, demo seeder |
| `domain` | JPA entities and enums. `AssignedIdEntity` makes entities with app-assigned IDs always `INSERT`, never merge |
| `repository` | Spring Data repositories, including the locking queries (`findByIdForUpdate`, `tryHold`, `claimPending`) |
| `service` | Business logic. `BookingService` (non-transactional facade) wraps `BookingTransactions` (the transaction) |
| `job` | Scheduled background work |
| `web` | Controllers, DTOs (Java records), exception mapping |
| `exception` | `ApiException` + stable error codes |

**Why split `BookingService` and `BookingTransactions`?** Retry and idempotency-replay logic has to run *outside* the transaction. After a failed transaction you need a fresh one to retry or to read the committed result of the winner. Keeping them in separate beans also makes sure Spring's `@Transactional` proxy is always used.

## Request lifecycle: confirm booking

1. `BookingController` reads the `Idempotency-Key` header.
2. `BookingService` hashes the request (SHA-256) and looks up the key. If a completed record exists, it replays it, or returns 422 if the body differs.
3. `BookingTransactions.confirm` runs in one transaction:
   `INSERT idempotency` → `SELECT seat FOR UPDATE` → checks → `UPDATE seat` → `INSERT booking` → `INSERT outbox` → `UPDATE idempotency (store response)` → `COMMIT`.
4. If the key was claimed concurrently, the service waits briefly and replays the winner's response. On an optimistic conflict it retries (up to 3 times).

Details and the reasoning behind each step are in [CONCURRENCY_DESIGN.md](CONCURRENCY_DESIGN.md).

## Scalability

| Concern | Approach |
|---|---|
| Horizontal scaling | Instances are stateless. Holds, locks and idempotency are all in PostgreSQL, so add instances behind any load balancer. |
| Outbox with many instances | `FOR UPDATE SKIP LOCKED` lets every instance poll at the same time without processing the same event twice. |
| Lock contention | Locks are per **row** (one seat), never per table or event. Different seats never block each other, and transactions are short (a handful of statements). |
| Request threads | Java 21 **virtual threads** (`spring.threads.virtual.enabled=true`), so waiting on I/O is cheap. |
| DB connections | HikariCP, `DB_POOL_SIZE` (default 30). Total across instances must stay below PostgreSQL `max_connections`. |
| Bulk seat creation | JDBC batch insert instead of one JPA insert per seat (the load test creates 26,000 seats in one call). |
| Table growth | `HousekeepingJob` removes idempotency keys after 24 h and processed outbox events after 7 days. |
| Hot reads | The seat map is a single indexed query. Add read replicas or a cache if reads dominate. |

## Observability

- `/actuator/health` (includes DB), `/actuator/metrics`, `/actuator/prometheus`
- Custom metrics: `booking.requests{result}`, `booking.seat.holds{result}`, `booking.confirm.duration`
- Structured log line per notification: `[notification] to=… type=… msg=…`

## Tech choices

| Choice | Reason |
|---|---|
| PostgreSQL as the only infrastructure | Strong row-level locking, `SKIP LOCKED`, and transactional DDL. One dependency keeps the project simple to run. |
| Holds stored on the seat row (not a separate store) | One conditional `UPDATE` is atomic, and expiry is just a timestamp comparison, so there's nothing to clean up for correctness. |
| Outbox + in-process dispatcher (not a message broker) | You still get the "DB write and event can never disagree" guarantee. Swapping the dispatcher for a Kafka/RabbitMQ publisher later is a change in one class. |
| H2 (PostgreSQL mode) for tests | `./mvnw test` works anywhere, including CI, with no setup. The same suite also runs against real PostgreSQL (see setup guide). |

## Limitations & next steps

- **Auth**: `userId` comes from the request body. Next step: Spring Security + JWT, with `userId` taken from the token.
- **Payments**: confirmation is final. A real system would have a `PENDING_PAYMENT` state between hold and confirm.
- **Message broker**: plug a Kafka/RabbitMQ publisher into `OutboxDispatcher` to fan events out to other services.
- **Rate limiting** per user or IP, to stop one client from hammering holds.
