# Setup & Run Guide

Everything you need to go from a fresh machine to a running service, passing tests and load test results.

- [1. Prerequisites](#1-prerequisites)
- [2. Get the code](#2-get-the-code)
- [3. Create the database](#3-create-the-database)
- [4. Configure (optional)](#4-configure-optional)
- [5. Run the application](#5-run-the-application)
- [6. Run the tests](#6-run-the-tests)
- [7. Try the API](#7-try-the-api)
- [8. Run the load tests (k6)](#8-run-the-load-tests-k6)
- [9. Monitoring](#9-monitoring)
- [10. Troubleshooting](#10-troubleshooting)
- [11. Push to GitHub](#11-push-to-github)

---

## 1. Prerequisites

| Tool | Version | Needed for |
|---|---|---|
| JDK | **21** | building & running |
| PostgreSQL | 14 or newer (16 recommended) | running the app |
| k6 | any recent | load tests only |
| Maven | *not needed* | the Maven wrapper `./mvnw` downloads it |

### Install JDK 21

- **Windows**: install [Eclipse Temurin 21](https://adoptium.net/) (`.msi`), and tick "Set JAVA_HOME".
- **macOS**: `brew install openjdk@21`
- **Ubuntu/Debian**: `sudo apt install openjdk-21-jdk`

Check: `java -version` should print `21.x`.

### Install PostgreSQL

- **Windows**: the [EDB installer](https://www.postgresql.org/download/windows/). Remember the password you set for the `postgres` user.
- **macOS**: `brew install postgresql@16 && brew services start postgresql@16`
- **Ubuntu/Debian**: `sudo apt install postgresql && sudo systemctl start postgresql`

### Install k6 (load testing only)

- **Windows**: `winget install k6 --source winget` (or `choco install k6`)
- **macOS**: `brew install k6`
- **Linux**: see https://grafana.com/docs/k6/latest/set-up/install-k6/

## 2. Get the code

```bash
git clone https://github.com/raviprakash7367/ticket-booking-service.git
cd ticket-booking-service
```

## 3. Create the database

The app expects a database called `ticket_booking`. Flyway creates all the tables automatically on first start.

```bash
psql -U postgres -c "CREATE DATABASE ticket_booking;"
```

Or run the helper script, which also creates a dedicated user:

```bash
psql -U postgres -f scripts/create-database.sql
```

> On Linux you may need `sudo -u postgres psql ...`.
> If your `postgres` user has a different password, see step 4.

## 4. Configure (optional)

Defaults (in `src/main/resources/application.yml`):

```
DB_URL=jdbc:postgresql://localhost:5432/ticket_booking
DB_USERNAME=postgres
DB_PASSWORD=postgres
```

Override with environment variables:

```bash
# macOS / Linux
export DB_PASSWORD=mySecret
export BOOKING_HOLD_TTL=2m
```

```powershell
# Windows PowerShell
$env:DB_PASSWORD="mySecret"
```

All options are listed in the [README](../README.md#️-configuration).

## 5. Run the application

**Option A: run from source (development)**

```bash
./mvnw spring-boot:run          # macOS / Linux
mvnw.cmd spring-boot:run        # Windows
```

**Option B: build a jar and run it (production-like)**

```bash
./mvnw clean package -DskipTests
java -jar target/ticket-booking-service.jar
```

You should see:

```
Started TicketBookingApplication in 4.7 seconds
Seeded demo event id=1 with 200 seats
```

Check it is healthy:

```bash
curl http://localhost:8080/actuator/health
# {"status":"UP", ...}
```

| URL | What |
|---|---|
| http://localhost:8080/swagger-ui.html | Interactive API docs |
| http://localhost:8080/v3/api-docs | OpenAPI JSON |
| http://localhost:8080/actuator/health | Health check |
| http://localhost:8080/actuator/prometheus | Metrics |

## 6. Run the tests

```bash
./mvnw test
```

Tests use an **in-memory H2 database in PostgreSQL mode**, so they need nothing installed and run in CI out of the box. Expected result: `Tests run: 17, Failures: 0, Errors: 0`.

**Run the same tests against real PostgreSQL** (recommended before you quote concurrency results):

```bash
psql -U postgres -c "CREATE DATABASE ticket_booking_test;"
./mvnw test \
  -Dspring.datasource.url=jdbc:postgresql://localhost:5432/ticket_booking_test \
  -Dspring.datasource.username=postgres \
  -Dspring.datasource.password=postgres
```

Run a single test class:

```bash
./mvnw test -Dtest=ConcurrentBookingTest
```

## 7. Try the API

**Postman:** import `postman/Ticket-Booking-Service.postman_collection.json` and run the folders in order. The requests save `holdToken`, `bookingId` and other values into collection variables automatically.

**curl:**

```bash
B=http://localhost:8080/api/v1

# seat map
curl "$B/events/1/seats?status=AVAILABLE"

# hold seat 5
curl -X POST $B/events/1/seats/5/hold -H 'Content-Type: application/json' -d '{"userId":"alice"}'

# confirm (replace TOKEN)
curl -i -X POST $B/bookings \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: 6f1c-demo' \
  -d '{"eventId":1,"seatId":5,"userId":"alice","holdToken":"TOKEN"}'

# notifications produced by the outbox (after about 1 second)
curl "$B/notifications?userId=alice"
```

The full API reference is in [API.md](API.md).

## 8. Run the load tests (k6)

Start the app first (step 5). Results are written to `load-test/results/`.

**1. Same-seat contention (hold → book → idempotent retries)**

```bash
k6 run load-test/same-seat-contention.js
k6 run -e VUS=500 -e DURATION=30s --summary-export=load-test/results/same-seat-hold.json load-test/same-seat-contention.js
```

**2. Direct booking race (every request reaches the DB row lock)**

Restart the app with holds not required:

```bash
BOOKING_REQUIRE_HOLD=false java -jar target/ticket-booking-service.jar
# optional: BOOKING_LOCKING_STRATEGY=OPTIMISTIC
k6 run -e MODE=direct load-test/same-seat-contention.js
```

**3. Realistic throughput**

Restart the app normally, then:

```bash
k6 run load-test/booking-throughput.js
```

All scripts fail (non-zero exit) if any seat is double-booked or any unexpected status code (such as a 5xx) is returned. How to read the output: [LOAD_TEST_RESULTS.md](LOAD_TEST_RESULTS.md).

**Tips for higher numbers:** run k6 on a different machine from the app, and raise PostgreSQL `max_connections` (≥ 200) if you raise `DB_POOL_SIZE` or run several app instances.

## 9. Monitoring

Custom metrics are exposed at `/actuator/prometheus`:

| Metric | Meaning |
|---|---|
| `booking_requests_total{result="confirmed|conflict|replayed|cancelled"}` | Booking outcomes |
| `booking_seat_holds_total{result="success|conflict"}` | Hold outcomes |
| `booking_confirm_duration_seconds` | Time spent in the confirm transaction |
| `http_server_requests_seconds` | Standard HTTP latency histograms |

## 10. Troubleshooting

| Problem | Fix |
|---|---|
| `Connection refused` to 5432 | PostgreSQL isn't running. Start it (`brew services start postgresql@16` or `sudo systemctl start postgresql`). |
| `password authentication failed` | Set `DB_USERNAME` / `DB_PASSWORD` to match your PostgreSQL user. |
| `database "ticket_booking" does not exist` | Run step 3. |
| `Port 8080 already in use` | `SERVER_PORT=8081 ./mvnw spring-boot:run` |
| `./mvnw: Permission denied` | `chmod +x mvnw` |
| `release version 21 not supported` | `JAVA_HOME` points to an older JDK. Point it at JDK 21. |
| `Schema validation: missing table` | Flyway didn't run. Check the DB user can create tables, or drop and recreate the DB. |
| Load test shows `too many clients` | Raise PostgreSQL `max_connections` or lower `DB_POOL_SIZE`. |

## 11. Push to GitHub

```bash
git init
git add .
git commit -m "Concurrent ticket booking service"
git branch -M main
git remote add origin https://github.com/raviprakash7367/ticket-booking-service.git
git push -u origin main
```

Then replace `raviprakash7367` in `README.md` (CI badge) and in this file. GitHub Actions (`.github/workflows/ci.yml`) runs the tests on every push.
