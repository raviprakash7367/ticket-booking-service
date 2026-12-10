// ---------------------------------------------------------------------------
// SAME-SEAT CONTENTION TEST
// Many virtual users hammer the SAME seat at the SAME moment. Every WINDOW_MS
// a new seat becomes the target, so the test produces many independent races.
//
// MODE=hold   (default) every VU tries to hold the seat; the winner confirms the
//             booking and then RETRIES the confirm with the same Idempotency-Key
//             (simulating client retries) - the retries must not create bookings.
// MODE=direct every VU calls POST /bookings directly for the seat, so all of them
//             reach the database row lock. Start the app with BOOKING_REQUIRE_HOLD=false.
//
// Pass criteria (thresholds): zero double-booked seats, zero 5xx responses,
// exactly one confirmed booking per contended seat.
//
//   k6 run load-test/same-seat-contention.js
//   k6 run -e VUS=1000 -e DURATION=60s load-test/same-seat-contention.js
//   k6 run -e MODE=direct load-test/same-seat-contention.js
// ---------------------------------------------------------------------------
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import { book, createEvent, holdSeat, stats, uuid } from './lib.js';

const MODE = __ENV.MODE || 'hold';
const VUS = parseInt(__ENV.VUS || '500', 10);
const DURATION = __ENV.DURATION || '30s';
const WINDOW_MS = parseInt(__ENV.WINDOW_MS || '1000', 10);

const holdsWon = new Counter('holds_won');
const holdsLost = new Counter('holds_lost');
const bookingsConfirmed = new Counter('bookings_confirmed');
const bookingsRejected = new Counter('bookings_rejected');
const idempotentReplays = new Counter('idempotent_replays');
const unexpected = new Counter('unexpected_responses');
const doubleBookings = new Counter('double_booked_seats');

export const options = {
  scenarios: {
    contention: { executor: 'constant-vus', vus: VUS, duration: DURATION },
  },
  thresholds: {
    double_booked_seats: ['count==0'],     // the whole point
    unexpected_responses: ['count==0'],    // no 5xx / unknown codes
    checks: ['rate==1.0'],
  },
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

export function setup() {
  const { eventId, seatIds } = createEvent(`Contention-${MODE}`, 26, 100); // 2600 seats
  return { eventId, seatIds, startedAt: Date.now() };
}

export default function (data) {
  const window = Math.floor((Date.now() - data.startedAt) / WINDOW_MS);
  const seatId = data.seatIds[window % data.seatIds.length];
  const userId = `vu-${__VU}-${__ITER}`;

  if (MODE === 'direct') {
    const res = book(data.eventId, seatId, userId, null, uuid());
    record(res, bookingsConfirmed, bookingsRejected);
    return;
  }

  const hold = holdSeat(data.eventId, seatId, userId);
  if (hold.status === 201) {
    holdsWon.add(1);
    const key = uuid();
    const token = hold.json('holdToken');
    const first = book(data.eventId, seatId, userId, token, key);
    record(first, bookingsConfirmed, bookingsRejected);
    // client "retries" twice with the same key -> must replay, never re-book
    for (let i = 0; i < 2; i++) {
      const retry = book(data.eventId, seatId, userId, token, key);
      const ok = check(retry, {
        'retry replays same booking': (r) => r.status === 201
          && r.headers['Idempotent-Replayed'] === 'true'
          && r.json('id') === first.json('id'),
      });
      if (ok) idempotentReplays.add(1);
    }
  } else if (hold.status === 409) {
    holdsLost.add(1);
  } else {
    unexpected.add(1);
  }
}

function record(res, ok, rejected) {
  if (res.status === 201) ok.add(1);
  else if (res.status === 409) rejected.add(1);
  else unexpected.add(1);
}

export function teardown(data) {
  const s = stats(data.eventId);
  const contendedSeats = Math.min(data.seatIds.length,
    Math.floor((Date.now() - data.startedAt) / WINDOW_MS) + 1);
  doubleBookings.add(s.doubleBookedSeats);
  console.log(`[consistency] event=${s.eventId} contendedSeats<=${contendedSeats} bookedSeats=${s.bookedSeats} `
    + `confirmedBookings=${s.confirmedBookings} doubleBookedSeats=${s.doubleBookedSeats}`);
  check(s, {
    'zero double bookings': (x) => x.doubleBookedSeats === 0,
    'one booking per booked seat': (x) => x.confirmedBookings === x.bookedSeats,
    'at most one booking per contended seat': (x) => x.confirmedBookings <= contendedSeats,
  });
}
