const { test } = require('node:test');
const assert = require('node:assert/strict');
const L = require('../lib.js');

test('latency tiles never show a number that was not measured', () => {
  assert.equal(L.latencyTile({ n: 0, p50_ms: null, p95_ms: null }).p95, 'no data yet');
  assert.equal(L.latencyTile(undefined).quotable, false);
});

test('fewer than 50 trials are flagged as not quotable', () => {
  const t = L.latencyTile({ n: 12, p50_ms: 1400, p95_ms: 2900 });
  assert.equal(t.quotable, false);
  assert.match(t.note, /need 50/);
  assert.equal(t.p95, '2.9 s');
  assert.equal(L.latencyTile({ n: 50, p50_ms: 900, p95_ms: 1800 }).quotable, true);
});

test('fmtMs', () => {
  assert.equal(L.fmtMs(850), '850 ms');
  assert.equal(L.fmtMs(2300), '2.3 s');
  assert.equal(L.fmtMs(null), 'no data');
});

test('refusals are grouped, sorted and explained', () => {
  const g = L.groupRefusals([{ reason: 'STALE_FIX' }, { reason: 'GPS_ACCURACY' }, { reason: 'GPS_ACCURACY' }, { reason: 'NEW_ONE' }]);
  assert.deepEqual(g.map((x) => [x.reason, x.count]), [['GPS_ACCURACY', 2], ['NEW_ONE', 1], ['STALE_FIX', 1]]);
  assert.match(g[0].meaning, /30 m/);
  assert.equal(g[1].meaning, 'NEW_ONE');
});

test('point at chainage walks along the polyline', () => {
  const line = [[28.0, 77.0], [28.1, 77.0], [28.2, 77.0]];
  const p = L.pointAtChainage(line, 5560);
  assert.ok(Math.abs(p[0] - 28.05) < 0.001);
  assert.deepEqual(L.pointAtChainage(line, 1e9).map((x) => Math.round(x * 10) / 10), [28.2, 77.0]);
});

const EVENTS = [
  { t: 0, type: 'fog_gate', armed: true },
  { t: 24, type: 'stop_detected' },
  { t: 24, type: 'incident', level: 'POSSIBLE' },
  { t: 24, type: 'alert', device: 'phone-b', distance_m: 700 },
  { t: 24, type: 'skip', device: 'opposite-1', reason: 'NOT_SAME_CARRIAGEWAY' },
  { t: 60, type: 'incident', level: 'CONFIRMED' },
  { t: 200, type: 'incident_closed', reason: 'TIMEOUT' },
];

test('replay state before, during and after the incident', () => {
  assert.equal(L.stateAt(EVENTS, 10).level, null);
  const mid = L.stateAt(EVENTS, 30);
  assert.equal(mid.level, 'POSSIBLE');
  assert.equal(mid.alerts.length, 1);
  assert.equal(mid.skips[0].reason, 'NOT_SAME_CARRIAGEWAY');
  assert.equal(L.stateAt(EVENTS, 100).level, 'CONFIRMED');
  assert.equal(L.stateAt(EVENTS, 300).level, 'CLOSED');
});

const DEMO = {
  road_id: 'agra-bound', tail_chainage_m: 6000,
  stopper: { device_id: 'phone-a', speed_kmh: 75, stop_at_s: 20, decel_s: 4 },
  vehicles: [
    { device_id: 'phone-b', road_id: 'agra-bound', speed_kmh: 70, arrive_at_tail_s: 60 },
    { device_id: 'opposite-1', road_id: 'delhi-bound', speed_kmh: 70, start_chainage_m: 5000 },
  ],
};

test('stopper ends exactly at the tail and stands still', () => {
  assert.ok(Math.abs(L.stopperChainage(DEMO, 24) - 6000) < 1e-6);
  assert.equal(L.stopperSpeed(DEMO, 30), 0);
  assert.equal(L.stopperSpeed(DEMO, 0), 75);
});

test('vehicle behind approaches the tail and stops being tracked on arrival', () => {
  const at24 = L.vehiclesAt(DEMO, 24).find((v) => v.id === 'phone-b');
  assert.ok(Math.abs(6000 - at24.chainage - 700) < 5);        // about 700 m behind at t=24
  assert.equal(L.vehiclesAt(DEMO, 61).find((v) => v.id === 'phone-b'), undefined);
});

test('level classes', () => {
  assert.equal(L.levelClass('CONFIRMED'), 'lvl-confirmed');
  assert.equal(L.levelClass(undefined), 'lvl-none');
});
