import { processStop } from '../candidate/handler';
import { freeRelation } from '../shared/freeRoad';
import { encode } from '../shared/geohash';
import type { Position } from '../shared/types';
import { runTargets } from '../targets/handler';
import { T0, makeDeps } from './fakes';

/** A road with NO corridor file: an east-west highway near Lucknow. Position `eastM` metres east of the origin, `northM` north. */
const LAT0 = 26.8;
const LON0 = 80.9;
const pt = (eastM: number, northM = 0) => ({ lat: LAT0 + northM / 111_195, lon: LON0 + eastM / (111_195 * Math.cos((LAT0 * Math.PI) / 180)) });
const EAST = 90;

function stop(deviceId: string, eastM: number, t0 = T0, over: Record<string, unknown> = {}) {
  const p = pt(eastM);
  return {
    eventId: `e-${deviceId}-${t0}`, deviceId, type: 'STOP' as const, t0, lat: p.lat, lon: p.lon, accM: 7, fixAgeMs: 600, rule: 'DROP_4S' as const, replay: false,
    trace: [pt(eastM - 40), pt(eastM - 20), p].map((q, i) => ({ ts: t0 - (3 - i) * 1000, lat: q.lat, lon: q.lon, speedKmh: 60 - i * 20, headingDeg: EAST })),
    ...over,
  };
}

function car(deviceId: string, eastM: number, ts: number, over: Partial<Position> = {}, northM = 0, heading: number | null = EAST): Position {
  const q = pt(eastM, northM);
  return {
    deviceId, ts, lat: q.lat, lon: q.lon, accM: 8, speedKmh: 75, headingDeg: heading, geohash5: encode(q.lat, q.lon), fogDrive: true, vehicleType: 'CAR',
    recent: [pt(eastM - 40, northM), pt(eastM - 20, northM)].map((r, i) => ({ ts: ts - (2 - i) * 1000, lat: r.lat, lon: r.lon, speedKmh: 75, headingDeg: heading })),
    expiresAt: Math.floor(ts / 1000) + 300, replay: false, ...over,
  };
}

async function confirmed() {
  const ctx = makeDeps({ runTargets: async () => undefined });
  const first = (await processStop(ctx.deps, stop('stopper', 0))) as { incidentId: string };
  await processStop(ctx.deps, stop('stopper', 0, T0 + 1000, { type: 'SOS', rule: undefined }));
  return { ...ctx, id: first.incidentId };
}

describe('road-agnostic mode: a road with no corridor file', () => {
  test('a stop is no longer refused: it opens an incident that remembers its direction of travel', async () => {
    const { deps, repo, started } = makeDeps({ runTargets: async () => undefined });
    const r = await processStop(deps, stop('a', 0));
    expect(r).toMatchObject({ status: 'incident', level: 'POSSIBLE', created: true });
    const inc = [...repo.incidents.values()][0];
    expect(inc.corridorDir.startsWith('free#')).toBe(true);
    expect(inc.heading).toBeCloseTo(EAST, 0);
    expect(started).toHaveLength(1);
  });

  test('a stop with no usable direction of travel is still refused: nobody can be told "ahead of you"', async () => {
    const { deps, repo } = makeDeps();
    const ev = stop('a', 0, T0, { trace: [] });
    expect(await processStop(deps, ev)).toEqual({ status: 'refused', reason: 'NO-HEADING' });
    expect(repo.incidents.size).toBe(0);
  });

  test('a second stopped vehicle at the same place and direction confirms the same incident', async () => {
    const { deps, repo } = makeDeps({ runTargets: async () => undefined });
    await processStop(deps, stop('a', 0));
    const r = await processStop(deps, stop('b', 60, T0 + 5000));
    expect(r).toMatchObject({ status: 'incident', level: 'CONFIRMED', created: false });
    expect(repo.incidents.size).toBe(1);
  });

  test('a stop on the opposite carriageway (opposite direction) is a different incident', async () => {
    const { deps, repo } = makeDeps({ runTargets: async () => undefined });
    await processStop(deps, stop('a', 0));
    const west = stop('w', 20, T0 + 5000, { trace: stop('w', 20, T0 + 5000).trace.map((f) => ({ ...f, headingDeg: 270 })) });
    await processStop(deps, west);
    expect(repo.incidents.size).toBe(2);
  });

  test('a stop 5 km further along is a different incident', async () => {
    const { deps, repo } = makeDeps({ runTargets: async () => undefined });
    await processStop(deps, stop('a', 0));
    await processStop(deps, stop('b', 5000, T0 + 5000));
    expect(repo.incidents.size).toBe(2);
  });

  test('a pile-up that straddles a geohash cell edge is still one incident', async () => {
    // find a point exactly where the geohash5 cell changes along the road, then stop either side of it
    let edge = 0;
    for (let e = -20_000; e < 20_000; e += 25) { if (encode(pt(e).lat, pt(e).lon) !== encode(pt(e + 25).lat, pt(e + 25).lon)) { edge = e; break; } }
    expect(edge).not.toBe(0);
    const { deps, repo } = makeDeps({ runTargets: async () => undefined });
    await processStop(deps, stop('a', edge - 30));
    const r = await processStop(deps, stop('b', edge + 60, T0 + 5000));
    expect(r).toMatchObject({ status: 'incident', level: 'CONFIRMED', created: false });
    expect(repo.incidents.size).toBe(1);
  });

  describe('who is warned', () => {
    test('a car behind the stop, travelling the same way, gets the alert with a distance', async () => {
      const ctx = await confirmed();
      ctx.repo.putPosition(car('behind', -1000, ctx.deps.now()));
      const res = await runTargets(ctx.deps, ctx.id);
      expect(res).toMatchObject({ status: 'OPEN', sent: 1 });
      const alert = ctx.published.find((m) => m.topic === 'kohra/alert/behind');
      expect(alert?.payload).toMatchObject({ level: 'CONFIRMED', distanceBucketM: 1000, clipId: 'confirmed_1000' });
      // the alert carries where the vehicles are stopped, so the phone can count the distance down as it approaches
      expect(alert?.payload.hazardLat).toBeCloseTo(pt(0).lat, 4);
      expect(alert?.payload.hazardLon).toBeCloseTo(pt(0).lon, 4);
    });

    test('a car already past the stop, a car on the other carriageway, and a car on a road 500 m to the side are not', async () => {
      const ctx = await confirmed();
      const now = ctx.deps.now();
      ctx.repo.putPosition(car('past', 400, now));
      ctx.repo.putPosition(car('opposite', -800, now, {}, 15, 270));
      ctx.repo.putPosition(car('side-road', -800, now, {}, 500));
      const res = await runTargets(ctx.deps, ctx.id);
      expect(res.sent).toBe(0);
      expect(ctx.published.filter((m) => m.topic.startsWith('kohra/alert/'))).toHaveLength(0);
    });

    test('a car with no direction of travel is not warned (ambiguous, fail closed)', async () => {
      const ctx = await confirmed();
      ctx.repo.putPosition(car('lost', -1000, ctx.deps.now(), { recent: [] }, 0, null));
      expect((await runTargets(ctx.deps, ctx.id)).sent).toBe(0);
    });

    test('a car with the Fog Drive switch off is not warned', async () => {
      const ctx = await confirmed();
      ctx.repo.putPosition(car('off', -1000, ctx.deps.now(), { fogDrive: false }));
      expect((await runTargets(ctx.deps, ctx.id)).sent).toBe(0);
    });

    test('a car is warned once per incident', async () => {
      const ctx = await confirmed();
      ctx.repo.putPosition(car('behind', -1000, ctx.deps.now()));
      await runTargets(ctx.deps, ctx.id);
      expect((await runTargets(ctx.deps, ctx.id)).sent).toBe(0);
    });
  });
});

describe('freeRelation', () => {
  const inc = { ...pt(0), heading: EAST };
  test('behind, ahead, beside', () => {
    expect(freeRelation(inc, pt(-1000), EAST)).toMatchObject({ sameDirection: true, ahead: true });
    expect(freeRelation(inc, pt(1000), EAST)).toMatchObject({ sameDirection: true, ahead: false });
    expect(freeRelation(inc, pt(-1000), 270)).toMatchObject({ sameDirection: false });
    expect(freeRelation(inc, pt(-100, 400), EAST).lateralM).toBeGreaterThan(150);
    expect(freeRelation(inc, pt(-1000), null).headingDeltaDeg).toBe(180);
  });
});
