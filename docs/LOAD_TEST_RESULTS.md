# Load Test Results (k6)

Real, measured numbers. Raw k6 summaries are in [`load-test/results/`](../load-test/results).

## Test environment

| | |
|---|---|
| Machine | 1 cloud VM, **4 vCPU, 16 GB RAM**, Linux |
| Runs on that one machine | the app **and** PostgreSQL 16 **and** k6 (all three compete for the same 4 CPUs) |
| App | `java -jar target/ticket-booking-service.jar`, JDK 21, default JVM flags, virtual threads on |
| Database | PostgreSQL 16, default config (`max_connections=100`), HikariCP pool = 30 |
| Date | 2026-12-10 |

These are conservative numbers. With k6 on a separate machine and a tuned PostgreSQL, throughput would be higher.

## Results

| # | Scenario | VUs | Duration | Requests | Throughput | Median | p95 | p99 | HTTP errors | Double bookings |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 1 | Same seat, hold → book → 2 idempotent retries | 500 | 30 s | 163,402 | **5,421 req/s** | 85 ms | 175 ms | 247 ms | 0 | **0** |
| 2 | Same seat, direct booking, **pessimistic** lock | 500 | 30 s | 63,055 | **2,067 req/s** | 158 ms | 736 ms | 1.57 s | 0 | **0** |
| 3 | Same seat, direct booking, **optimistic** lock | 500 | 30 s | 71,225 | **2,328 req/s** | 135 ms | 646 ms | 1.21 s | 0 | **0** |
| 4 | Realistic mix, 26,000 seats, ramp to 200 VUs | ≤200 | 45 s | 74,227 | **1,611 req/s** | 91 ms | 242 ms | 358 ms | 0 | **0** |

"HTTP errors" means anything other than `2xx` or the expected `409 Conflict`. A `409` is the *correct* answer for users who lose a race.

### 1. Same-seat contention, hold mode (`same-seat-contention.js`)

Every second a new seat becomes the target, and **all 500 VUs** try to hold it at once.

```
[consistency] contendedSeats<=31 bookedSeats=31 confirmedBookings=31 doubleBookedSeats=0
holds_won............: 31
holds_lost...........: 163,275     ← all got 409, none got a 5xx
bookings_confirmed...: 31
idempotent_replays...: 62          ← each winner retried twice with the same key, and got the same booking back
checks...............: 100% (65/65)
```

**31 seats contended → exactly 31 bookings.** Every retry returned the original booking id with `Idempotent-Replayed: true`.

### 2 & 3. Direct booking race (`MODE=direct`, app started with `BOOKING_REQUIRE_HOLD=false`)

No hold layer: all 500 VUs call `POST /bookings` for the same seat. **Every request reaches the database row lock**, so this is the hardest test for the locking code. Each request also writes an idempotency record that is rolled back on conflict.

| | Pessimistic | Optimistic |
|---|---:|---:|
| Booking requests | 63,055 | 71,225 |
| Confirmed | 31 | 31 |
| Rejected with 409 | 63,021 | 71,191 |
| Double bookings | 0 | 0 |

Optimistic was about 13% faster here. Losers never wait in the lock queue: they fail the version check and the retry quickly sees `BOOKED`. Pessimistic gives smoother behaviour when the winner's transaction is long. Both are correct.

### 4. Realistic throughput (`booking-throughput.js`)

Each iteration: `GET event` → hold a random seat → confirm. 80% of users pick from the 500 "best" seats, so there is a lot of real contention.

```
bookings_confirmed...: 6,360
seat_conflicts.......: 27,572
POST /hold      p95 = 231 ms   (threshold < 300 ms ✓)
POST /bookings  p95 = 287 ms   (threshold < 500 ms ✓)
[consistency] bookedSeats=6360 confirmedBookings=6360 doubleBookedSeats=0
```

## How correctness is verified

Each script's `teardown()` calls `GET /api/v1/events/{id}/stats`, which runs:

```sql
SELECT count(*) FROM (
  SELECT seat_id FROM bookings WHERE event_id = ? AND status = 'CONFIRMED'
  GROUP BY seat_id HAVING count(*) > 1) dup;
```

The result is fed into a k6 metric with the threshold `double_booked_seats: count==0`. **If it is ever non-zero, k6 exits with a failure code.** There is also a threshold `unexpected_responses: count==0`, which catches any 5xx.

## Reproduce

```bash
# terminal 1
java -jar target/ticket-booking-service.jar

# terminal 2
k6 run -e VUS=500 -e DURATION=30s --summary-export=load-test/results/same-seat-hold.json load-test/same-seat-contention.js
k6 run --summary-export=load-test/results/throughput.json load-test/booking-throughput.js

# direct race: restart the app with BOOKING_REQUIRE_HOLD=false (optionally BOOKING_LOCKING_STRATEGY=OPTIMISTIC)
k6 run -e MODE=direct -e VUS=500 -e DURATION=30s load-test/same-seat-contention.js
```

| Script variable | Default | Meaning |
|---|---|---|
| `BASE_URL` | `http://localhost:8080` | Target |
| `VUS` | `500` | Concurrent users (contention script) |
| `DURATION` | `30s` | Test length (contention script) |
| `WINDOW_MS` | `1000` | How long each seat stays the target |
| `MODE` | `hold` | `hold` or `direct` |
| `PEAK_VUS` | `200` | Peak users (throughput script) |

## Resume-ready summary

> Built a concurrent seat-booking backend (Java 21, Spring Boot, PostgreSQL). It sustained **5,400+ req/s with 500 concurrent users contending for the same seat** and **zero double bookings** across 370,000+ requests, using row-level pessimistic/optimistic locking, TTL-based seat holds, idempotency keys and a transactional outbox. Verified with k6 load tests and JUnit concurrency tests.
