# 🎟️ Concurrent Ticket Booking Service

A seat-booking backend that **never double-books**, even when thousands of users try to book the same seat at the same moment.

Built with **Java 21 · Spring Boot 3.5 · PostgreSQL · JUnit 5 · k6**.

[![CI](https://github.com/<your-username>/ticket-booking-service/actions/workflows/ci.yml/badge.svg)](../../actions/workflows/ci.yml)

---

## ✨ Highlights

| Feature | How it works |
|---|---|
| **Seat holds with a TTL** | `POST /hold` places a hold on the seat row with an expiry time (default 5 min). One atomic conditional `UPDATE` means exactly one user wins. If the user doesn't confirm, the hold **expires on its own**. |
| **No double booking** | Confirmation locks the seat row, using **pessimistic** (`SELECT … FOR UPDATE`) or **optimistic** (`@Version`) locking (you choose in config). A `UNIQUE` constraint on the active booking is the last line of defence. |
| **Idempotency keys** | `POST /bookings` requires an `Idempotency-Key` header. A retried request gets the **original response back** and never creates a second booking, even when the retries arrive at the same time. |
| **Transactional outbox** | Booking events are written to an `outbox_events` table **in the same transaction** as the booking. A background dispatcher (`FOR UPDATE SKIP LOCKED`) delivers them to an idempotent notification consumer. |
| **Measured with k6** | Load tests hit the *same seat* with hundreds of concurrent users and check after every run that there are **zero double bookings**. |
| **Production touches** | Flyway migrations, RFC 7807 errors, Swagger UI, Actuator + Prometheus metrics, Java 21 virtual threads, graceful shutdown, stateless (scales horizontally). |

## 📊 Load test results (measured)

| Scenario | Concurrent users | Requests | Throughput | p95 latency | Double bookings |
|---|---:|---:|---:|---:|---:|
| 500 users fight over the **same seat** (hold → book → 2 idempotent retries) | 500 | 163,402 | **5,421 req/s** | 175 ms | **0** |
| 500 users **book the same seat directly** (pessimistic lock) | 500 | 63,055 | **2,067 req/s** | 736 ms | **0** |
| 500 users **book the same seat directly** (optimistic lock) | 500 | 71,225 | **2,328 req/s** | 646 ms | **0** |
| Realistic traffic over 26,000 seats (80% go for the 500 "best" seats) | 200 | 74,227 | **1,611 req/s** | 242 ms | **0** (6,360 bookings) |

> Measured on a single 4 vCPU / 16 GB VM, with the app, PostgreSQL 16 **and** k6 all on the same machine.
> Full details: [docs/LOAD_TEST_RESULTS.md](docs/LOAD_TEST_RESULTS.md).

**Resume line:** *Built a concurrent seat-booking service (Spring Boot, PostgreSQL) that sustained ~5,400 req/s with 500 concurrent users contending for the same seat and **zero double bookings**, using row-level locking, TTL seat holds, idempotency keys and a transactional outbox.*

## 🚀 Quick start

**Prerequisites:** JDK 21 and PostgreSQL 14+ (k6 only for load tests). Maven is **not** required, because the Maven wrapper is included.

```bash
# 1. create the database
psql -U postgres -c "CREATE DATABASE ticket_booking;"

# 2. run the tests (no database needed - they use in-memory H2)
./mvnw test

# 3. start the app (default DB: localhost:5432/ticket_booking, user postgres / postgres)
./mvnw spring-boot:run
```

Open **http://localhost:8080/swagger-ui.html**. A demo event (id `1`, 200 seats) is created automatically.

Full step-by-step guide for Windows, macOS and Linux: **[docs/SETUP_AND_RUN.md](docs/SETUP_AND_RUN.md)**.

### Try it with curl

```bash
# hold seat 1 of event 1
curl -X POST localhost:8080/api/v1/events/1/seats/1/hold \
     -H 'Content-Type: application/json' -d '{"userId":"alice"}'
# -> {"holdToken":"<TOKEN>","expiresAt":"..."}

# confirm (run it twice: the second call replays the same booking)
curl -i -X POST localhost:8080/api/v1/bookings \
     -H 'Content-Type: application/json' -H 'Idempotency-Key: my-key-1' \
     -d '{"eventId":1,"seatId":1,"userId":"alice","holdToken":"<TOKEN>"}'

# consistency report
curl localhost:8080/api/v1/events/1/stats
```

Or import [`postman/Ticket-Booking-Service.postman_collection.json`](postman/Ticket-Booking-Service.postman_collection.json) into Postman and run the requests top to bottom.

## 🧭 Booking flow

```
 Client                         Booking Service                          PostgreSQL
   │  POST /events/1/seats/7/hold   │                                         │
   ├───────────────────────────────►│ UPDATE seats SET hold… WHERE id=7       │
   │                                │   AND status='AVAILABLE'                │
   │                                │   AND (no active hold)  ───────────────►│ row lock → exactly 1 winner
   │◄── 201 {holdToken, expiresAt} ─┤                                         │
   │                                │                                         │
   │  POST /bookings                │ BEGIN                                   │
   │  Idempotency-Key: k1           │  INSERT idempotency_records(k1) ───────►│ duplicate key → replay
   ├───────────────────────────────►│  SELECT seat FOR UPDATE ───────────────►│ concurrent confirmers wait
   │                                │  check BOOKED? hold owner? expired?     │
   │                                │  UPDATE seat → BOOKED                   │
   │                                │  INSERT booking (UNIQUE active_seat_id) │
   │                                │  INSERT outbox_events                   │
   │◄── 201 booking ────────────────┤ COMMIT                                  │
   │                                │                                         │
   │                 OutboxDispatcher (every 1s, FOR UPDATE SKIP LOCKED)       │
   │                                ├──► NotificationService (idempotent) ───►│ notifications
```

## 📚 Documentation

| Doc | What's inside |
|---|---|
| [docs/SETUP_AND_RUN.md](docs/SETUP_AND_RUN.md) | Install, configure, run, test, load test, troubleshooting |
| [docs/API.md](docs/API.md) | Every endpoint with request/response examples and error codes |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Components, data model, package layout, scaling |
| [docs/CONCURRENCY_DESIGN.md](docs/CONCURRENCY_DESIGN.md) | Why it can't double-book: holds, locking, idempotency, outbox |
| [docs/LOAD_TEST_RESULTS.md](docs/LOAD_TEST_RESULTS.md) | k6 scenarios, how to run them, measured numbers |
| [CLAUDE.md](CLAUDE.md) | Project context for AI assistants / new contributors |

## 🗂️ Project structure

```
ticket-booking-service/
├── src/main/java/com/ticketbooking/
│   ├── config/        BookingProperties, OpenAPI, scheduling, demo seeder
│   ├── domain/        JPA entities: Event, Seat, Booking, IdempotencyRecord, OutboxEvent, Notification
│   ├── repository/    Spring Data repositories (locking queries live here)
│   ├── service/       SeatHoldService, BookingService, BookingTransactions, NotificationService
│   ├── job/           OutboxDispatcher, HousekeepingJob
│   ├── exception/     ApiException + error codes
│   └── web/           REST controllers, DTOs, RFC 7807 exception handler
├── src/main/resources/
│   ├── application.yml
│   └── db/migration/  Flyway SQL migrations
├── src/test/          JUnit 5 integration tests (concurrency, holds, idempotency, outbox, API)
├── load-test/         k6 scripts
├── postman/           Postman collection
└── docs/              Documentation
```

## ⚙️ Configuration

All settings can be overridden with environment variables:

| Variable | Default | Meaning |
|---|---|---|
| `DB_URL` | `jdbc:postgresql://localhost:5432/ticket_booking` | JDBC URL |
| `DB_USERNAME` / `DB_PASSWORD` | `postgres` / `postgres` | DB credentials |
| `DB_POOL_SIZE` | `30` | HikariCP max connections |
| `SERVER_PORT` | `8080` | HTTP port |
| `BOOKING_HOLD_TTL` | `5m` | How long a hold lasts |
| `BOOKING_LOCKING_STRATEGY` | `PESSIMISTIC` | `PESSIMISTIC` or `OPTIMISTIC` |
| `BOOKING_REQUIRE_HOLD` | `true` | Require a valid hold to book (set `false` for the direct-race load test) |
| `BOOKING_SEED_DEMO_DATA` | `true` | Create a demo event on an empty DB |
| `OUTBOX_POLL_INTERVAL` | `1s` | Outbox dispatcher interval |

## 🧪 Tests

```bash
./mvnw test
```

17 tests, including:
- **ConcurrentBookingTest**: 64 threads confirm the same seat, run under both locking strategies; exactly one succeeds.
- **SeatHoldTest**: 64 concurrent holds give 1 winner; expired holds are released; tokens are bound to their user.
- **IdempotencyTest**: replay, key reuse with a different body (422), 20 concurrent retries give 1 booking.
- **OutboxDispatcherTest**: the event is committed with the booking, and redelivery doesn't notify twice.
- **BookingApiFlowTest**: full REST lifecycle and error format.

Tests use in-memory H2 in PostgreSQL mode, so they need nothing installed. To run them against a real PostgreSQL, see [SETUP_AND_RUN.md](docs/SETUP_AND_RUN.md#6-run-the-tests).

## 📄 License

MIT. See [LICENSE](LICENSE).
