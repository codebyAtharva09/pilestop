/** What arrives on kohra/dash/incidents and kohra/dash/decisions (lambdas/shared/dash.ts), and how it is kept. */

export type Level = 'POSSIBLE' | 'CONFIRMED';
export type Incident = {
  incidentId: string;
  level: Level;
  status: 'OPEN' | 'CLOSED';
  corridorDir: string;
  chainageM: number;
  lat: number;
  lon: number;
  stoppedCount: number;
  sos: boolean;
  replay: boolean;
  ts: number;
};
export type Decision = {
  incidentId: string;
  device: string;
  ts: number;
  decision: 'ALLOW' | 'DENY';
  policies: string[];
  timeToHazardS: number | null;
  distanceM: number | null;
  replay: boolean;
};
export type Row = Decision & { count: number };
export type State = { incidents: Record<string, Incident>; rows: Row[] };

export const emptyState: State = { incidents: {}, rows: [] };
export const MAX_ROWS = 100;

const isNum = (v: unknown): v is number => typeof v === 'number' && Number.isFinite(v);
const isStr = (v: unknown): v is string => typeof v === 'string' && v.length > 0;

export function parseIncident(v: unknown): Incident | null {
  const o = v as Partial<Incident> | null;
  if (!o || !isStr(o.incidentId) || (o.level !== 'POSSIBLE' && o.level !== 'CONFIRMED')) return null;
  if ((o.status !== 'OPEN' && o.status !== 'CLOSED') || !isStr(o.corridorDir) || !isNum(o.lat) || !isNum(o.lon)) return null;
  return {
    incidentId: o.incidentId, level: o.level, status: o.status, corridorDir: o.corridorDir,
    chainageM: isNum(o.chainageM) ? o.chainageM : 0, lat: o.lat, lon: o.lon,
    stoppedCount: isNum(o.stoppedCount) ? o.stoppedCount : 1, sos: o.sos === true, replay: o.replay === true,
    ts: isNum(o.ts) ? o.ts : 0,
  };
}

export function parseDecision(v: unknown): Decision | null {
  const o = v as Partial<Decision> | null;
  if (!o || !isStr(o.incidentId) || !isStr(o.device) || !isNum(o.ts)) return null;
  if (o.decision !== 'ALLOW' && o.decision !== 'DENY') return null;
  if (!Array.isArray(o.policies) || !o.policies.every((p) => typeof p === 'string')) return null;
  return {
    incidentId: o.incidentId, device: o.device, ts: o.ts, decision: o.decision, policies: o.policies,
    timeToHazardS: isNum(o.timeToHazardS) ? o.timeToHazardS : null, distanceM: isNum(o.distanceM) ? o.distanceM : null,
    replay: o.replay === true,
  };
}

/** Events can arrive out of order: a closed incident stays closed, and CONFIRMED never goes back to POSSIBLE. */
export function addIncident(s: State, next: Incident): State {
  const cur = s.incidents[next.incidentId];
  if (cur) {
    if (cur.status === 'CLOSED') return s;
    if (next.status !== 'CLOSED' && cur.level === 'CONFIRMED' && next.level === 'POSSIBLE') return s;
  }
  return { ...s, incidents: { ...s.incidents, [next.incidentId]: next } };
}

const sameOutcome = (a: Decision, b: Decision) =>
  a.decision === b.decision && a.policies.join() === b.policies.join();

/** Targeting re-runs every 5 s, so a repeated outcome for a phone is one row with a count, not a flood. */
export function addDecision(s: State, d: Decision): State {
  const i = s.rows.findIndex((r) => r.incidentId === d.incidentId && r.device === d.device);
  if (i >= 0 && sameOutcome(s.rows[i], d)) {
    const rows = s.rows.slice();
    rows[i] = { ...d, ts: Math.max(d.ts, rows[i].ts), count: rows[i].count + 1 };
    return { ...s, rows };
  }
  return { ...s, rows: [{ ...d, count: 1 }, ...s.rows].slice(0, MAX_ROWS) };
}

const REASONS: Record<string, string> = {
  'P-PERMIT': 'behind the stop, in time to be warned',
  'F-DUPLICATE': 'already warned once',
  'F-WRONG-CARRIAGEWAY': 'not behind the stop on this carriageway',
  'F-AMBIGUOUS-ROAD': 'cannot tell which road',
  'F-OUTSIDE-CORRIDOR': 'off the supported corridor',
  'F-SOURCE-GPS': 'stopped phone had poor GPS',
  'F-RECIPIENT-GPS': 'this phone has poor GPS',
  'F-FOG-DRIVE-OFF': 'Fog Drive is off',
  'F-UNAVAILABLE': 'a check could not run, so nothing was sent',
  'SOURCE-GPS': 'stopped phone had poor GPS',
  'AMBIGUOUS-ROAD': 'cannot tell which road',
  'OUTSIDE-CORRIDOR': 'off the supported corridor',
  EXCLUDED: 'toll, fuel or rest area',
};

export function explain(d: Pick<Decision, 'decision' | 'policies'>): string {
  if (d.policies.length === 0) return d.decision === 'ALLOW' ? 'allowed' : 'too far to warn yet';
  return d.policies.map((p) => REASONS[p] ?? p).join('; ');
}
