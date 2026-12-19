import { processStop } from '../candidate/handler';
import { runTargets } from '../targets/handler';
import { T0, makeDeps, oppositePhone, phone, stopEvent } from './fakes';

const CH = 3000;

/** An incident created by a real stop, with targets suppressed so each test drives runTargets itself. */
async function setup(level: 'POSSIBLE' | 'CONFIRMED' = 'POSSIBLE', over: Parameters<typeof makeDeps>[0] = {}) {
  const ctx = makeDeps({ runTargets: async () => undefined, ...over });
  const first = (await processStop(ctx.deps, stopEvent('stopper', CH, T0))) as { incidentId: string };
  if (level === 'CONFIRMED') await processStop(ctx.deps, stopEvent('stopper', CH, T0 + 1000, { type: 'SOS', rule: undefined }));
  return { ...ctx, id: first.incidentId };
}

describe('decision log', () => {
  test('every decision for a replayed drive says so, and one for a real drive says it is not', async () => {
    const sim = makeDeps({ runTargets: async () => undefined });
    const { incidentId } = (await processStop(sim.deps, stopEvent('sim-stopper', CH, T0, { replay: true }))) as { incidentId: string };
    await processStop(sim.deps, stopEvent('sim-stopper', CH, T0 + 1000, { replay: true, type: 'SOS', rule: undefined }));
    sim.repo.putPosition(phone('sim-phone', CH, 1000, sim.deps.now(), { replay: true }));
    sim.repo.putPosition({ ...oppositePhone('sim-opposite', CH - 800, sim.deps.now()), replay: true });
    await runTargets(sim.deps, incidentId);
    const mine = sim.repo.decisions.filter((d) => d.incidentId === incidentId);
    expect(mine.length).toBeGreaterThanOrEqual(2);
    expect(mine.every((d) => d.context.replay === true)).toBe(true);

    const real = await setup('CONFIRMED');
    real.repo.putPosition(phone('real-phone', CH, 1000, real.deps.now()));
    await runTargets(real.deps, real.id);
    const theirs = real.repo.decisions.filter((d) => d.incidentId === real.id);
    expect(theirs.length).toBeGreaterThanOrEqual(1);
    expect(theirs.every((d) => d.context.replay === false)).toBe(true);
  });
});

describe('a malformed stored position', () => {
  test('is skipped and logged; it neither crashes targeting nor stops the good phones being warned', async () => {
    const ctx = await setup('CONFIRMED');
    const now = ctx.deps.now();
    ctx.repo.putPosition(phone('good-phone', CH, 1000, now));
    const poison = { ...phone('poison-1', CH, 900, now) } as Record<string, unknown>;
    ctx.repo.putPosition({ ...poison, deviceId: 'poison-1', recent: 'not a list' } as never);
    ctx.repo.putPosition({ ...poison, deviceId: 'poison-2', lat: 'x' } as never);
    ctx.repo.putPosition({ ...poison, deviceId: 'poison-3', speedKmh: undefined, headingDeg: 'north' } as never);
    const r = await runTargets(ctx.deps, ctx.id);
    expect(r.sent).toBe(1);                                                    // the good phone was still warned
    const bad = ctx.repo.decisions.filter((d) => d.tsDevice.includes('poison'));
    expect(bad.map((d) => d.tsDevice.split('#')[1]).sort()).toEqual(['poison-1', 'poison-3']);   // poison-2 (text latitude) never gets past the distance filter
    expect(bad.every((d) => d.decision === 'DENY' && d.determiningPolicies.includes('MALFORMED'))).toBe(true);
  });
});

describe('closing', () => {
  test('POSSIBLE at 121 s is CLOSED', async () => {
    const { deps, repo, id } = await setup();
    deps.clock.advance(121_000);
    expect(await runTargets(deps, id)).toEqual({ status: 'CLOSED', sent: 0, denied: 0 });
    expect(repo.incidents.get(id)!.status).toBe('CLOSED');
  });

  test('POSSIBLE at 119 s is still open', async () => {
    const { deps, id } = await setup();
    deps.clock.advance(119_000);
    expect((await runTargets(deps, id)).status).toBe('OPEN');
  });

  test('CONFIRMED with every stopped device now above 30 km/h is CLOSED', async () => {
    const { deps, repo, id } = await setup('CONFIRMED');
    deps.clock.advance(60_000);
    repo.putPosition(phone('stopper', CH, 0, deps.now(), { speedKmh: 35 }));
    expect((await runTargets(deps, id)).status).toBe('CLOSED');
  });

  test('CONFIRMED stays open while a stopped device is still slow, or silent', async () => {
    const { deps, repo, id } = await setup('CONFIRMED');
    deps.clock.advance(60_000);
    repo.putPosition(phone('stopper', CH, 0, deps.now(), { speedKmh: 5 }));
    expect((await runTargets(deps, id)).status).toBe('OPEN');
    repo.positions.delete('stopper');
    expect((await runTargets(deps, id)).status).toBe('OPEN');
  });

  test('an incident older than 1,200 s is CLOSED', async () => {
    const { deps, id } = await setup('CONFIRMED');
    deps.clock.advance(1_201_000);
    expect((await runTargets(deps, id)).status).toBe('CLOSED');
  });

  test('a closed or unknown incident does nothing', async () => {
    const { deps, id, published } = await setup();
    deps.clock.advance(130_000);
    await runTargets(deps, id);
    expect(await runTargets(deps, id)).toEqual({ status: 'CLOSED', sent: 0, denied: 0 });
    expect(await runTargets(deps, 'nope')).toEqual({ status: 'CLOSED', sent: 0, denied: 0 });
    expect(published).toEqual([]);
  });
});

describe('alerts', () => {
  test('CONFIRMED: a phone on the same carriageway 1.8 km behind at 75 km/h gets exactly one alert', async () => {
    const { deps, repo, id, published } = await setup('CONFIRMED');
    repo.putPosition(phone('b', CH, 1800, deps.now()));
    const r = await runTargets(deps, id);
    expect(r).toEqual({ status: 'OPEN', sent: 1, denied: 0 });
    expect(published).toHaveLength(1);
    const { topic, payload, qos } = published[0];
    expect(topic).toBe('kohra/alert/b');
    expect(qos).toBe(1);
    expect(payload).toMatchObject({ incidentId: id, level: 'CONFIRMED', distanceBucketM: 2000, clipId: 'confirmed_2000', replay: false });
    expect(payload.expiresAt).toBe((payload.t3 as number) + 30_000);
    expect(payload.t0).toBe(T0 + 1000); // CONFIRMED: t0 is the confirming event (the SOS), not the first stop
    // a second run publishes nothing: the AlertsSent condition fails
    expect(await runTargets(deps, id)).toMatchObject({ sent: 0 });
    expect(published).toHaveLength(1);
  });

  test('POSSIBLE: a phone 700 m behind gets the chime only; a phone 1.8 km behind (86 s away) gets nothing', async () => {
    const { deps, repo, id, published } = await setup();
    repo.putPosition(phone('near', CH, 700, deps.now()));
    repo.putPosition(phone('far', CH, 1800, deps.now()));
    await runTargets(deps, id);
    expect(published.map((p) => p.topic)).toEqual(['kohra/alert/near']);
    expect(published[0].payload).toMatchObject({ level: 'POSSIBLE', clipId: 'possible_chime', distanceBucketM: 500 });
  });

  test('Upgrade: a POSSIBLE alert already sent, then CONFIRMED, sends exactly one more', async () => {
    const { deps, repo, id, published } = await setup();
    repo.putPosition(phone('b', CH, 600, deps.now()));
    await runTargets(deps, id);
    expect(published.map((p) => p.payload.level)).toEqual(['POSSIBLE']);
    deps.clock.advance(5_000);
    await processStop(deps, stopEvent('stopper', CH, deps.now(), { type: 'SOS', rule: undefined })); // confirms (targets suppressed)
    repo.putPosition(phone('b', CH, 400, deps.now()));
    await runTargets(deps, id);
    expect(published.map((p) => p.payload.level)).toEqual(['POSSIBLE', 'CONFIRMED']);
    await runTargets(deps, id);
    expect(published).toHaveLength(2); // and never a third
  });

  test('a phone that arrives later is warned by a later pass', async () => {
    const { deps, repo, id, published } = await setup('CONFIRMED');
    repo.putPosition(phone('first', CH, 900, deps.now()));
    await runTargets(deps, id);
    deps.clock.advance(5_000);
    repo.putPosition(phone('first', CH, 600, deps.now()));
    repo.putPosition(phone('late', CH, 1200, deps.now()));
    await runTargets(deps, id);
    expect(published.map((p) => p.topic).sort()).toEqual(['kohra/alert/first', 'kohra/alert/late']);
  });

  test('the stopped phones themselves are never alerted', async () => {
    const { deps, repo, id, published } = await setup('CONFIRMED');
    repo.putPosition(phone('stopper', CH, 0, deps.now(), { speedKmh: 0 }));
    await runTargets(deps, id);
    expect(published).toEqual([]);
  });
});

describe('refusals (every one is in the decision log with its reason)', () => {
  test('a phone on the opposite carriageway: no publish, F-WRONG-CARRIAGEWAY', async () => {
    const { deps, repo, id, published } = await setup('CONFIRMED');
    repo.putPosition(oppositePhone('opp', CH - 800, deps.now()));
    const r = await runTargets(deps, id);
    expect(published).toEqual([]);
    expect(r.denied).toBe(1);
    expect(repo.reasons()).toContain('F-WRONG-CARRIAGEWAY');
  });

  // T5 (the plan's "vehicle already ahead of the incident"): on the right carriageway, going the right way, inside the 3,200 m
  // candidate range, but already PAST the stopped vehicle. The warning is about something behind it, so it is refused.
  test('a vehicle already ahead of the stopped vehicle, same carriageway and direction: no alert, F-WRONG-CARRIAGEWAY', async () => {
    for (const level of ['POSSIBLE', 'CONFIRMED'] as const) {
      const { deps, repo, id, published } = await setup(level);
      repo.putPosition(phone('ahead', CH, -600, deps.now()));            // 600 m past the stop, heading 0 on N, 75 km/h
      const r = await runTargets(deps, id);
      expect(published).toEqual([]);
      expect(r.denied).toBe(1);
      expect(repo.reasons()).toContain('F-WRONG-CARRIAGEWAY');
      const d = repo.decisions.find((x) => x.tsDevice.endsWith('#ahead'))!;
      expect(d).toMatchObject({ decision: 'DENY', determiningPolicies: ['F-WRONG-CARRIAGEWAY'] });
      expect(d.context).toMatchObject({ sameCarriageway: true, upstream: false });   // the road and the direction are right; only the side of the stop is wrong
      expect(repo.alerts.size).toBe(0);                                              // no AlertsSent row either
    }
  });

  test('the boundary: exactly at the stop is not upstream, one metre behind it is', async () => {
    const { deps, repo, id, published } = await setup('CONFIRMED');
    repo.putPosition(phone('at-stop', CH, 0, deps.now(), { speedKmh: 40 }));
    repo.putPosition(phone('just-behind', CH, 1, deps.now()));
    await runTargets(deps, id);
    const atStop = repo.decisions.find((x) => x.tsDevice.endsWith('#at-stop'))!;
    expect(atStop).toMatchObject({ decision: 'DENY', determiningPolicies: ['F-WRONG-CARRIAGEWAY'] });
    expect(atStop.context).toMatchObject({ upstream: false });
    const behind = repo.decisions.find((x) => x.tsDevice.endsWith('#just-behind'))!;
    expect(behind.context).toMatchObject({ upstream: true, sameCarriageway: true });
    expect(published.map((p) => p.topic)).not.toContain('kohra/alert/at-stop');
  });

  test('ahead of the stop it is refused at any distance in range, and a vehicle behind it is still warned', async () => {
    const { deps, repo, id, published } = await setup('CONFIRMED');
    for (const [name, ahead] of [['a1', 50], ['a2', 600], ['a3', 1500], ['a4', 2500]] as const) repo.putPosition(phone(name, CH, -ahead, deps.now()));
    repo.putPosition(phone('behind', CH, 1000, deps.now()));
    const r = await runTargets(deps, id);
    expect(r.denied).toBe(4);
    for (const name of ['a1', 'a2', 'a3', 'a4']) {
      expect(repo.decisions.find((x) => x.tsDevice.endsWith(`#${name}`))).toMatchObject({ decision: 'DENY', determiningPolicies: ['F-WRONG-CARRIAGEWAY'] });
      expect(published.map((p) => p.topic)).not.toContain(`kohra/alert/${name}`);
    }
    expect(published.map((p) => p.topic)).toContain('kohra/alert/behind');           // the rule is about the side of the stop, nothing else changed
  });

  test('Fog Drive off on the recipient: DENY F-FOG-DRIVE-OFF', async () => {
    const { deps, repo, id, published } = await setup('CONFIRMED');
    repo.putPosition(phone('b', CH, 1000, deps.now(), { fogDrive: false }));
    await runTargets(deps, id);
    expect(published).toEqual([]);
    expect(repo.decisions.find((d) => d.tsDevice.endsWith('#b'))).toMatchObject({ decision: 'DENY', determiningPolicies: ['F-FOG-DRIVE-OFF'] });
  });

  test('bad recipient GPS (45 m): DENY F-RECIPIENT-GPS', async () => {
    const { deps, repo, id } = await setup('CONFIRMED');
    repo.putPosition(phone('b', CH, 1000, deps.now(), { accM: 45 }));
    await runTargets(deps, id);
    expect(repo.reasons()).toContain('F-RECIPIENT-GPS');
  });

  test('SnapToRoads confidence below 70 percent: DENY F-AMBIGUOUS-ROAD', async () => {
    const { deps, repo, id, snap, published } = await setup('CONFIRMED');
    snap.confidencePct = 69;
    repo.putPosition(phone('b', CH, 1000, deps.now()));
    await runTargets(deps, id);
    expect(published).toEqual([]);
    expect(repo.reasons()).toContain('F-AMBIGUOUS-ROAD');
  });

  test('a phone off the corridor: F-OUTSIDE-CORRIDOR, and no SnapToRoads call is spent on it', async () => {
    const { deps, repo, id, snap } = await setup('CONFIRMED');
    const calls = snap.calls;
    const p = phone('b', CH, 1000, deps.now());
    repo.putPosition({ ...p, lon: p.lon - 0.001 }); // about 100 m west
    await runTargets(deps, id);
    expect(repo.reasons()).toContain('F-OUTSIDE-CORRIDOR');
    expect(snap.calls).toBe(calls);
  });

  test('F1: Verified Permissions throws or times out: no alert, F-UNAVAILABLE logged', async () => {
    const { deps, repo, id, published, authorizer } = await setup('CONFIRMED');
    authorizer.mode = 'throw';
    repo.putPosition(phone('b', CH, 1000, deps.now()));
    const r = await runTargets(deps, id);
    expect(published).toEqual([]);
    expect(r).toMatchObject({ sent: 0, denied: 1 });
    expect(repo.reasons()).toContain('F-UNAVAILABLE');
    expect(repo.alerts.size).toBe(0);
  });

  test('SnapToRoads failing for a recipient: no alert, F-UNAVAILABLE', async () => {
    const { deps, repo, id, published, snap } = await setup('CONFIRMED');
    snap.mode = 'fail';
    repo.putPosition(phone('b', CH, 1000, deps.now()));
    await runTargets(deps, id);
    expect(published).toEqual([]);
    expect(repo.reasons()).toContain('F-UNAVAILABLE');
  });

  test('a stale position (older than 10 s) is not a candidate', async () => {
    const { deps, repo, id, published } = await setup('CONFIRMED');
    repo.putPosition(phone('b', CH, 1000, deps.now() - 11_000));
    expect(await runTargets(deps, id)).toEqual({ status: 'OPEN', sent: 0, denied: 0 });
    expect(published).toEqual([]);
    expect(repo.decisions.filter((d) => d.tsDevice.endsWith('#b'))).toEqual([]);
  });

  test('Review Focus 1: a replay incident never targets a real phone, and the reverse', async () => {
    const real = await setup('CONFIRMED');
    real.repo.putPosition(phone('sim-phone', CH, 1000, real.deps.now(), { replay: true }));
    await runTargets(real.deps, real.id);
    expect(real.published).toEqual([]);

    const sim = makeDeps({ runTargets: async () => undefined });
    const { incidentId } = (await processStop(sim.deps, stopEvent('sim-stopper', CH, T0, { replay: true }))) as { incidentId: string };
    await processStop(sim.deps, stopEvent('sim-stopper', CH, T0 + 1000, { replay: true, type: 'SOS', rule: undefined }));
    sim.repo.putPosition(phone('real-phone', CH, 1000, sim.deps.now(), { replay: false }));
    await runTargets(sim.deps, incidentId);
    expect(sim.published).toEqual([]);
    sim.repo.putPosition(phone('sim-phone', CH, 1000, sim.deps.now(), { replay: true }));
    await runTargets(sim.deps, incidentId);
    expect(sim.published.map((p) => p.topic)).toEqual(['kohra/alert/sim-phone']);
    expect(sim.published[0].payload.replay).toBe(true);
  });

  test('every ALLOW is logged too, with P-PERMIT', async () => {
    const { deps, repo, id } = await setup('CONFIRMED');
    repo.putPosition(phone('b', CH, 1000, deps.now()));
    await runTargets(deps, id);
    expect(repo.decisions.find((d) => d.tsDevice.endsWith('#b'))).toMatchObject({ decision: 'ALLOW', determiningPolicies: ['P-PERMIT'] });
  });
});

describe('emergency switches', () => {
  test('SNAP_MODE off: alerts still flow, confidence is 100 and every decision records snap off', async () => {
    const { deps, repo, id, snap, published } = await setup('CONFIRMED', { snapMode: 'off' });
    snap.mode = 'fail';
    repo.putPosition(phone('b', CH, 1000, deps.now()));
    await runTargets(deps, id);
    expect(published).toHaveLength(1);
    const d = repo.decisions.find((x) => x.tsDevice.endsWith('#b'))!;
    expect(d.context).toMatchObject({ snap: 'off', matchConfidencePct: 100 });
  });

  test('SNAP_MODE off keeps the wrong-carriageway refusal', async () => {
    const { deps, repo, id, published } = await setup('CONFIRMED', { snapMode: 'off' });
    repo.putPosition(oppositePhone('opp', CH - 800, deps.now()));
    await runTargets(deps, id);
    expect(published).toEqual([]);
    expect(repo.reasons()).toContain('F-WRONG-CARRIAGEWAY');
  });

  test('AVP_TIMEOUT_MS can raise the policy timeout, and the default is 800 ms', () => {
    const { avpTimeoutMs } = require('../targets/handler');
    delete process.env.AVP_TIMEOUT_MS;
    expect(avpTimeoutMs()).toBe(800);
    process.env.AVP_TIMEOUT_MS = '1200';
    expect(avpTimeoutMs()).toBe(1200);
    delete process.env.AVP_TIMEOUT_MS;
  });
});
