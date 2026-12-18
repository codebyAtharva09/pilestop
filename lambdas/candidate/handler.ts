import { createHash } from 'crypto';
import { DEFAULTS, INCIDENT_TTL_S } from '../shared/config';
import { isExcluded, loadCorridor, project, projectAny } from '../shared/corridor';
import { F_UNAVAILABLE } from '../shared/decisions';
import type { Deps } from '../shared/ports';
import { realDeps } from '../shared/aws';
import { haversineM } from '../shared/geo';
import { logEvent } from '../shared/log';
import type { Decision, Dir, Incident, StopEvent } from '../shared/types';
import { runTargets } from '../targets/handler';

const SNAP_TIMEOUT_MS = 1_500;

const MAX_EVENT_SKEW_MS = 5 * 60_000;   // the IoT rule drops anything further than this from its own clock too
const MAX_TRACE = 30;                  // the phone sends at most 10 fixes
const num = (v: unknown) => typeof v === 'number' && Number.isFinite(v);

/** What a stop event must look like before any of it is used. The IoT rule already dropped impossible values. */
export function isWellFormed(ev: unknown): ev is StopEvent {
  const e = ev as Partial<StopEvent> | null;
  if (!e || typeof e !== 'object') return false;
  if (typeof e.deviceId !== 'string' || e.deviceId.length === 0 || e.deviceId.length > 100) return false;
  if (typeof e.eventId !== 'string' || (e.type !== 'STOP' && e.type !== 'SOS')) return false;
  if (!num(e.t0) || !num(e.lat) || !num(e.lon) || !num(e.accM) || !num(e.fixAgeMs)) return false;
  if (!Array.isArray(e.trace) || e.trace.length > MAX_TRACE) return false;
  return e.trace.every((f) => f && num(f.ts) && num(f.lat) && num(f.lon) && num(f.speedKmh));
}

export type CandidateResult =
  | { status: 'refused'; reason: string }
  | { status: 'incident'; incidentId: string; level: Incident['level']; created: boolean };

/** Deterministic id: two stops at the same spot in the same 2-minute window collide on purpose, so only one incident is created. */
export function incidentIdFor(corridorDir: string, chainageM: number, t0: number, replay = false): string {
  // replay is part of the key: a replay stop must never collide with, and so join, a real incident
  const key = `${corridorDir}|${Math.floor(chainageM / DEFAULTS.confirmRadiusM)}|${Math.floor(t0 / (DEFAULTS.confirmWindowS * 1000))}|${replay}`;
  return createHash('sha1').update(key).digest('hex').slice(0, 20);
}

/**
 * kohra_stop rule -> this Lambda (TRD 6.1). Validate, snap to the road, project onto the corridor, then
 * create or update the incident and run targeting in the same invocation (the hot path). Step Functions
 * is NOT on the hot path: it keeps re-running targeting every 5 s afterwards.
 */
export async function processStop(deps: Deps, ev: StopEvent): Promise<CandidateResult> {
  const t1 = deps.now();
  const refuse = async (reason: string): Promise<CandidateResult> => {
    const d: Decision = {
      incidentId: `event#${ev.eventId}`, tsDevice: `${t1}#${ev.deviceId}`, decision: 'DENY',
      determiningPolicies: [reason], context: { type: ev.type, accM: ev.accM, fixAgeMs: ev.fixAgeMs, replay: ev.replay, snap: deps.snapMode ?? 'required' },
      expiresAt: Math.floor(t1 / 1000) + INCIDENT_TTL_S,
    };
    await deps.repo.putDecision(d);
    logEvent('stop_refused', { reason, type: ev?.type, deviceId: ev?.deviceId, replay: ev?.replay });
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
  const m = projectAny({ lat: snapped.lat, lon: snapped.lon, headingDeg: null, recent: ev.trace });
  if (!m.corridorId || m.projection.status === 'OUTSIDE') return refuse('OUTSIDE-CORRIDOR');
  if (m.projection.status === 'AMBIGUOUS' || !m.projection.dir) return refuse('AMBIGUOUS-ROAD');
  const dir: Dir = m.projection.dir;
  const corridorDir = `${m.corridorId}#${dir}`;
  const chainageM = m.projection.chainageM!;

  // 5. join an open incident within 200 m created in the last 120 s, or create a new one
  // A real pile-up grows for minutes: a stop within 200 m of an incident that is already CONFIRMED and still open joins it (so
  // nobody is warned twice for one pile-up). An unconfirmed incident only takes a second stop within the confirmation window,
  // and a replayed drive keeps the short window throughout, so repeated demo takes at one place stay separate incidents.
  const shortSince = t1 - DEFAULTS.confirmWindowS * 1000;
  const open = (await deps.repo.openIncidents(corridorDir, ev.replay ? shortSince : t1 - DEFAULTS.maxIncidentS * 1000))
    .filter((i) => i.createdAt >= shortSince || (!ev.replay && i.level === 'CONFIRMED'));
  let join = open.find((i) => i.replay === ev.replay && Math.abs(i.chainageM - chainageM) <= DEFAULTS.confirmRadiusM);

  for (let attempt = 0; attempt < 3; attempt++) {
    if (!join) {
      const inc: Incident = {
        incidentId: incidentIdFor(corridorDir, chainageM, ev.t0, ev.replay), corridorDir, chainageM, lat: ev.lat, lon: ev.lon,
        level: ev.type === 'SOS' ? 'CONFIRMED' : 'POSSIBLE', status: 'OPEN', stoppedDevices: [ev.deviceId], sos: ev.type === 'SOS',
        t0First: ev.t0, t0Confirm: ev.type === 'SOS' ? ev.t0 : undefined, version: 1, replay: ev.replay, createdAt: t1,
        t1, t2: deps.now(), sourceAccM: ev.accM, sourceFixAgeMs: ev.fixAgeMs, expiresAt: Math.floor(t1 / 1000) + INCIDENT_TTL_S,
      };
      if (await deps.repo.createIncident(inc)) {
        // Two stops that arrive together can both read an empty list and both create an incident (their ids differ when
        // they fall either side of a 200 m boundary). Look again: the later one closes itself and joins the earlier one,
        // so a pile-up is one confirmed incident and nobody is warned twice.
        const rival = (await deps.repo.openIncidents(corridorDir, t1 - DEFAULTS.confirmWindowS * 1000)).filter((i) =>
          i.incidentId !== inc.incidentId && i.replay === ev.replay && Math.abs(i.chainageM - chainageM) <= DEFAULTS.confirmRadiusM &&
          (i.createdAt < inc.createdAt || (i.createdAt === inc.createdAt && i.incidentId < inc.incidentId)),
        ).sort((a, b) => a.createdAt - b.createdAt || a.incidentId.localeCompare(b.incidentId))[0];
        if (rival) {
          await deps.repo.updateIncident({ ...inc, status: 'CLOSED', version: inc.version + 1 });
          logEvent('incident_merged', { incidentId: inc.incidentId, into: rival.incidentId });
          join = rival;
          continue;
        }
        inc.executionArn = await deps.workflow.start(inc.incidentId);
        if (inc.executionArn) await deps.repo.updateIncident({ ...inc, version: inc.version + 1 });
        logEvent('incident_created', { incidentId: inc.incidentId, level: inc.level, corridorDir, chainageM: Math.round(chainageM), replay: ev.replay, deviceId: ev.deviceId });
        await (deps.runTargets ?? ((id) => runTargets(deps, id)))(inc.incidentId);
        return { status: 'incident', incidentId: inc.incidentId, level: inc.level, created: true };
      }
      // a concurrent stop created it first: join that one instead
      const existing = await deps.repo.getIncident(incidentIdFor(corridorDir, chainageM, ev.t0, ev.replay));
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
      await (deps.runTargets ?? ((id) => runTargets(deps, id)))(next.incidentId);
      return { status: 'incident', incidentId: next.incidentId, level: next.level, created: false };
    }
    const fresh = await deps.repo.getIncident(join.incidentId); // lost a version race: reload and try again
    if (!fresh) break;
    join = fresh;
  }
  return refuse(F_UNAVAILABLE);
}

export const handler = (ev: StopEvent) => processStop(realDeps(), ev);

// kept so the distance helper is exercised by the same module in tests
export const distanceFromIncidentM = (inc: Incident, lat: number, lon: number) => haversineM(inc.lat, inc.lon, lat, lon);
export { project };
