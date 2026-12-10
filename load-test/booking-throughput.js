// ---------------------------------------------------------------------------
// THROUGHPUT TEST - realistic traffic over a large seat map.
// Each iteration: view seat map page -> pick a random seat -> hold -> confirm.
// Many users collide on popular seats, the rest succeed. Measures RPS and latency
// of the full flow and verifies zero double bookings at the end.
//
//   k6 run load-test/booking-throughput.js
//   k6 run -e PEAK_VUS=400 load-test/booking-throughput.js
// ---------------------------------------------------------------------------
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import { BASE_URL, book, createEvent, holdSeat, stats, uuid } from './lib.js';

const PEAK = parseInt(__ENV.PEAK_VUS || '200', 10);

const bookingsConfirmed = new Counter('bookings_confirmed');
const seatConflicts = new Counter('seat_conflicts');
const unexpected = new Counter('unexpected_responses');
const doubleBookings = new Counter('double_booked_seats');

export const options = {
  scenarios: {
    ramp: {
      executor: 'ramping-vus',
      startVUs: 10,
      stages: [
        { duration: '10s', target: PEAK },
        { duration: '30s', target: PEAK },
        { duration: '5s', target: 0 },
      ],
    },
  },
  thresholds: {
    double_booked_seats: ['count==0'],
    unexpected_responses: ['count==0'],
    'http_req_duration{name:POST /bookings}': ['p(95)<500'],
    'http_req_duration{name:POST /hold}': ['p(95)<300'],
  },
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

export function setup() {
  return createEvent('Throughput', 26, 1000); // 26,000 seats
}

export default function (data) {
  const userId = `user-${__VU}-${__ITER}`;
  // 80% of users want one of the "best" 500 seats -> real contention
  const pool = Math.random() < 0.8 ? 500 : data.seatIds.length;
  const seatId = data.seatIds[Math.floor(Math.random() * pool)];

  http.get(`${BASE_URL}/api/v1/events/${data.eventId}`, { tags: { name: 'GET /event' } });

  const hold = holdSeat(data.eventId, seatId, userId);
  if (hold.status === 409) { seatConflicts.add(1); return; }
  if (hold.status !== 201) { unexpected.add(1); return; }

  const res = book(data.eventId, seatId, userId, hold.json('holdToken'), uuid());
  if (res.status === 201) bookingsConfirmed.add(1);
  else if (res.status === 409) seatConflicts.add(1);
  else unexpected.add(1);
}

export function teardown(data) {
  const s = stats(data.eventId);
  doubleBookings.add(s.doubleBookedSeats);
  console.log(`[consistency] bookedSeats=${s.bookedSeats} confirmedBookings=${s.confirmedBookings} `
    + `doubleBookedSeats=${s.doubleBookedSeats}`);
  check(s, { 'zero double bookings': (x) => x.doubleBookedSeats === 0 });
}
