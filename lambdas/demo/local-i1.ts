// Local demo: the real handlers, real corridor files, real replay traces and the real Cedar engine,
// with in-memory AWS. Scenario I1: A stops, B approaches from 1.8 km, a synthetic S1 stops 45 s later.
import * as fs from 'fs';
import * as path from 'path';
import { processStop } from '../candidate/handler';
import { runTargets } from '../targets/handler';
import { encode } from '../shared/geohash';
import { CedarAuthorizer, FakeSnap, MemoryRepo, T0 } from '../test/fakes';

const DATA = path.join(__dirname, '..', '..', 'data', 'traces', 'dme-nuh');
type Row = { t: number; lat: number; lon: number; accM: number; speedKmh: number; headingDeg: number | null };
const load = (n: string): Row[] => fs.readFileSync(path.join(DATA, `${n}.csv`), 'utf-8').trim().split('\n').slice(1).map((l) => {
  const [t, lat, lon, a, v, h] = l.split(','); return { t: +t, lat: +lat, lon: +lon, accM: +a, speedKmh: +v, headingDeg: h ? +h : null };
});
const A = load('A_stop'), B = load('B_approach'), S1 = load('S1_second_stop');
const stopIdx = (r: Row[]) => r.findIndex((x) => x.speedKmh < 5);

(async () => {
  let now = T0;
  const repo = new MemoryRepo();
  const log: string[] = [];
  const published: { t: number; topic: string; p: any }[] = [];
  const deps: any = {
    repo, snap: new FakeSnap(), authorizer: new CedarAuthorizer(), now: () => now, newId: () => `alert-${published.length + 1}`,
    workflow: { async start(id: string) { log.push(`  Step Functions run started for incident ${id.slice(0, 8)}`); return 'arn'; } },
    events: { async put(_t: string, d: any) { log.push(`  EventBridge IncidentStateChanged: ${d.level} ${d.status}`); } },
    iot: { async publish(topic: string, p: any) { published.push({ t: Math.round((now - T0) / 1000), topic, p }); } },
  };
  const stopEv = (who: string, rows: Row[], i: number) => ({
    eventId: `e-${who}`, deviceId: who, type: 'STOP' as const, t0: T0 + rows[i].t, lat: rows[i].lat, lon: rows[i].lon, accM: rows[i].accM, fixAgeMs: 500,
    rule: 'DROP_4S' as const, replay: false,
    trace: rows.slice(Math.max(0, i - 9), i + 1).map((r) => ({ ts: T0 + r.t, lat: r.lat, lon: r.lon, speedKmh: r.speedKmh, headingDeg: r.headingDeg })),
  });
  const aStop = stopIdx(A), s1Stop = stopIdx(S1);
  console.log(`Scenario I1 on the real data/corridors/dme-nuh + traces. A stops at t=${aStop}s, S1 stops at t=${s1Stop}s.\n`);
  let incidentId = '';
  for (let s = 0; s <= 100; s++) {
    now = T0 + s * 1000;
    const b = B[Math.min(s, B.length - 1)];
    repo.putPosition({ deviceId: 'phone-B', ts: now, lat: b.lat, lon: b.lon, accM: b.accM, speedKmh: b.speedKmh, headingDeg: b.headingDeg, geohash5: encode(b.lat, b.lon), fogDrive: true, vehicleType: 'CAR',
      recent: B.slice(Math.max(0, s - 3), s).map((r, k) => ({ ts: now - (3 - k) * 1000, lat: r.lat, lon: r.lon, speedKmh: r.speedKmh, headingDeg: r.headingDeg })), expiresAt: 0, replay: false });
    const before = published.length;
    if (s === aStop) { const r: any = await processStop(deps, stopEv('phone-A', A, aStop)); incidentId = r.incidentId; console.log(`t=${s}s  phone A STOP (DROP_4S) -> ${r.status} ${r.level}`); log.splice(0).forEach((l) => console.log(l)); }
    if (s === s1Stop) { const r: any = await processStop(deps, stopEv('replay-T001-S1', S1, s1Stop)); console.log(`t=${s}s  SIMULATED S1 stops -> ${r.status} ${r.level}`); log.splice(0).forEach((l) => console.log(l)); }
    if (incidentId && s % 5 === 0 && s > aStop) { const r = await runTargets(deps, incidentId); if (r.status === 'CLOSED') break; }
    for (const p of published.slice(before)) console.log(`t=${s}s  ALERT -> ${p.topic}: ${p.p.level} ${p.p.clipId} (${p.p.distanceBucketM} m bucket)`);
  }
  console.log('\nDecision log (every ALLOW and DENY with the policy that decided it):');
  for (const d of repo.decisions.slice(0, 40)) console.log(`  ${d.tsDevice.split('#')[0] ? Math.round((+d.tsDevice.split('#')[0] - T0) / 1000) : ''}s ${d.tsDevice.split('#')[1].padEnd(8)} ${d.decision.padEnd(5)} ${d.determiningPolicies.join(', ')}  (tth ${(d.context as any).timeToHazardS}s, dist ${(d.context as any).upstreamDistanceM} m)`);
  const inc = repo.incidents.get(incidentId)!; console.log(`\nIncident ${incidentId.slice(0, 8)}: level ${inc.level}, stopped devices ${inc.stoppedDevices.join(', ')}, chainage ${Math.round(inc.chainageM)} m, status ${inc.status}`);
  console.log(`Alerts sent: ${published.length}  (one per vehicle per level: B got ${published.filter((p) => p.topic.endsWith('phone-B')).map((p) => p.p.level).join(' then ')})`);
})();
