import * as fs from 'fs';
import * as path from 'path';
// eslint-disable-next-line @typescript-eslint/no-var-requires
const cedar = require('@cedar-policy/cedar-wasm/nodejs');
import { registerCorridor } from '../shared/corridor';
import type { AuthResult } from '../shared/decisions';
import { encode } from '../shared/geohash';
import type { Authorizer, AuthRequest, Deps, SnapClient } from '../shared/ports';
import type { Repo } from '../shared/repo';
import type { AlertSent, Decision, Fix, Incident, Level, Position } from '../shared/types';
import { latAt, N_LON, nPoint, sPoint, testCorridor } from './fixtures';

export const T0 = 1_766_030_400_000;

export class MemoryRepo implements Repo {
  incidents = new Map<string, Incident>();
  decisions: Decision[] = [];
  alerts = new Map<string, AlertSent>();
  positions = new Map<string, Position>();
  /** simulate a concurrent stop that created the incident between our query and our put */
  raceOnCreate?: Incident;
  creates = 0;

  async getIncident(id: string) { return this.incidents.get(id); }
  async createIncident(inc: Incident) {
    this.creates++;
    if (this.raceOnCreate) { this.incidents.set(this.raceOnCreate.incidentId, this.raceOnCreate); this.raceOnCreate = undefined; }
    if (this.incidents.has(inc.incidentId)) return false; // ConditionalCheckFailedException
    this.incidents.set(inc.incidentId, { ...inc });
    return true;
  }
  async updateIncident(inc: Incident) {
    const cur = this.incidents.get(inc.incidentId);
    if (!cur || cur.version !== inc.version - 1) return false;
    this.incidents.set(inc.incidentId, { ...inc });
    return true;
  }
  async openIncidents(corridorDir: string, sinceMs: number) {
    return [...this.incidents.values()].filter((i) => i.corridorDir === corridorDir && i.status === 'OPEN' && i.createdAt >= sinceMs);
  }
  async putDecision(d: Decision) { this.decisions.push(d); }
  async putAlertSent(a: AlertSent, upgradeFrom?: Level) {
    const key = `${a.incidentId}#${a.deviceId}`;
    const cur = this.alerts.get(key);
    if (upgradeFrom ? cur?.level !== upgradeFrom : !!cur) return false;
    this.alerts.set(key, a);
    return true;
  }
  async getAlertSent(incidentId: string, deviceId: string) { return this.alerts.get(`${incidentId}#${deviceId}`); }
  async claimAlertRetry(incidentId: string, deviceId: string, alertId: string, now: number, leaseMs: number, maxAttempts: number) {
    const cur = this.alerts.get(`${incidentId}#${deviceId}`);
    if (!cur || cur.alertId !== alertId || cur.status !== 'PENDING') return false;
    if (cur.leaseUntil !== undefined && cur.leaseUntil >= now) return false;
    if ((cur.attempts ?? 0) >= maxAttempts) return false;
    this.alerts.set(`${incidentId}#${deviceId}`, { ...cur, leaseUntil: now + leaseMs, attempts: (cur.attempts ?? 0) + 1 });
    return true;
  }
  async markAlertSent(incidentId: string, deviceId: string, alertId: string) {
    const cur = this.alerts.get(`${incidentId}#${deviceId}`);
    if (cur && cur.alertId === alertId) { const { leaseUntil: _l, ...rest } = cur; this.alerts.set(`${incidentId}#${deviceId}`, { ...rest, status: 'SENT' }); }
  }
  async positionsInCells(cells: string[], sinceTs: number) {
    return [...this.positions.values()].filter((p) => cells.includes(p.geohash5) && p.ts >= sinceTs);
  }
  async latestPosition(deviceId: string) { return this.positions.get(deviceId); }

  putPosition(p: Position) { this.positions.set(p.deviceId, p); }
  reasons(): string[] { return this.decisions.flatMap((d) => d.determiningPolicies); }
}

/** Snaps every trace to its own last point, with high confidence, unless told to fail or hang. */
export class FakeSnap implements SnapClient {
  mode: 'ok' | 'fail' | 'hang' = 'ok';
  confidencePct = 90;
  calls = 0;
  async snap(trace: Fix[], _mode: 'Car' | 'Truck', timeoutMs: number) {
    this.calls++;
    if (this.mode === 'fail') throw new Error('SnapToRoads unavailable');
    if (this.mode === 'hang') await new Promise((_, rej) => setTimeout(() => rej(new Error('timed out')), Math.min(timeoutMs, 20)));
    const last = trace[trace.length - 1];
    return { lat: last.lat, lon: last.lon, confidencePct: this.confidencePct };
  }
}

const DIR = path.join(__dirname, '..', '..', 'policies');
const policies: Record<string, string> = Object.fromEntries(
  fs.readdirSync(DIR).filter((f) => f.endsWith('.cedar')).map((f) => [f.replace('.cedar', ''), fs.readFileSync(path.join(DIR, f), 'utf-8')]),
);
const schema = JSON.parse(fs.readFileSync(path.join(DIR, 'schema.cedarschema.json'), 'utf-8'));

/** The real Cedar engine and the real policy files, standing in for Verified Permissions. */
export class CedarAuthorizer implements Authorizer {
  mode: 'ok' | 'throw' = 'ok';
  calls = 0;
  async batchIsAuthorized(requests: AuthRequest[]): Promise<AuthResult[]> {
    this.calls++;
    if (this.mode === 'throw') throw new Error('Verified Permissions timed out');
    return requests.map((r) => {
      const out = cedar.isAuthorized({
        principal: { type: 'Kohra::Device', id: r.deviceId }, action: { type: 'Kohra::Action', id: 'SendAlert' },
        resource: { type: 'Kohra::Incident', id: r.incidentId }, context: r.context, policies: { staticPolicies: policies }, entities: [], schema,
      });
      return { decision: out.response.decision, determiningPolicies: out.response.diagnostics.reason.map((policyId: string) => ({ policyId })) };
    });
  }
}

export function makeDeps(over: Partial<Deps> = {}) {
  const repo = new MemoryRepo();
  const snap = new FakeSnap();
  const authorizer = new CedarAuthorizer();
  const started: string[] = [];
  const published: { topic: string; payload: Record<string, unknown>; qos?: number }[] = [];
  let now = T0;
  let n = 0;
  const deps: Deps & { clock: { advance(ms: number): void; set(t: number): void } } = {
    repo, snap, authorizer,
    workflow: { async start(id: string) { started.push(id); return `arn:aws:states:ap-south-1:000000000000:execution:incident:${id}`; } },
    iot: { async publish(topic: string, payload: object, opts?: { qos?: 0 | 1 }) { published.push({ topic, payload: payload as Record<string, unknown>, qos: opts?.qos }); } },
    now: () => now,
    newId: () => `id-${++n}`,
    clock: { advance: (ms: number) => { now += ms; }, set: (t: number) => { now = t; } },
    ...over,
  };
  registerCorridor('dme-nuh', testCorridor('dme-nuh'));
  return { deps, repo, snap, authorizer, started, published };
}

/** A stop event on the N carriageway at a chainage; the trace shows the vehicle arriving from the south. */
export function stopEvent(deviceId: string, chainageM: number, t0 = T0, over: Record<string, unknown> = {}) {
  const p = nPoint(chainageM);
  return {
    eventId: `e-${deviceId}-${t0}`, deviceId, type: 'STOP' as const, t0, lat: p.lat, lon: p.lon, accM: 7, fixAgeMs: 600, rule: 'DROP_4S' as const,
    replay: false,
    trace: [nPoint(chainageM - 40), nPoint(chainageM - 20), p].map((q, i) => ({ ts: t0 - (3 - i) * 1000, lat: q.lat, lon: q.lon, speedKmh: 60 - i * 20, headingDeg: 0 })),
    ...over,
  };
}

/** A phone on N, `behindM` metres behind the stop, moving at `speed`. `ts` defaults to the fake clock. */
export function phone(deviceId: string, stopChainageM: number, behindM: number, ts: number, over: Partial<Position> = {}): Position {
  const q = nPoint(stopChainageM - behindM);
  return {
    deviceId, ts, lat: q.lat, lon: q.lon, accM: 8, speedKmh: 75, headingDeg: 0, geohash5: encode(q.lat, q.lon), fogDrive: true, vehicleType: 'CAR',
    recent: [nPoint(stopChainageM - behindM - 40), nPoint(stopChainageM - behindM - 20)].map((r, i) => ({ ts: ts - (2 - i) * 1000, lat: r.lat, lon: r.lon, speedKmh: 75, headingDeg: 0 })),
    expiresAt: Math.floor(ts / 1000) + 300, replay: false, ...over,
  };
}

/** A phone on the S carriageway heading south, at the same height as `chainageM` of N, clear of the service road. */
export function oppositePhone(deviceId: string, atNChainageM: number, ts: number): Position {
  const q = sPoint(10_000 - atNChainageM, -6);
  return {
    deviceId, ts, lat: q.lat, lon: q.lon, accM: 8, speedKmh: 75, headingDeg: 180, geohash5: encode(q.lat, q.lon), fogDrive: true, vehicleType: 'CAR',
    recent: [sPoint(10_000 - atNChainageM - 40, -6), sPoint(10_000 - atNChainageM - 20, -6)].map((r, i) => ({ ts: ts - (2 - i) * 1000, lat: r.lat, lon: r.lon, speedKmh: 75, headingDeg: 180 })),
    expiresAt: Math.floor(ts / 1000) + 300, replay: false,
  };
}

export { latAt, N_LON };
