// Shared helpers for the k6 load tests.
import http from 'k6/http';

export const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
export const JSON_HEADERS = { 'Content-Type': 'application/json' };

// 409 Conflict is the CORRECT answer for users who lose a race, so don't count it as a failure.
http.setResponseCallback(http.expectedStatuses({ min: 200, max: 299 }, 409));

/** Creates a brand-new event so every test run starts from a clean seat map. */
export function createEvent(name, rows, seatsPerRow) {
  const res = http.post(`${BASE_URL}/api/v1/events`, JSON.stringify({
    name: `${name} ${new Date().toISOString()}`,
    venue: 'Load Test Arena',
    startsAt: '2030-01-01T20:00:00Z',
    rows,
    seatsPerRow,
    price: 50.0,
  }), { headers: JSON_HEADERS });
  if (res.status !== 201) {
    throw new Error(`Could not create event: ${res.status} ${res.body}`);
  }
  const event = res.json();
  const seats = http.get(`${BASE_URL}/api/v1/events/${event.id}/seats`).json();
  return { eventId: event.id, seatIds: seats.map((s) => s.id) };
}

export function holdSeat(eventId, seatId, userId) {
  return http.post(`${BASE_URL}/api/v1/events/${eventId}/seats/${seatId}/hold`,
    JSON.stringify({ userId }), { headers: JSON_HEADERS, tags: { name: 'POST /hold' } });
}

export function book(eventId, seatId, userId, holdToken, idempotencyKey) {
  return http.post(`${BASE_URL}/api/v1/bookings`,
    JSON.stringify({ eventId, seatId, userId, holdToken }),
    { headers: { ...JSON_HEADERS, 'Idempotency-Key': idempotencyKey }, tags: { name: 'POST /bookings' } });
}

export function stats(eventId) {
  return http.get(`${BASE_URL}/api/v1/events/${eventId}/stats`).json();
}

export function uuid() {
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0;
    return (c === 'x' ? r : (r & 0x3) | 0x8).toString(16);
  });
}
