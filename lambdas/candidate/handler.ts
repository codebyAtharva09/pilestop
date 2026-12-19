import { createHash } from 'crypto';
import { DEFAULTS, INCIDENT_TTL_S } from '../shared/config';
import { isExcluded, loadCorridor, project, projectAny, workingHeading } from '../shared/corridor';
import { FREE_JOIN_HEADING_DEG, freeDirFor, freeDirsAround, freeIncidentKey } from '../shared/freeRoad';
import { F_UNAVAILABLE } from '../shared/decisions';
import type { Deps } from '../shared/ports';
import { realDeps } from '../shared/aws';
import { angleDiffDeg, haversineM } from '../shared/geo';
import { logEvent } from '../shared/log';
import type { Decision, Dir, Incident, StopEvent } from '../shared/types';
import { runTargets } from '../targets/handler';

const SNAP_TIMEOUT_MS = 1_500;

const MAX_EVENT_SKEW_MS = 5 * 60_000;   // the IoT rule drops anything further than this from its own clock too
const MAX_TRACE = 10;                  // the phone sends at most 10 fixes (shared/schemas/stop.schema.json says the same)
const MAX_ID_LEN = 100;
const MAX_SPEED_KMH = 400;             // the IoT rule's own ceiling
const MAX_ACC_M = 10_000;
const MAX_FIX_AGE_MS = 3_600_000;
const MAX_TRACE_SPAN_BEFORE_MS = 10 * 60_000;   // the trace is the last few seconds, so nothing from before this window
const MAX_TRACE_AFTER_MS = 5_000;               // and nothing from after the event itself (small clock slack)
const MAX_TRACE_DISTANCE_M = 2_000;             // 10 fixes at one a second cannot be further than this from the stop
const num = (v: unknown): v is number => typeof v === 'number' && Number.isFinite(v);
const inRange = (v: unknown, lo: number, hi: number): v is number => num(v) && v >= lo && v <= hi;
const isId = (v: unknown): v is string => typeof v === 'string' && v.length > 0 && v.length <= MAX_ID_LEN;
const isPlainObject = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v);

/**
 * What a stop event must look like before any of it is used. The IoT rule already dropped impossible values; this is the
 * second, stricter check. Anything wrong, anywhere, refuses the whole event (fail closed): MALFORMED, nobody is warned.
 * Checked: ids (non-empty, bounded text), the type and rule (known values only), `replay` (a real boolean), every number
 * (finite, never a string, NaN or Infinity), latitude -90..90, longitude -180..180, accuracy and fix age (not negative),
 * the trace (at most 10 plain objects with valid, time-ordered fixes close to the stop and not after it). The clock-skew rule
 * (5 minutes) is applied separately, right after this.
 */
export function isWellFormed(ev: unknown): ev is StopEvent {
  if (!isPlainObject(ev)) return false;
  const e = ev as Partial<StopEvent> & Record<string, unknown>;
  if (!isId(e.deviceId) || !isId(e.eventId)) return false;
  if (e.type !== 'STOP' && e.type !== 'SOS') return false;
  if (e.rule !== undefined && e.rule !== 'DROP_4S' && e.rule !== 'HOLD_10S') return false;
  if (typeof e.replay !== 'boolean') return false;
  if (!inRange(e.t0, 1, 4_102_444_800_000)) return false;                       // before the year 2100
  if (!inRange(e.lat, -90, 90) || !inRange(e.lon, -180, 180)) return false;
  if (!inRange(e.accM, 0, MAX_ACC_M) || !inRange(e.fixAgeMs, 0, MAX_FIX_AGE_MS)) return false;
  if (!Array.isArray(e.trace) || e.trace.length > MAX_TRACE) return false;
  let prev = -Infinity;
  for (const f of e.trace as unknown[]) {
    if (!isPlainObject(f)) return false;
    if (!inRange(f.ts, 1, 4_102_444_800_000) || !inRange(f.lat, -90, 90) || !inRange(f.lon, -180, 180)) return false;
    if (!inRange(f.speedKmh, 0, MAX_SPEED_KMH)) return false;
    if (f.headingDeg !== null && f.headingDeg !== undefined && !inRange(f.headingDeg, 0, 360)) return false;
    if (f.ts < prev) return false;                                              // time must not run backwards
    prev = f.ts;
    if (f.ts > e.t0 + MAX_TRACE_AFTER_MS || f.ts < e.t0 - MAX_TRACE_SPAN_BEFORE_MS) return false;
    if (haversineM(e.lat, e.lon, f.lat, f.lon) > MAX_TRACE_DISTANCE_M) return false;
  }
  return true;
}

export type CandidateResult =
  | { status: 'refused'; reason: string }
  | { status: 'incident'; incidentId: string; level: Incident['level']; created: boolean; workflowStarted: boolean };

/** Deterministic id: two stops at the same spot in the same 2-minute window collide on purpose, so only one incident is created. */
export function incidentIdFor(corridorDir: string, chainageM: number, t0: number, replay = false): string {
  // replay is part of the key: a replay stop must never collide with, and so join, a real incident
  const key = `${corridorDir}|${Math.floor(chainageM / DEFAULTS.confirmRadiusM)}|${Math.floor(t0 / (DEFAULTS.confirmWindowS * 1000))}|${replay}`;
  return createHash('sha1').update(key).digest('hex').slice(0, 20);
}

/**
 * kohra_stop rule -> this Lambda (TRD 6.1). Validate, snap to the road, project onto the corridor, then
 * create or update the incident and run targeting in the same invocation (the hot path). Step Functions
 * is NOT on the hot path: the first warning is attempted BEFORE the workflow is started, and a workflow that fails to start
 * never blocks or undoes it. The workflow keeps re-running targeting every 5 s afterwards. If it could not be started, the
 * result says so (`workflowStarted: false`), the handler throws so Lambda's async retry delivers the same stop again, and the
 * join path below starts the workflow (the execution name is the incident id; see WorkflowStarter for what AWS does on a repeat).
 */
export async function processStop(deps: Deps, ev: StopEvent): Promise<CandidateResult> {
  const t1 = deps.now();
  const refuse = async (reason: string): Promise<CandidateResult> => {
    // the event may be anything at all (null, text, an array): only bounded text and plain numbers are copied out of it
    const raw = (ev && typeof ev === 'object' ? ev : {}) as Partial<Record<keyof StopEvent, unknown>>;
    const text = (v: unknown) => (typeof v === 'string' ? v.slice(0, 100) : 'unknown');
    const numOrNull = (v: unknown) => (num(v) ? v : null);
    const d: Decision = {
      incidentId: `event#${text(raw.eventId)}`, tsDevice: `${t1}#${text(raw.deviceId)}`, decision: 'DENY',
      determiningPolicies: [reason], context: { type: text(raw.type), accM: numOrNull(raw.accM), fixAgeMs: numOrNull(raw.fixAgeMs), replay: raw.replay === true, snap: deps.snapMode ?? 'required' },
      expiresAt: Math.floor(t1 / 1000) + INCIDENT_TTL_S,
    };
    await deps.repo.putDecision(d);
    logEvent('stop_refused', { reason, type: text(raw.type), deviceId: text(raw.deviceId), replay: raw.replay === true });
    return { status: 'refused', reason };
  };

  // 0. shape: an event that is not what the phone sends (missing or oversized fields) is refused and logged, never thrown
  if (!isWellFormed(ev)) return refuse('MALFORMED');
  // IoT hands stops to this function asynchronously, and AWS retries a throttled call for hours: an old stop must not open an incident now
  if (Math.abs(t1 - ev.t0) > MAX_EVENT_SKEW_MS) return refuse('STALE');

  // 0b. provenance: the stop must come from a phone that has been reporting positions near it (see Deps.requireRecentPosition)
  if (deps.requireRecentPosition) {
    const last = await deps.repo.latestPosition(ev.deviceId);
    const fresh = last && last.replay === ev.replay && Math.abs(last.ts - ev.t0) <= 60_000 && haversineM(last.lat, last.lon, ev.lat, ev.lon) <= 300;
    if (!fresh) return refuse('NO-RECENT-POSITION');
  }

  // 1. validate: a rejected event is logged as a DENY, and nobody is warned
  if (ev.accM > DEFAULTS.maxAccM || ev.fixAgeMs > DEFAULTS.maxFixAgeS * 1000) return refuse('SOURCE-GPS');

  // 2. exclusion zones, before anything costs money (an SOS is never dropped for being near a toll)
  const any = projectAny({ lat: ev.lat, lon: ev.lon, headingDeg: null, recent: ev.trace });
  if (ev.type === 'STOP' && any.corridorId && isExcluded(loadCorridor(any.corridorId), ev.lat, ev.lon)) return refuse('EXCLUDED');

  // 3. SnapToRoads on the trace; any failure fails closed (unless the emergency switch turned snapping off)
  const vehicle = (await deps.repo.latestPosition(ev.deviceId))?.vehicleType;
  let snapped: { lat: number; lon: number } = { lat: ev.lat, lon: ev.lon };
  if (deps.snapMode !== 'off') try {
    snapped = await deps.snap.snap(ev.trace.length >= 2 ? ev.trace : [...ev.trace, { ts: ev.t0, lat: ev.lat, lon: ev.lon, speedKmh: 0, headingDeg: null }], vehicle === 'BUS' || vehicle === 'TRUCK' ? 'Truck' : 'Car', SNAP_TIMEOUT_MS);
  } catch {
    return refuse(F_UNAVAILABLE);
  }

  // 4. project onto the corridor: which carriageway, and where along it
  // A road with no corridor file is not refused: it is handled road-agnostically (shared/freeRoad.ts), by direction of travel.
  const m = projectAny({ lat: snapped.lat, lon: snapped.lon, headingDeg: null, recent: ev.trace });
  if (m.corridorId && m.projection.status === 'AMBIGUOUS') return refuse('AMBIGUOUS-ROAD');
  const onCorridor = !!m.corridorId && m.projection.status === 'ON' && !!m.projection.dir;
  let heading = 0;
  if (!onCorridor) {
    const h = workingHeading({ lat: ev.lat, lon: ev.lon, headingDeg: null, recent: ev.trace });
    if (h === null) return refuse('NO-HEADING');            // without a direction of travel nobody can be told "ahead of you"
    heading = h;
  }
  const dir: Dir | undefined = onCorridor ? m.projection.dir : undefined;
  const corridorDir = onCorridor ? `${m.corridorId}#${dir}` : freeDirFor(snapped.lat, snapped.lon);
  const chainageM = onCorridor ? m.projection.chainageM! : 0;
  const idAt = (t0: number) => (onCorridor ? incidentIdFor(corridorDir, chainageM, t0, ev.replay) : createHash('sha1').update(freeIncidentKey(ev.lat, ev.lon, heading, t0, ev.replay)).digest('hex').slice(0, 20));
  const sameSpot = (i: Incident) => onCorridor
    ? Math.abs(i.chainageM - chainageM) <= DEFAULTS.confirmRadiusM
    : i.heading !== undefined && haversineM(i.lat, i.lon, ev.lat, ev.lon) <= DEFAULTS.confirmRadiusM && angleDiffDeg(i.heading, heading) <= FREE_JOIN_HEADING_DEG;
  const openAround = async (since: number): Promise<Incident[]> => onCorridor
    ? deps.repo.openIncidents(corridorDir, since)
    : (await Promise.all(freeDirsAround(snapped.lat, snapped.lon).map((d) => deps.repo.openIncidents(d, since)))).flat();

  // 5. join an open incident within 200 m created in the last 120 s, or create a new one
  // A real pile-up grows for minutes: a stop within 200 m of an incident that is already CONFIRMED and still open joins it (so
  // nobody is warned twice for one pile-up). An unconfirmed incident only takes a second stop within the confirmation window,
  // and a replayed drive keeps the short window throughout, so repeated demo takes at one place stay separate incidents.
  const shortSince = t1 - DEFAULTS.confirmWindowS * 1000;
  const open = (await openAround(ev.replay ? shortSince : t1 - DEFAULTS.maxIncidentS * 1000))
    .filter((i) => i.createdAt >= shortSince || (!ev.replay && i.level === 'CONFIRMED'));
  let join = open.find((i) => i.replay === ev.replay && sameSpot(i));

  for (let attempt = 0; attempt < 3; attempt++) {
    if (!join) {
      const inc: Incident = {
        incidentId: idAt(ev.t0), corridorDir, chainageM, lat: ev.lat, lon: ev.lon, ...(onCorridor ? {} : { heading }),
        level: ev.type === 'SOS' ? 'CONFIRMED' : 'POSSIBLE', status: 'OPEN', stoppedDevices: [ev.deviceId], sos: ev.type === 'SOS',
        t0First: ev.t0, t0Confirm: ev.type === 'SOS' ? ev.t0 : undefined, version: 1, replay: ev.replay, createdAt: t1,
        t1, t2: deps.now(), sourceAccM: ev.accM, sourceFixAgeMs: ev.fixAgeMs, expiresAt: Math.floor(t1 / 1000) + INCIDENT_TTL_S,
      };
      if (await deps.repo.createIncident(inc)) {
        // Two stops that arrive together can both read an empty list and both create an incident (their ids differ when
        // they fall either side of a 200 m boundary). Look again: the later one closes itself and joins the earlier one,
        // so a pile-up is one confirmed incident and nobody is warned twice.
        const rival = (await openAround(t1 - DEFAULTS.confirmWindowS * 1000)).filter((i) =>
          i.incidentId !== inc.incidentId && i.replay === ev.replay && sameSpot(i) &&
          (i.createdAt < inc.createdAt || (i.createdAt === inc.createdAt && i.incidentId < inc.incidentId)),
        ).sort((a, b) => a.createdAt - b.createdAt || a.incidentId.localeCompare(b.incidentId))[0];
        if (rival) {
          await deps.repo.updateIncident({ ...inc, status: 'CLOSED', version: inc.version + 1 });
          logEvent('incident_merged', { incidentId: inc.incidentId, into: rival.incidentId });
          join = rival;
          continue;
        }
        logEvent('incident_created', { incidentId: inc.incidentId, level: inc.level, corridorDir, chainageM: Math.round(chainageM), free: !onCorridor, replay: ev.replay, deviceId: ev.deviceId });
        // first warning first; a targeting error is held until the workflow has been attempted, then rethrown so Lambda retries
        let targetsError: unknown;
        try { await (deps.runTargets ?? ((id) => runTargets(deps, id)))(inc.incidentId); } catch (e) { targetsError = e; }
        const workflowStarted = await ensureWorkflow(deps, inc);
        if (targetsError) throw targetsError;
        return { status: 'incident', incidentId: inc.incidentId, level: inc.level, created: true, workflowStarted };
      }
      // a concurrent stop created it first: join that one instead
      const existing = await deps.repo.getIncident(idAt(ev.t0));
      if (!existing) continue;
      join = existing;
    }

    const alreadyIn = join.stoppedDevices.includes(ev.deviceId);
    const nextDevices = alreadyIn ? join.stoppedDevices : [...join.stoppedDevices, ev.deviceId];
    const confirms = join.level === 'POSSIBLE' && ((!alreadyIn && nextDevices.length >= 2) || ev.type === 'SOS');
    const next: Incident = {
      ...join, stoppedDevices: nextDevices, sos: join.sos || ev.type === 'SOS', version: join.version + 1,
      level: confirms ? 'CONFIRMED' : join.level, t0Confirm: confirms ? ev.t0 : join.t0Confirm,
      t1: confirms ? t1 : join.t1, t2: confirms ? deps.now() : join.t2,
    };
    if (await deps.repo.updateIncident(next)) {
      logEvent('incident_updated', { incidentId: next.incidentId, level: next.level, confirmed: confirms, devices: next.stoppedDevices.length, sos: next.sos, deviceId: ev.deviceId });
      let targetsError: unknown;
      try { await (deps.runTargets ?? ((id) => runTargets(deps, id)))(next.incidentId); } catch (e) { targetsError = e; }
      // recovery: an open incident whose workflow never started (an earlier attempt failed) gets it now
      const workflowStarted = next.executionArn || next.status !== 'OPEN' ? true : await ensureWorkflow(deps, next);
      if (targetsError) throw targetsError;
      return { status: 'incident', incidentId: next.incidentId, level: next.level, created: false, workflowStarted };
    }
    const fresh = await deps.repo.getIncident(join.incidentId); // lost a version race: reload and try again
    if (!fresh) break;
    join = fresh;
  }
  return refuse(F_UNAVAILABLE);
}

/**
 * Start the Step Functions loop for an incident and remember its execution. Never throws: a failure is logged with the
 * incident id and reported as false. The execution name is the incident id, so a repeated call should return the same execution
 * (STANDARD workflow semantics, see WorkflowStarter; not verified live).
 * If the stored execution id cannot be saved (a concurrent update won the version race) the workflow is still running.
 */
async function ensureWorkflow(deps: Deps, inc: Incident): Promise<boolean> {
  try {
    const arn = await deps.workflow.start(inc.incidentId);
    if (arn) await deps.repo.updateIncident({ ...inc, executionArn: arn, version: inc.version + 1 });
    return true;
  } catch (e) {
    logEvent('workflow_start_failed', { incidentId: inc.incidentId, level: inc.level, error: String((e as Error)?.message ?? e).slice(0, 120) });
    return false;
  }
}

export const handler = async (ev: StopEvent) => {
  const r = await processStop(realDeps(), ev);
  // the incident exists and the first warning was attempted; throwing makes Lambda's async retry (configured once) re-deliver the
  // stop, which joins this incident and starts the workflow
  if (r.status === 'incident' && !r.workflowStarted) throw new Error(`workflow not started for incident ${r.incidentId}`);
  return r;
};

// kept so the distance helper is exercised by the same module in tests
export const distanceFromIncidentM = (inc: Incident, lat: number, lon: number) => haversineM(inc.lat, inc.lon, lat, lon);
export { project };
