/**
 * One JSON line per event, written to stdout (CloudWatch Logs). Logging is for tracing an incident, so it carries
 * ids, reasons and counts, never coordinates and never a whole device id. It can never throw: a logging failure
 * must not be able to stop an alert.
 */
const shortId = (v: string) => (v.length > 8 ? `...${v.slice(-6)}` : v);
const MAX_STRING = 120;                 // a malformed message must not be able to fill the log
const DROPPED = new Set(['lat', 'lon', 'latitude', 'longitude', 'trace', 'recent']);
const DEVICE_KEYS = new Set(['deviceId', 'device']);

export function safeFields(fields: Record<string, unknown>): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(fields)) {
    if (DROPPED.has(k)) continue;
    out[k] = DEVICE_KEYS.has(k) && typeof v === 'string' ? shortId(v) : typeof v === 'string' && v.length > MAX_STRING ? `${v.slice(0, MAX_STRING)}…` : v;
  }
  return out;
}

export function logEvent(
  evt: string,
  fields: Record<string, unknown> = {},
  sink: (line: string) => void = (l) => { if (process.env.KOHRA_QUIET !== '1') console.log(l); },
  now: () => number = Date.now,
): void {
  try {
    sink(JSON.stringify({ evt, ts: now(), ...safeFields(fields) }));
  } catch {
    /* never let logging break the caller */
  }
}
