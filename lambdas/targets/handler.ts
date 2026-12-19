import { DEFAULTS, INCIDENT_TTL_S } from '../shared/config';
import { loadCorridor, project, workingHeading } from '../shared/corridor';
import { FREE_MAX_LATERAL_M, freeRelation, isFreeDir } from '../shared/freeRoad';
import { buildContext, decide, F_UNAVAILABLE } from '../shared/decisions';
import type { Deps } from '../shared/ports';
import { realDeps } from '../shared/aws';
import { cellAndNeighbours } from '../shared/geohash';
import { haversineM } from '../shared/geo';
import { logEvent } from '../shared/log';
import { clipIdFor, distanceBucketM, timeToHazardS } from '../shared/targeting';
import type { Alert, AlertSent, Decision, Fix, Incident, Position } from '../shared/types';

const SNAP_TIMEOUT_MS = 1_500;
const MAX_POSITION_AGE_MS = 10_000;
/** How long one worker owns the retry of a PENDING alert, and how many tries it gets (the loop runs every 5 s, so about 30 s). */
const RETRY_LEASE_MS = 3_000;
const MAX_PUBLISH_ATTEMPTS = 6;
/** A driver's "Report fog here" counts for 30 minutes. */
export const FOG_REPORT_WINDOW_MS = 30 * 60_000;

export const FOG_REPORT_RADIUS_M = 1_000;
export const STOPPED_KMH = 5;

/**
 * How many distinct vehicles give a usable fog report for this incident: made in the last 30 minutes, at a place within
 * 1 km of it (not merely carried there later), by a vehicle the backend accepted as stopped or whose stored position is stopped.
 * A claim by a person, from an unauthenticated demo identity: it can be faked.
 */
export function countFogReports(
  positions: Array<Position | undefined>, inc: Pick<Incident, 'lat' | 'lon' | 'stoppedDevices' | 'replay'>, nowMs: number,
): number {
  const reporters = new Set<string>();
  for (const p of positions) {
    if (!p || !isWellFormedPosition(p) || p.replay !== inc.replay) continue;
    const { fogReportedAt: t, fogReportLat: la, fogReportLon: lo } = p;
    if (t === undefined || la === undefined || lo === undefined) continue;
    if (nowMs - t > FOG_REPORT_WINDOW_MS || t > nowMs + 60_000) continue;
    if (haversineM(inc.lat, inc.lon, la, lo) > FOG_REPORT_RADIUS_M) continue;
    if (!inc.stoppedDevices.includes(p.deviceId) && p.speedKmh > STOPPED_KMH) continue;
    reporters.add(p.deviceId);
  }
  return reporters.size;
}

/** The Verified Permissions timeout: 800 ms by default; AVP_TIMEOUT_MS can raise it if the measured p95 needs it. Still fails closed. */
export const avpTimeoutMs = () => Number(process.env.AVP_TIMEOUT_MS) || DEFAULTS.avpTimeoutMs;

const num = (v: unknown): v is number => typeof v === 'number' && Number.isFinite(v);
const inRange = (v: unknown, lo: number, hi: number): v is number => num(v) && v >= lo && v <= hi;

/**
 * Positions go straight from the IoT rule into the table, so what is read back is checked before use. One bad record is
 * skipped and logged as MALFORMED; it never stops the others being warned. Same ranges as the position schema and the IoT rule:
 * latitude and longitude on the globe, accuracy and speed not negative (speed at most 400 km/h), heading 0..360 or null,
 * a known vehicle type, real booleans, and a bounded, valid list of recent fixes.
 */
export function isWellFormedPosition(p: unknown): p is Position {
  const x = p as Partial<Position> | null;
  if (!x || typeof x !== 'object' || Array.isArray(x)) return false;
  if (typeof x.deviceId !== 'string' || x.deviceId.length === 0 || x.deviceId.length > 100) return false;
  if (!inRange(x.lat, -90, 90) || !inRange(x.lon, -180, 180) || !inRange(x.accM, 0, 10_000) || !inRange(x.speedKmh, 0, 400) || !inRange(x.ts, 1, 4_102_444_800_000)) return false;
  if (x.headingDeg !== null && x.headingDeg !== undefined && !inRange(x.headingDeg, 0, 360)) return false;
  if (typeof x.fogDrive !== 'boolean' || typeof x.replay !== 'boolean') return false;
  if (x.fogReportedAt !== undefined && !inRange(x.fogReportedAt, 1, 4_102_444_800_000)) return false;
  if (x.fogReportLat !== undefined && !inRange(x.fogReportLat, -90, 90)) return false;
  if (x.fogReportLon !== undefined && !inRange(x.fogReportLon, -180, 180)) return false;
  if (x.vehicleType !== undefined && x.vehicleType !== 'CAR' && x.vehicleType !== 'BUS' && x.vehicleType !== 'TRUCK') return false;
  if (!Array.isArray(x.recent) || x.recent.length > 20) return false;
  return x.recent.every((f) => !!f && typeof f === 'object' && !Array.isArray(f) && inRange(f.ts, 1, 4_102_444_800_000) && inRange(f.lat, -90, 90) && inRange(f.lon, -180, 180));
}

/** `failed` appears only when an MQTT publish failed: the alert stays PENDING and a later run retries it with the same alertId. */
export type TargetsResult = { status: 'OPEN' | 'CLOSED'; sent: number; denied: number; failed?: number };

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
  const free = isFreeDir(inc.corridorDir);      // a road with no corridor file: direction of travel instead of chainage
  const corridor = free ? undefined : loadCorridor(corridorId);

  // 3. phones in the incident's geohash cell and its 8 neighbours, with a fresh fix, in the same mode (replay or real)
  const cells = cellAndNeighbours(inc.lat, inc.lon);
  const fresh = (await deps.repo.positionsInCells(cells, now - MAX_POSITION_AGE_MS)).filter(
    (p) => p.replay === inc.replay && !inc.stoppedDevices.includes(p.deviceId) && haversineM(inc.lat, inc.lon, p.lat, p.lon) <= DEFAULTS.candidateRangeM,
  );

  // fog evidence from drivers: the stopped phones themselves and the phones nearby
  const stoppedNow = await Promise.all(inc.stoppedDevices.map((d) => deps.repo.latestPosition(d)));
  const fogReports = countFogReports([...stoppedNow, ...fresh], inc, now);

  const decisions: Decision[] = [];
  const log = (deviceId: string, decision: 'ALLOW' | 'DENY', policies: string[], context: Record<string, unknown>) =>
    decisions.push({ incidentId, tsDevice: `${now}#${deviceId}`, decision, determiningPolicies: policies, context: { ...context, replay: inc.replay }, expiresAt: Math.floor(now / 1000) + INCIDENT_TTL_S });

  type Candidate = { p: Position; ctx: ReturnType<typeof buildContext>; distanceM: number; upgrade: boolean; retry: boolean; prior?: AlertSent };
  const candidates: Candidate[] = [];

  for (const p of fresh) {
    // 3b. a stored position that is not what a phone sends is skipped and logged: one bad record must not stop the others being warned
    if (!isWellFormedPosition(p)) { log(String((p as { deviceId?: unknown }).deviceId ?? 'unknown'), 'DENY', ['MALFORMED'], {}); continue; }

    // 4. cheap projection of the last fix (no AWS call)
    const quick = corridor ? project(corridor, { lat: p.lat, lon: p.lon, headingDeg: p.headingDeg, recent: p.recent }) : undefined;
    if (quick && quick.status === 'OUTSIDE') { log(p.deviceId, 'DENY', ['F-OUTSIDE-CORRIDOR'], { status: 'OUTSIDE' }); continue; }

    // 5. SnapToRoads only for these phones; any failure fails closed (emergency switch: our projection only)
    let proj = quick;
    let at = { lat: p.lat, lon: p.lon };
    let confidence = deps.snapMode === 'off' ? 100 : 0;
    if (deps.snapMode !== 'off') try {
      const trace: Fix[] = [...p.recent, { ts: p.ts, lat: p.lat, lon: p.lon, speedKmh: p.speedKmh, headingDeg: p.headingDeg }];
      const s = await deps.snap.snap(trace, p.vehicleType === 'CAR' ? 'Car' : 'Truck', SNAP_TIMEOUT_MS);
      at = { lat: s.lat, lon: s.lon };
      if (corridor) proj = project(corridor, { lat: s.lat, lon: s.lon, headingDeg: p.headingDeg, recent: p.recent });
      confidence = s.confidencePct;
    } catch {
      log(p.deviceId, 'DENY', [F_UNAVAILABLE], { stage: 'SnapToRoads' });
      continue;
    }

    // 6. distance, time to hazard, bucket
    let sameCarriageway: boolean;
    let upstream: boolean;
    let distanceM: number;
    let headingDeltaDeg: number;
    let ambiguous: boolean;
    if (free && inc.heading !== undefined) {
      const heading = workingHeading({ lat: p.lat, lon: p.lon, headingDeg: p.headingDeg, recent: p.recent });
      const r = freeRelation({ lat: inc.lat, lon: inc.lon, heading: inc.heading }, at, heading);
      sameCarriageway = r.sameDirection && r.lateralM <= FREE_MAX_LATERAL_M;
      upstream = sameCarriageway && r.ahead;
      distanceM = r.distanceM;
      headingDeltaDeg = r.headingDeltaDeg;
      ambiguous = heading === null;
    } else {
      const diff = inc.chainageM - (proj!.chainageM ?? inc.chainageM);
      sameCarriageway = proj!.dir === (dirStr as 'N' | 'S');
      upstream = sameCarriageway && diff > 0;
      distanceM = Math.abs(diff);
      headingDeltaDeg = proj!.headingDeltaDeg ?? 180;
      ambiguous = proj!.status === 'AMBIGUOUS';
    }
    const prior = await deps.repo.getAlertSent(incidentId, p.deviceId);
    const upgrade = !!prior && prior.level === 'POSSIBLE' && inc.level === 'CONFIRMED'; // the one allowed second alert
    // an earlier publish failed: the row exists but the phone may never have been told. Retry it (same alertId), do not suppress it.
    const retry = !!prior && prior.status === 'PENDING' && !upgrade;
    candidates.push({
      p, distanceM, upgrade, retry, prior,
      ctx: buildContext({
        level: inc.level, timeToHazardS: timeToHazardS(distanceM, p.speedKmh), upstreamDistanceM: distanceM,
        sourceAccM: inc.sourceAccM ?? 0, sourceFixAgeMs: inc.sourceFixAgeMs ?? 0, recipientAccM: p.accM,
        recipientFixAgeMs: Math.max(0, now - p.ts), matchConfidencePct: confidence, headingDeltaDeg,
        sameCarriageway, upstream, ambiguous, insideCorridor: true, fogDriveOn: p.fogDrive,
        alreadyAlerted: !!prior && !upgrade && !retry,
      }),
    });
  }

  // 7. Verified Permissions, in chunks of 30; a failure or timeout denies everyone (fail closed)
  let sent = 0;
  let failed = 0;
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

        // 8. outbox: one alert per vehicle per incident. The row is written PENDING first and marked SENT only after the MQTT
        // publish succeeds, so a failed publish cannot suppress the alert: the next run retries the same alertId. This is
        // retry plus idempotent handling on the phone (it ignores an alertId it has already played), not exactly-once delivery.
        const t3 = deps.now();
        const bucket = distanceBucketM(c.distanceM);
        let alertId: string;
        let alertT3 = t3;
        if (c.retry && c.prior) {
          const claimed = await deps.repo.claimAlertRetry(incidentId, c.p.deviceId, c.prior.alertId, t3, RETRY_LEASE_MS, MAX_PUBLISH_ATTEMPTS);
          if (!claimed) { denied++; continue; }       // another worker holds it, it was delivered meanwhile, or it ran out of tries
          alertId = c.prior.alertId;
          alertT3 = c.prior.t3;
        } else {
          alertId = deps.newId();
          const won = await deps.repo.putAlertSent(
            { incidentId, deviceId: c.p.deviceId, alertId, level: inc.level, t3, expiresAt: Math.floor(t3 / 1000) + INCIDENT_TTL_S, status: 'PENDING', attempts: 1, leaseUntil: t3 + RETRY_LEASE_MS },
            c.upgrade ? 'POSSIBLE' : undefined,
          );
          if (!won) { denied++; continue; }
        }
        const alert: Alert = {
          alertId, incidentId, level: inc.level, distanceBucketM: bucket, clipId: clipIdFor(inc.level, bucket),
          t0: (inc.level === 'CONFIRMED' ? inc.t0Confirm : undefined) ?? inc.t0First, t1: inc.t1 ?? inc.createdAt, t2: inc.t2 ?? inc.createdAt, t3: alertT3,
          expiresAt: deps.now() + DEFAULTS.alertTtlS * 1000, replay: inc.replay,
          ...(fogReports ? { fogReports } : {}),
          hazardLat: Math.round(inc.lat * 1e5) / 1e5, hazardLon: Math.round(inc.lon * 1e5) / 1e5,
        };
        try {
          await deps.iot.publish(`kohra/alert/${c.p.deviceId}`, alert, { qos: 1 });
        } catch (e) {
          failed++;
          const attempt = c.retry ? (c.prior?.attempts ?? 1) + 1 : 1;      // the claim above counted this try
          logEvent('alert_publish_failed', { incidentId, deviceId: c.p.deviceId, alertId, attempt, retry: c.retry, error: String((e as Error)?.message ?? e).slice(0, 120) });
          if (attempt >= MAX_PUBLISH_ATTEMPTS) {
            // out of tries: this is a warning that never reached the driver. It must be visible, not a quiet PENDING row:
            // a log event (counted by a CloudWatch alarm) and a DENY decision in the public decision log
            logEvent('alert_delivery_exhausted', { incidentId, deviceId: c.p.deviceId, alertId, attempts: attempt });
            decisions.push({ incidentId, tsDevice: `${deps.now()}#${c.p.deviceId}`, decision: 'DENY', determiningPolicies: ['DELIVERY-FAILED'], context: { alertId, attempts: attempt, replay: inc.replay }, expiresAt: Math.floor(now / 1000) + INCIDENT_TTL_S });
          }
          continue;                                    // stays PENDING; the next run retries (until the attempt cap)
        }
        try {
          await deps.repo.markAlertSent(incidentId, c.p.deviceId, alertId);
        } catch (e) {
          // delivered but not recorded: a retry would publish the same alertId again, which the phone ignores
          logEvent('alert_mark_sent_failed', { incidentId, deviceId: c.p.deviceId, alertId, error: String((e as Error)?.message ?? e).slice(0, 120) });
        }
        sent++;
      }
    }
  }

  // 9. every decision is written, ALLOW or DENY, with its reason
  await Promise.all(decisions.map((d) => deps.repo.putDecision(d)));
  logEvent('targets_run', { incidentId, level: inc.level, candidates: fresh.length, sent, denied, failed });
  return { status: 'OPEN', sent, denied, ...(failed ? { failed } : {}) };
}

/** Called by Step Functions every 5 s while the incident is open. */
export const handler = (input: { incidentId: string }) => runTargets(realDeps(), input.incidentId);
