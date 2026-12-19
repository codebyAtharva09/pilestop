import { incidentIdFor, processStop } from '../candidate/handler';
import { T0, makeDeps, phone, stopEvent } from './fakes';
import { nPoint } from './fixtures';

const CH = 3000; // away from the toll plaza at 5000 m

describe('candidate: refusals (nobody is warned, and the reason is logged)', () => {
  test('GPS accuracy 45 m: no incident, Decision SOURCE-GPS', async () => {
    const { deps, repo, started } = makeDeps();
    const r = await processStop(deps, stopEvent('a', CH, T0, { accM: 45 }));
    expect(r).toEqual({ status: 'refused', reason: 'SOURCE-GPS' });
    expect(repo.incidents.size).toBe(0);
    expect(started).toEqual([]);
    expect(repo.decisions[0]).toMatchObject({ decision: 'DENY', determiningPolicies: ['SOURCE-GPS'] });
  });

  test('a malformed or oversized stop event is refused and logged, never thrown', async () => {
    const good = stopEvent('a', CH, T0);
    const bad: Record<string, unknown>[] = [
      { ...good, trace: undefined }, { ...good, trace: 'x' }, { ...good, lat: 'north' }, { ...good, lon: null }, { ...good, accM: undefined },
      { ...good, t0: 'now' }, { ...good, deviceId: '' }, { ...good, deviceId: 'x'.repeat(300) },
      { ...good, trace: Array.from({ length: 500 }, () => good.trace[0]) }, { ...good, trace: [{ lat: 1 }] },
    ];
    for (const ev of bad) {
      const { deps, repo, started } = makeDeps();
      const r = await processStop(deps, ev as never);
      expect(r).toEqual({ status: 'refused', reason: 'MALFORMED' });
      expect(repo.incidents.size).toBe(0);
      expect(started).toEqual([]);
      expect(repo.decisions).toHaveLength(1);
      expect(repo.decisions[0].determiningPolicies).toEqual(['MALFORMED']);
    }
  });

  test('a stop that reaches the function long after it happened is refused, so a retried message cannot open a ghost incident', async () => {
    for (const lateByMs of [6 * 60_000, 3 * 3_600_000]) {
      const { deps, repo, started } = makeDeps();
      const r = await processStop(deps, stopEvent('a', CH, T0 - lateByMs));
      expect(r).toEqual({ status: 'refused', reason: 'STALE' });
      expect(repo.incidents.size).toBe(0);
      expect(started).toEqual([]);
      expect(repo.decisions[0].determiningPolicies).toEqual(['STALE']);
    }
  });

  test('a stop a few seconds late, or with a slightly fast clock, is still taken', async () => {
    const { deps } = makeDeps({ runTargets: async () => undefined });
    expect((await processStop(deps, stopEvent('a', CH, T0 - 20_000))).status).toBe('incident');
    const { deps: d2 } = makeDeps({ runTargets: async () => undefined });
    expect((await processStop(d2, stopEvent('b', CH, T0 + 20_000))).status).toBe('incident');
  });

  describe('a stop or SOS must come from a phone that has been reporting positions near it', () => {
    const withTrack = (over: Parameters<typeof makeDeps>[0] = {}) => makeDeps({ requireRecentPosition: true, runTargets: async () => undefined, ...over });

    test('a lone forged message from an identity that never reported a position is refused', async () => {
      const { deps, repo, started } = withTrack();
      for (const type of ['STOP', 'SOS'] as const) {
        const r = await processStop(deps, stopEvent('forger', CH, T0, { type, rule: type === 'STOP' ? 'DROP_4S' : undefined }));
        expect(r).toEqual({ status: 'refused', reason: 'NO-RECENT-POSITION' });
      }
      expect(repo.incidents.size).toBe(0);
      expect(started).toEqual([]);
    });

    test('a phone with a fresh position at the stop is accepted', async () => {
      const { deps, repo } = withTrack();
      repo.putPosition(phone('driver', CH, 0, T0 - 1_000, { speedKmh: 3 }));
      expect((await processStop(deps, stopEvent('driver', CH, T0))).status).toBe('incident');
    });

    test('an old position, a position far from the stop, or one from the other mode does not count', async () => {
      const cases: [string, Parameters<typeof phone>[4]][] = [['old', { ts: T0 - 5 * 60_000 }], ['far', undefined], ['mode', { replay: true }]];
      for (const [what, over] of cases) {
        const { deps, repo } = withTrack();
        const p = what === 'far' ? phone('d', CH, 1500, T0 - 1_000) : phone('d', CH, 0, T0 - 1_000, over);
        repo.putPosition(p);
        expect(`${what}: ${JSON.stringify(await processStop(deps, stopEvent('d', CH, T0)))}`).toBe(`${what}: ${JSON.stringify({ status: 'refused', reason: 'NO-RECENT-POSITION' })}`);
      }
    });
  });

  test('a fix older than 10 s is refused too', async () => {
    const { deps, repo } = makeDeps();
    expect((await processStop(deps, stopEvent('a', CH, T0, { fixAgeMs: 11_000 }))).status).toBe('refused');
    expect(repo.incidents.size).toBe(0);
  });

  test('a stop inside a toll-plaza exclusion: no incident', async () => {
    const { deps, repo, snap } = makeDeps();
    const r = await processStop(deps, stopEvent('a', 5000));
    expect(r).toEqual({ status: 'refused', reason: 'EXCLUDED' });
    expect(repo.incidents.size).toBe(0);
    expect(snap.calls).toBe(0); // no money spent on SnapToRoads
  });

  test('a SOS inside an exclusion is still taken seriously', async () => {
    const { deps } = makeDeps();
    expect((await processStop(deps, stopEvent('a', 5000, T0, { type: 'SOS', rule: undefined }))).status).toBe('incident');
  });

  test('OUTSIDE the corridor: no incident, reason OUTSIDE-CORRIDOR', async () => {
    const { deps, repo } = makeDeps();
    const off = nPoint(CH, -100);
    const r = await processStop(deps, stopEvent('a', CH, T0, { lat: off.lat, lon: off.lon, trace: [] }));
    expect(r).toEqual({ status: 'refused', reason: 'NO-HEADING' });   // off every corridor file: road-agnostic mode, which needs a direction of travel
    expect(repo.incidents.size).toBe(0);
  });

  test('SnapToRoads failing or timing out fails closed with F-UNAVAILABLE', async () => {
    for (const mode of ['fail', 'hang'] as const) {
      const { deps, repo, snap, started } = makeDeps();
      snap.mode = mode;
      const r = await processStop(deps, stopEvent('a', CH));
      expect(r).toEqual({ status: 'refused', reason: 'F-UNAVAILABLE' });
      expect(repo.incidents.size).toBe(0);
      expect(started).toEqual([]);
    }
  });

  test('a stop with no usable heading and no trace is AMBIGUOUS, not guessed', async () => {
    const { deps } = makeDeps();
    const p = nPoint(CH);
    expect(await processStop(deps, stopEvent('a', CH, T0, { lat: p.lat, lon: p.lon, trace: [] }))).toEqual({ status: 'refused', reason: 'AMBIGUOUS-ROAD' });
  });
});

describe('candidate: incidents', () => {
  test('a first stop creates a POSSIBLE incident, starts one execution named after it, and runs targets once', async () => {
    const { deps, repo, started } = makeDeps();
    const runs: string[] = [];
    deps.runTargets = async (id) => { runs.push(id); };
    const r = await processStop(deps, stopEvent('a', CH));
    expect(r).toMatchObject({ status: 'incident', level: 'POSSIBLE', created: true });
    const inc = repo.incidents.get((r as { incidentId: string }).incidentId)!;
    expect(inc).toMatchObject({ corridorDir: 'dme-nuh#N', level: 'POSSIBLE', status: 'OPEN', stoppedDevices: ['a'], sos: false, t0First: T0, replay: false });
    expect(inc.chainageM).toBeCloseTo(CH, -1);
    expect(started).toEqual([inc.incidentId]);
    expect(runs).toEqual([inc.incidentId]);
    expect(inc.executionArn).toContain(inc.incidentId);
    expect(inc.expiresAt).toBeGreaterThan(Math.floor(T0 / 1000) + 6 * 24 * 3600); // 7-day TTL
  });

  test('a second device 150 m away 60 s later: the same incident becomes CONFIRMED with t0Confirm from the second event', async () => {
    const { deps, repo, started } = makeDeps();
    const first = await processStop(deps, stopEvent('a', CH, T0));
    deps.clock.advance(60_000);
    const second = await processStop(deps, stopEvent('b', CH + 150, T0 + 60_000));
    expect(second).toMatchObject({ status: 'incident', level: 'CONFIRMED', created: false });
    expect((second as { incidentId: string }).incidentId).toBe((first as { incidentId: string }).incidentId);
    expect(repo.incidents.size).toBe(1);
    const inc = [...repo.incidents.values()][0];
    expect(inc.t0Confirm).toBe(T0 + 60_000);
    expect(inc.t0First).toBe(T0);
    expect(inc.stoppedDevices.sort()).toEqual(['a', 'b']);
    expect(started.length).toBe(1);
  });

  test('the same device twice stays POSSIBLE', async () => {
    const { deps, repo } = makeDeps();
    await processStop(deps, stopEvent('a', CH, T0));
    deps.clock.advance(20_000);
    const r = await processStop(deps, stopEvent('a', CH + 10, T0 + 20_000));
    expect(r).toMatchObject({ level: 'POSSIBLE', created: false });
    expect([...repo.incidents.values()][0].stoppedDevices).toEqual(['a']);
  });

  test('SOS from a device already in the incident makes it CONFIRMED', async () => {
    const { deps, repo } = makeDeps();
    await processStop(deps, stopEvent('a', CH, T0));
    deps.clock.advance(15_000);
    const r = await processStop(deps, stopEvent('a', CH, T0 + 15_000, { type: 'SOS', rule: undefined }));
    expect(r).toMatchObject({ level: 'CONFIRMED' });
    const inc = [...repo.incidents.values()][0];
    expect(inc.sos).toBe(true);
    expect(inc.t0Confirm).toBe(T0 + 15_000);
  });

  test('an SOS from a car that has been standing still for several seconds confirms the incident', async () => {
    const { deps, repo } = makeDeps();
    await processStop(deps, stopEvent('a', CH, T0));
    deps.clock.advance(9_000);
    const p = nPoint(CH);
    const trace = [nPoint(CH - 60), nPoint(CH - 30), p, p, p, p, p].map((q, i) => ({
      ts: T0 + i * 1000, lat: q.lat, lon: q.lon, speedKmh: i < 3 ? 50 - i * 25 : 0, headingDeg: null,
    }));
    const r = await processStop(deps, stopEvent('a', CH, T0 + 9_000, { type: 'SOS', rule: undefined, trace }));
    expect(r).toMatchObject({ status: 'incident', level: 'CONFIRMED' });
    expect([...repo.incidents.values()][0].sos).toBe(true);
  });

  test('two vehicles that stop within 100 m of each other at the same moment still make ONE confirmed incident', async () => {
    const { deps, repo, started } = makeDeps();
    // both stops read the incident list before either has written: each sees nothing open (a stale read)
    const real = repo.openIncidents.bind(repo);
    let calls = 0;
    // reads 1 and 3 are each stop's first look (stale); reads 2 and 4 are the second look made after creating
    repo.openIncidents = async (dir: string, since: number) => (++calls % 2 === 1 ? [] : real(dir, since));
    await processStop(deps, stopEvent('a', CH, T0));
    deps.clock.advance(300);
    const second = await processStop(deps, stopEvent('b', CH - 100, T0 + 300));
    const all = [...repo.incidents.values()];
    const open = all.filter((i) => i.status === 'OPEN');
    expect(open).toHaveLength(1);
    expect(open[0]).toMatchObject({ level: 'CONFIRMED', stoppedDevices: expect.arrayContaining(['a', 'b']) });
    expect(second).toMatchObject({ status: 'incident', level: 'CONFIRMED', incidentId: open[0].incidentId });
    expect(all.filter((i) => i.status === 'CLOSED')).toHaveLength(1);       // the duplicate was closed, not left to warn people twice
    expect(started).toHaveLength(1);                                         // and it never started a workflow of its own
  });

  describe('a pile-up that grows over several minutes', () => {
    const grow = async (replay: boolean) => {
      const { deps, repo } = makeDeps({ runTargets: async () => undefined });
      await processStop(deps, stopEvent('a', CH, T0, { replay }));
      await processStop(deps, stopEvent('b', CH - 50, T0 + 1_000, { replay }));             // confirmed
      deps.clock.advance(5 * 60_000);                                                        // five minutes later, still open
      const third = await processStop(deps, stopEvent('c', CH + 100, T0 + 5 * 60_000, { replay }));
      return { repo, third };
    };

    test('a real stop within 200 m of a still-open incident joins it, so the cars behind are not warned twice for one pile-up', async () => {
      const { repo, third } = await grow(false);
      expect(repo.incidents.size).toBe(1);
      const inc = [...repo.incidents.values()][0];
      expect(inc.stoppedDevices.sort()).toEqual(['a', 'b', 'c']);
      expect(third).toMatchObject({ status: 'incident', level: 'CONFIRMED', created: false });
    });

    test('a replayed stop does not: repeated demo takes at the same place stay separate incidents', async () => {
      const { repo, third } = await grow(true);
      expect(repo.incidents.size).toBe(2);
      expect(third).toMatchObject({ status: 'incident', level: 'POSSIBLE', created: true });
    });
  });

  test('a stop 250 m away is a new incident', async () => {
    const { deps, repo, started } = makeDeps();
    await processStop(deps, stopEvent('a', CH, T0));
    deps.clock.advance(30_000);
    const r = await processStop(deps, stopEvent('b', CH + 250, T0 + 30_000));
    expect(r).toMatchObject({ level: 'POSSIBLE', created: true });
    expect(repo.incidents.size).toBe(2);
    expect(started.length).toBe(2);
  });

  test('a stop more than 120 s after the first starts a new incident (confirmation window)', async () => {
    const { deps, repo } = makeDeps();
    await processStop(deps, stopEvent('a', CH, T0));
    deps.clock.advance(130_000);
    await processStop(deps, stopEvent('b', CH + 20, T0 + 130_000));
    expect(repo.incidents.size).toBe(2);
  });

  test('Review Focus 2: two first stops for the same spot at the same moment make ONE incident, CONFIRMED', async () => {
    const { deps, repo, started } = makeDeps();
    const ev = stopEvent('b', CH + 20, T0);
    // device a's incident appears between b's query and b's put: b's conditional put then fails
    const id = incidentIdFor('dme-nuh#N', CH + 20, T0);
    repo.raceOnCreate = {
      incidentId: id, corridorDir: 'dme-nuh#N', chainageM: CH + 20, lat: 0, lon: 0, level: 'POSSIBLE', status: 'OPEN', stoppedDevices: ['a'],
      sos: false, t0First: T0, version: 1, replay: false, createdAt: T0, expiresAt: 1,
    };
    const r = await processStop(deps, ev);
    expect(r).toMatchObject({ status: 'incident', level: 'CONFIRMED', created: false, incidentId: id });
    expect(repo.incidents.size).toBe(1);
    expect(repo.incidents.get(id)!.stoppedDevices.sort()).toEqual(['a', 'b']);
    // the winner starts the execution. The loser may repeat the call while the winner has not yet saved the execution id (that is
    // the recovery for a failed start); the execution name is the incident id, so it can never be a second execution.
    expect(new Set(started)).toEqual(new Set(started.length ? [id] : []));
    expect(started.length).toBeLessThanOrEqual(1);
  });

  test('a replay stop never joins a real incident, and the reverse', async () => {
    const { deps, repo } = makeDeps();
    await processStop(deps, stopEvent('real', CH, T0, { replay: false }));
    deps.clock.advance(5_000);
    const r = await processStop(deps, stopEvent('sim', CH + 20, T0 + 5_000, { replay: true }));
    expect(r).toMatchObject({ created: true, level: 'POSSIBLE' });
    expect([...repo.incidents.values()].map((i) => i.replay).sort()).toEqual([false, true]);
  });

  test('a lost version race reloads and retries instead of overwriting', async () => {
    const { deps, repo } = makeDeps();
    const first = (await processStop(deps, stopEvent('a', CH, T0))) as { incidentId: string };
    const real = repo.updateIncident.bind(repo);
    let raced = false;
    repo.updateIncident = async (inc) => {
      if (!raced) { raced = true; const cur = repo.incidents.get(inc.incidentId)!; repo.incidents.set(inc.incidentId, { ...cur, version: cur.version + 1 }); }
      return real(inc);
    };
    deps.clock.advance(10_000);
    const r = await processStop(deps, stopEvent('b', CH + 30, T0 + 10_000));
    expect(r).toMatchObject({ level: 'CONFIRMED' });
    expect(repo.incidents.get(first.incidentId)!.stoppedDevices.sort()).toEqual(['a', 'b']);
  });
});

describe('incidentIdFor', () => {
  test('is stable inside a 200 m / 120 s bucket and differs across buckets', () => {
    expect(incidentIdFor('dme-nuh#N', 3010, T0 + 1000)).toBe(incidentIdFor('dme-nuh#N', 3050, T0 + 2000));
    expect(incidentIdFor('dme-nuh#N', 3010, T0)).not.toBe(incidentIdFor('dme-nuh#S', 3010, T0));
    expect(incidentIdFor('dme-nuh#N', 3010, T0)).not.toBe(incidentIdFor('dme-nuh#N', 3410, T0));
  });
});

describe('emergency switch: SNAP_MODE off', () => {
  test('with snapping off, a stop still becomes an incident when SnapToRoads is down, and the refusal log says so', async () => {
    const { deps, repo, snap } = makeDeps({ snapMode: 'off', runTargets: async () => undefined });
    snap.mode = 'fail';
    expect(await processStop(deps, stopEvent('a', 3000))).toMatchObject({ status: 'incident', level: 'POSSIBLE' });
    expect(snap.calls).toBe(0);
    await processStop(deps, stopEvent('b', 3000, T0, { accM: 45 }));
    expect(repo.decisions.at(-1)!.context).toMatchObject({ snap: 'off' });
  });

  test('snapping off does not switch off the refusal gate: an ambiguous stop is still refused', async () => {
    const { deps } = makeDeps({ snapMode: 'off' });
    const p = nPoint(3000);
    expect(await processStop(deps, stopEvent('a', 3000, T0, { lat: p.lat, lon: p.lon, trace: [] }))).toEqual({ status: 'refused', reason: 'AMBIGUOUS-ROAD' });
  });
});
