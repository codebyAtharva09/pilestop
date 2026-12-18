import { DEFAULTS, INCIDENT_TTL_S } from '../shared/config';
import { loadCorridor, project } from '../shared/corridor';
import { buildContext, decide, F_UNAVAILABLE } from '../shared/decisions';
import type { Deps } from '../shared/ports';
import { realDeps } from '../shared/aws';
import { cellAndNeighbours } from '../shared/geohash';
import { haversineM } from '../shared/geo';
import { logEvent } from '../shared/log';
import { clipIdFor, distanceBucketM, timeToHazardS } from '../shared/targeting';
import type { Alert, Decision, Fix, Incident, Position } from '../shared/types';

const SNAP_TIMEOUT_MS = 1_500;
const MAX_POSITION_AGE_MS = 10_000;

/** The Verified Permissions timeout: 800 ms by default; AVP_TIMEOUT_MS can raise it if the measured p95 needs it. Still fails closed. */
export const avpTimeoutMs = () => Number(process.env.AVP_TIMEOUT_MS) || DEFAULTS.avpTimeoutMs;

const num = (v: unknown) => typeof v === 'number' && Number.isFinite(v);

/** Positions go straight from the IoT rule into the table, so what is read back is checked before use. */
export function isWellFormedPosition(p: unknown): p is Position {
  const x = p as Partial<Position> | null;
  if (!x || typeof x !== 'object' || typeof x.deviceId !== 'string') return false;
  if (!num(x.lat) || !num(x.lon) || !num(x.accM) || !num(x.speedKmh) || !num(x.ts)) return false;
  if (x.headingDeg !== null && x.headingDeg !== undefined && !num(x.headingDeg)) return false;
  if (!Array.isArray(x.recent) || x.recent.length > 20) return false;
  return x.recent.every((f) => f && num(f.ts) && num(f.lat) && num(f.lon));
}

export type TargetsResult = { status: 'OPEN' | 'CLOSED'; sent: number; denied: number };

async function close(deps: Deps, inc: Incident, now: number, why: string): Promise<TargetsResult> {
  logEvent('incident_closed', { incidentId: inc.incidentId, level: inc.level, why, ageS: Math.round((now - inc.createdAt) / 1000) });
  const closed: Incident = { ...inc, status: 'CLOSED', version: inc.version + 1, t2: now };
  await deps.repo.updateIncident(closed);
  return { status: 'CLOSED', sent: 0, denied: 0 };
}

/**
 * Find the phones behind the stop and warn the ones Verified Permissions allows (TRD 6.2).
 * Called by `candidate` (hot path) and every 5 s by Step Functions while the incident is open.
 */
export async function runTargets(deps: Deps, incidentId: string, nowArg?: number): Promise<TargetsResult> {
  const now = nowArg ?? deps.now();
  const inc = await deps.repo.getIncident(incidentId);
  if (!inc || inc.status === 'CLOSED') return { status: 'CLOSED', sent: 0, denied: 0 };

  // 2. close checks
  const ageS = (now - inc.createdAt) / 1000;
  if (inc.level === 'POSSIBLE' && ageS > DEFAULTS.possibleTimeoutS) return close(deps, inc, now, 'POSSIBLE_TIMEOUT');
  if (ageS > DEFAULTS.maxIncidentS) return close(deps, inc, now, 'MAX_AGE');
  if (inc.level === 'CONFIRMED') {
    const latest = await Promise.all(inc.stoppedDevices.map((d) => deps.repo.latestPosition(d)));
    if (latest.length > 0 && latest.every((p) => p && p.speedKmh > DEFAULTS.closeSpeedKmh)) return close(deps, inc, now, 'VEHICLES_MOVING_AGAIN');
  }

  const [corridorId, dirStr] = inc.corridorDir.split('#');
  const corridor = loadCorridor(corridorId);

  // 3. phones in the incident's geohash cell and its 8 neighbours, with a fresh fix, in the same mode (replay or real)
  const cells = cellAndNeighbours(inc.lat, inc.lon);
  const fresh = (await deps.repo.positionsInCells(cells, now - MAX_POSITION_AGE_MS)).filter(
    (p) => p.replay === inc.replay && !inc.stoppedDevices.includes(p.deviceId) && haversineM(inc.lat, inc.lon, p.lat, p.lon) <= DEFAULTS.candidateRangeM,
  );

  const decisions: Decision[] = [];
  const log = (deviceId: string, decision: 'ALLOW' | 'DENY', policies: string[], context: Record<string, unknown>) =>
    decisions.push({ incidentId, tsDevice: `${now}#${deviceId}`, decision, determiningPolicies: policies, context: { ...context, replay: inc.replay }, expiresAt: Math.floor(now / 1000) + INCIDENT_TTL_S });

  type Candidate = { p: Position; ctx: ReturnType<typeof buildContext>; distanceM: number; upgrade: boolean };
  const candidates: Candidate[] = [];

  for (const p of fresh) {
    // 3b. a stored position that is not what a phone sends is skipped and logged: one bad record must not stop the others being warned
    if (!isWellFormedPosition(p)) { log(String((p as { deviceId?: unknown }).deviceId ?? 'unknown'), 'DENY', ['MALFORMED'], {}); continue; }

    // 4. cheap projection of the last fix (no AWS call)
    const quick = project(corridor, { lat: p.lat, lon: p.lon, headingDeg: p.headingDeg, recent: p.recent });
    if (quick.status === 'OUTSIDE') { log(p.deviceId, 'DENY', ['F-OUTSIDE-CORRIDOR'], { status: 'OUTSIDE' }); continue; }

    // 5. SnapToRoads only for these phones; any failure fails closed (emergency switch: our projection only)
    let proj = quick;
    let confidence = deps.snapMode === 'off' ? 100 : 0;
    if (deps.snapMode !== 'off') try {
      const trace: Fix[] = [...p.recent, { ts: p.ts, lat: p.lat, lon: p.lon, speedKmh: p.speedKmh, headingDeg: p.headingDeg }];
      const s = await deps.snap.snap(trace, p.vehicleType === 'CAR' ? 'Car' : 'Truck', SNAP_TIMEOUT_MS);
      proj = project(corridor, { lat: s.lat, lon: s.lon, headingDeg: p.headingDeg, recent: p.recent });
      confidence = s.confidencePct;
    } catch {
      log(p.deviceId, 'DENY', [F_UNAVAILABLE], { stage: 'SnapToRoads' });
      continue;
    }

    // 6. distance, time to hazard, bucket
    const sameCarriageway = proj.dir === (dirStr as 'N' | 'S');
    const diff = inc.chainageM - (proj.chainageM ?? inc.chainageM);
    const upstream = sameCarriageway && diff > 0;
    const distanceM = Math.abs(diff);
    const prior = await deps.repo.getAlertSent(incidentId, p.deviceId);
    const upgrade = !!prior && prior.level === 'POSSIBLE' && inc.level === 'CONFIRMED'; // the one allowed second alert
    candidates.push({
      p, distanceM, upgrade,
      ctx: buildContext({
        level: inc.level, timeToHazardS: timeToHazardS(distanceM, p.speedKmh), upstreamDistanceM: distanceM,
        sourceAccM: inc.sourceAccM ?? 0, sourceFixAgeMs: inc.sourceFixAgeMs ?? 0, recipientAccM: p.accM,
        recipientFixAgeMs: Math.max(0, now - p.ts), matchConfidencePct: confidence, headingDeltaDeg: proj.headingDeltaDeg ?? 180,
        sameCarriageway, upstream, ambiguous: proj.status === 'AMBIGUOUS', insideCorridor: true, fogDriveOn: p.fogDrive,
        alreadyAlerted: !!prior && !upgrade,
      }),
    });
  }

  // 7. Verified Permissions, in chunks of 30; a failure or timeout denies everyone (fail closed)
  let sent = 0;
  let denied = decisions.length;
  if (candidates.length > 0) {
    let results: Awaited<ReturnType<Deps['authorizer']['batchIsAuthorized']>> | undefined;
    try {
      results = await deps.authorizer.batchIsAuthorized(candidates.map((c) => ({ deviceId: c.p.deviceId, incidentId, context: c.ctx })), avpTimeoutMs());
    } catch {
      for (const c of candidates) log(c.p.deviceId, 'DENY', [F_UNAVAILABLE], { stage: 'VerifiedPermissions' });
      denied += candidates.length;
    }
    if (results) {
      for (let i = 0; i < candidates.length; i++) {
        const c = candidates[i];
        const d = decide(results[i] ?? {});
        log(c.p.deviceId, d.decision, d.reasons, { ...c.ctx, snap: deps.snapMode ?? 'required' });
        if (d.decision !== 'ALLOW') { denied++; continue; }

        // 8. one alert per vehicle per incident: the conditional write is what enforces it
        const t3 = deps.now();
        const bucket = distanceBucketM(c.distanceM);
        const alert: Alert = {
          alertId: deps.newId(), incidentId, level: inc.level, distanceBucketM: bucket, clipId: clipIdFor(inc.level, bucket),
          t0: (inc.level === 'CONFIRMED' ? inc.t0Confirm : undefined) ?? inc.t0First, t1: inc.t1 ?? inc.createdAt, t2: inc.t2 ?? inc.createdAt, t3,
          expiresAt: t3 + DEFAULTS.alertTtlS * 1000, replay: inc.replay,
        };
        const won = await deps.repo.putAlertSent({ incidentId, deviceId: c.p.deviceId, alertId: alert.alertId, level: inc.level, t3, expiresAt: Math.floor(t3 / 1000) + INCIDENT_TTL_S }, c.upgrade ? 'POSSIBLE' : undefined);
        if (!won) { denied++; continue; }
        await deps.iot.publish(`kohra/alert/${c.p.deviceId}`, alert, { qos: 1 });
        sent++;
      }
    }
  }

  // 9. every decision is written, ALLOW or DENY, with its reason
  await Promise.all(decisions.map((d) => deps.repo.putDecision(d)));
  logEvent('targets_run', { incidentId, level: inc.level, candidates: fresh.length, sent, denied });
  return { status: 'OPEN', sent, denied };
}

/** Called by Step Functions every 5 s while the incident is open. */
export const handler = (input: { incidentId: string }) => runTargets(realDeps(), input.incidentId);
