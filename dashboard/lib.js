/* Pure helpers for the Kohra Alert dashboard. No DOM, so they run in the browser and in node --test. */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory();
  else root.KohraLib = factory();
})(typeof self !== 'undefined' ? self : this, function () {
  'use strict';

  const MIN_TRIALS = 50;
  const KMH = 1000 / 3600;

  // What each refusal means, in words a judge can read. Shown next to the count.
  const REASONS = {
    GPS_ACCURACY: 'GPS accuracy worse than 30 m: report ignored',
    STALE_FIX: 'Last GPS fix older than 10 s: report ignored',
    NO_ROAD_MATCH: 'Not on a known carriageway: no alert',
    ROAD_MATCH_UNCERTAIN: 'Could not tell which carriageway (parallel road, flyover, wrong heading): no alert',
    EXCLUSION_ZONE: 'Stop inside a toll plaza, fuel station or service area: normal, no alert',
    FOG_NOT_ARMED: 'Fog gate closed (no fog forecast and Fog Drive off): silent',
    POLICY_DENIED: 'Policy gate said no (e.g. already alerted, not behind the stop)',
    POLICY_UNAVAILABLE: 'Policy service unreachable: nothing sent (fails closed)',
    MALFORMED_REPORT: 'Report was not valid: ignored',
  };

  function fmtMs(ms) {
    if (ms === null || ms === undefined) return 'no data';
    return ms >= 1000 ? (ms / 1000).toFixed(1) + ' s' : Math.round(ms) + ' ms';
  }

  /** Text for the latency tiles. Never shows a number it has not measured. */
  function latencyTile(summary) {
    const n = summary && summary.n ? summary.n : 0;
    if (!n) return { p50: 'no data yet', p95: 'no data yet', note: 'No acknowledged alerts yet.', quotable: false };
    const quotable = n >= MIN_TRIALS;
    return {
      p50: fmtMs(summary.p50_ms),
      p95: fmtMs(summary.p95_ms),
      note: quotable ? `n = ${n} trials` : `n = ${n}: need ${MIN_TRIALS} trials before quoting these`,
      quotable,
    };
  }

  function groupRefusals(items) {
    const counts = {};
    for (const r of items || []) counts[r.reason] = (counts[r.reason] || 0) + 1;
    return Object.entries(counts)
      .map(([reason, count]) => ({ reason, count, meaning: REASONS[reason] || reason }))
      .sort((a, b) => b.count - a.count || a.reason.localeCompare(b.reason));
  }

  function haversine(a, b) {
    const R = 6371000, rad = (d) => (d * Math.PI) / 180;
    const dp = rad(b[0] - a[0]), dl = rad(b[1] - a[1]);
    const h = Math.sin(dp / 2) ** 2 + Math.cos(rad(a[0])) * Math.cos(rad(b[0])) * Math.sin(dl / 2) ** 2;
    return 2 * R * Math.asin(Math.sqrt(h));
  }

  /** [lat, lon] at a chainage (metres along a polyline of [lat, lon] points). */
  function pointAtChainage(points, chainage) {
    let walked = 0;
    for (let i = 0; i < points.length - 1; i++) {
      const seg = haversine(points[i], points[i + 1]);
      if (walked + seg >= chainage || i === points.length - 2) {
        const t = seg === 0 ? 0 : Math.max(0, Math.min(1, (chainage - walked) / seg));
        return [points[i][0] + t * (points[i + 1][0] - points[i][0]), points[i][1] + t * (points[i + 1][1] - points[i][1])];
      }
      walked += seg;
    }
    return points[points.length - 1];
  }

  /** Replay state at time t (seconds), from the simulator's decision log. */
  function stateAt(events, t) {
    const s = { level: null, alerts: [], skips: [], refusals: [], patrol: null, closed: null, stopDetectedAt: null, fogArmed: null };
    for (const e of events) {
      if (e.t > t) break;
      if (e.type === 'fog_gate') s.fogArmed = e.armed;
      else if (e.type === 'stop_detected') s.stopDetectedAt = e.t;
      else if (e.type === 'incident') s.level = e.level;
      else if (e.type === 'alert') s.alerts.push(e);
      else if (e.type === 'skip') s.skips.push(e);
      else if (e.type === 'refusal' || e.type === 'policy_denied') s.refusals.push(e);
      else if (e.type === 'patrol_message') s.patrol = e;
      else if (e.type === 'incident_closed') { s.closed = e; s.level = 'CLOSED'; }
    }
    return s;
  }

  /** Where each simulated vehicle is at time t: [{id, road_id, chainage, speed_kmh}] */
  function vehiclesAt(demo, t) {
    const out = [];
    const stop = demo.stopper;
    out.push({ id: stop.device_id, road_id: demo.road_id, chainage: stopperChainage(demo, t), speed_kmh: stopperSpeed(demo, t), stopper: true });
    for (const v of demo.vehicles) {
      let ch;
      if (v.arrive_at_tail_s !== undefined && v.arrive_at_tail_s !== null) {
        ch = demo.tail_chainage_m - v.speed_kmh * KMH * (v.arrive_at_tail_s - t);
        if (ch > demo.tail_chainage_m) continue;       // reached the queue: no longer tracked
      } else {
        ch = v.start_chainage_m + v.speed_kmh * KMH * t;
      }
      if (ch < 0) continue;
      out.push({ id: v.device_id, road_id: v.road_id, chainage: ch, speed_kmh: v.speed_kmh });
    }
    return out;
  }

  function stopperSpeed(demo, t) {
    const { speed_kmh, stop_at_s, decel_s } = demo.stopper;
    if (t < stop_at_s) return speed_kmh;
    if (t < stop_at_s + decel_s) return speed_kmh * (1 - (t - stop_at_s) / decel_s);
    return 0;
  }

  function stopperChainage(demo, t) {
    const { speed_kmh, stop_at_s, decel_s } = demo.stopper;
    const v = speed_kmh * KMH, brake = (v * decel_s) / 2, startBrake = demo.tail_chainage_m - brake;
    if (t < stop_at_s) return startBrake - v * (stop_at_s - t);
    if (t < stop_at_s + decel_s) { const dt = t - stop_at_s; return startBrake + v * dt - 0.5 * (v / decel_s) * dt * dt; }
    return demo.tail_chainage_m;
  }

  /** CSS class for an incident level, so colour is never the only signal (the label is shown too). */
  function levelClass(level) {
    return { POSSIBLE: 'lvl-possible', CONFIRMED: 'lvl-confirmed', CLOSED: 'lvl-closed' }[level] || 'lvl-none';
  }

  return { MIN_TRIALS, REASONS, fmtMs, latencyTile, groupRefusals, haversine, pointAtChainage, stateAt, vehiclesAt, stopperChainage, stopperSpeed, levelClass };
});
