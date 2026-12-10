# API Reference

Base URL: `http://localhost:8080` · All bodies are JSON · Interactive docs: `/swagger-ui.html`

> **Authentication** is out of scope for this project: the caller passes `userId` explicitly. In production this would come from a JWT or session (see [ARCHITECTURE.md](ARCHITECTURE.md#limitations--next-steps)).

## Endpoints at a glance

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/api/v1/events` | Create an event with its seat map |
| `GET` | `/api/v1/events` | List events (paged) |
| `GET` | `/api/v1/events/{eventId}` | Get one event |
| `GET` | `/api/v1/events/{eventId}/seats?status=` | Seat map with live status |
| `GET` | `/api/v1/events/{eventId}/stats` | Consistency report (double bookings) |
| `POST` | `/api/v1/events/{eventId}/seats/{seatId}/hold` | Hold a seat (TTL) |
| `DELETE` | `/api/v1/events/{eventId}/seats/{seatId}/hold?holdToken=` | Release a hold early |
| `POST` | `/api/v1/bookings` | Confirm a booking (**requires `Idempotency-Key`**) |
| `GET` | `/api/v1/bookings/{bookingId}` | Get a booking |
| `GET` | `/api/v1/bookings?userId=` | A user's bookings |
| `POST` | `/api/v1/bookings/{bookingId}/cancel` | Cancel a booking |
| `GET` | `/api/v1/notifications?userId=` | Notifications produced from the outbox |
| `GET` | `/actuator/health`, `/actuator/prometheus` | Ops |

---

## Events

### Create event: `POST /api/v1/events`

Creates the event and `rows × seatsPerRow` seats (rows are labelled `A`, `B`, …).

```json
{
  "name": "Rock Night",
  "venue": "City Arena",
  "startsAt": "2030-01-01T20:00:00Z",
  "rows": 10,
  "seatsPerRow": 20,
  "price": 49.99
}
```

| Field | Rules |
|---|---|
| `name`, `venue` | required, ≤ 200 chars |
| `startsAt` | required, ISO-8601 instant |
| `rows` | 1–26 |
| `seatsPerRow` | 1–1000 |
| `price` | ≥ 0 |

**201 Created**

```json
{ "id": 2, "name": "Rock Night", "venue": "City Arena", "startsAt": "2030-01-01T20:00:00Z", "totalSeats": 200 }
```

### List events: `GET /api/v1/events?page=0&size=20`

Returns a Spring `Page` (`content`, `totalElements`, `totalPages`, …), sorted by `startsAt`.

### Get event: `GET /api/v1/events/{eventId}`

Returns the same shape as create. **404** `EVENT_NOT_FOUND`.

### Seat map: `GET /api/v1/events/{eventId}/seats`

Optional filter: `?status=AVAILABLE|HELD|BOOKED`.

```json
[
  { "id": 1, "eventId": 1, "label": "A1", "row": "A", "number": 1, "price": 49.99, "status": "BOOKED" },
  { "id": 2, "eventId": 1, "label": "A2", "row": "A", "number": 2, "price": 49.99, "status": "HELD",
    "holdExpiresAt": "2026-12-10T20:09:02Z" },
  { "id": 3, "eventId": 1, "label": "A3", "row": "A", "number": 3, "price": 49.99, "status": "AVAILABLE" }
]
```

`HELD` is computed live: a seat whose hold has expired shows as `AVAILABLE` straight away.

### Stats: `GET /api/v1/events/{eventId}/stats`

```json
{
  "eventId": 1, "totalSeats": 200, "availableSeats": 197, "heldSeats": 2,
  "bookedSeats": 1, "confirmedBookings": 1, "doubleBookedSeats": 0
}
```

`doubleBookedSeats` counts seats with more than one `CONFIRMED` booking. **It must always be 0**, and the load tests assert this.

---

## Seat holds

### Hold a seat: `POST /api/v1/events/{eventId}/seats/{seatId}/hold`

```json
{ "userId": "alice" }
```

**201 Created**

```json
{
  "eventId": 1, "seatId": 5, "userId": "alice",
  "holdToken": "deeaff43-3257-4d5d-ab6c-b5253b7612b1",
  "expiresAt": "2026-12-10T20:09:02.254Z"
}
```

- The hold lasts `BOOKING_HOLD_TTL` (default 5 minutes), then the seat is free again **automatically**.
- If the same user holds again, the hold is refreshed with a new token and expiry.
- The `holdToken` is bound to that `userId`, so a stolen token is useless to anyone else.

| Status | code | When |
|---|---|---|
| 409 | `SEAT_UNAVAILABLE` | Another user holds the seat |
| 409 | `SEAT_ALREADY_BOOKED` | Seat is booked |
| 404 | `SEAT_NOT_FOUND` | Seat doesn't exist or belongs to another event |

### Release a hold: `DELETE /api/v1/events/{eventId}/seats/{seatId}/hold?holdToken={token}`

**204 No Content** · **404** `HOLD_NOT_FOUND` if the token doesn't match an active hold.

---

## Bookings

### Confirm: `POST /api/v1/bookings`

Headers:

| Header | Required | Notes |
|---|---|---|
| `Idempotency-Key` | **yes** | 1–100 chars. Use a fresh UUID per booking *attempt* and reuse it for retries of that attempt. |
| `Content-Type` | yes | `application/json` |

```json
{
  "eventId": 1,
  "seatId": 5,
  "userId": "alice",
  "holdToken": "deeaff43-3257-4d5d-ab6c-b5253b7612b1"
}
```

**201 Created**

Response headers: `Location: /api/v1/bookings/{id}`, `Idempotent-Replayed: false`

```json
{
  "id": "fe566bd1-b648-4665-b6c4-fc97c45ef926",
  "eventId": 1, "seatId": 5, "userId": "alice",
  "status": "CONFIRMED", "amount": 49.99,
  "createdAt": "2026-12-10T20:04:02.329Z"
}
```

**Retries:** sending the same key and the same body again returns the **same** response with `Idempotent-Replayed: true`. No new booking is created. This holds even if the retries arrive at the same moment.

| Status | code | When |
|---|---|---|
| 400 | `IDEMPOTENCY_KEY_MISSING` | Header missing, blank or > 100 chars |
| 400 | `VALIDATION_FAILED` | Body invalid |
| 404 | `SEAT_NOT_FOUND` | Seat doesn't exist or belongs to another event |
| 409 | `SEAT_ALREADY_BOOKED` | Someone else booked it first |
| 409 | `HOLD_INVALID` | No hold, hold expired, or hold belongs to another user |
| 409 | `SEAT_UNAVAILABLE` | (hold not required mode) seat is held by someone else, or optimistic retries exhausted |
| 409 | `REQUEST_IN_PROGRESS` | Same key still being processed after 5 s |
| 422 | `IDEMPOTENCY_KEY_REUSED` | Same key used before with a **different** body |

Failed attempts (4xx) are **not** stored, so retrying a failed request evaluates it again.

### Get: `GET /api/v1/bookings/{bookingId}`

**200** booking · **404** `BOOKING_NOT_FOUND`.

### List by user: `GET /api/v1/bookings?userId=alice`

Newest first.

### Cancel: `POST /api/v1/bookings/{bookingId}/cancel`

```json
{ "userId": "alice" }
```

**200** booking with `"status": "CANCELLED"` and `cancelledAt`. The seat becomes `AVAILABLE` again.

| Status | code | When |
|---|---|---|
| 403 | `FORBIDDEN` | Booking belongs to another user |
| 404 | `BOOKING_NOT_FOUND` | |
| 409 | `BOOKING_ALREADY_CANCELLED` | |

---

## Notifications

### `GET /api/v1/notifications?userId=alice`

```json
[
  {
    "id": "1eca0cd9-43ec-4b23-aa33-f6c11c78b732",
    "userId": "alice",
    "type": "BookingConfirmed",
    "message": "Your booking fe566bd1-... for seat A1 is confirmed. Amount: 49.99",
    "createdAt": "2026-12-10T20:04:02.708Z"
  }
]
```

Produced asynchronously (about 1 s) by the outbox dispatcher from `BookingConfirmed` / `BookingCancelled` events.

---

## Error format (RFC 7807)

Every error is `application/problem+json` and includes a machine-readable `code`:

```json
{
  "type": "about:blank",
  "title": "Conflict",
  "status": 409,
  "detail": "Seat A1 is currently held by another user",
  "instance": "/api/v1/events/1/seats/1/hold",
  "code": "SEAT_UNAVAILABLE"
}
```

## Outbox event payload

Stored in `outbox_events.payload`:

```json
{
  "eventType": "BookingConfirmed",
  "bookingId": "fe566bd1-b648-4665-b6c4-fc97c45ef926",
  "eventId": 1, "seatId": 1, "seatLabel": "A1",
  "userId": "alice", "amount": 49.99,
  "occurredAt": "2026-12-10T20:04:02.329Z"
}
```
