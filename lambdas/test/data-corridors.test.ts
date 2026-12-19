import * as fs from 'fs';
import * as path from 'path';
import { isExcluded, loadCorridor, project } from '../shared/corridor';

/** The real corridor files and replay traces (data/), through the same projection the Lambdas use. */
const DATA = path.join(__dirname, '..', '..', 'data');

type Row = { ts: number; lat: number; lon: number; accM: number; speedKmh: number; headingDeg: number | null };
function trace(corridor: string, name: string): Row[] {
  const [, ...lines] = fs.readFileSync(path.join(DATA, 'traces', corridor, `${name}.csv`), 'utf-8').trim().split('\n');
  return lines.map((l) => {
    const [t, lat, lon, acc, v, h] = l.split(',');
    return { ts: +t, lat: +lat, lon: +lon, accM: +acc, speedKmh: +v, headingDeg: h === '' ? null : +h };
  });
}
const stopRow = (rows: Row[]) => rows.find((r) => r.speedKmh < 5)!;
const moving = (rows: Row[]) => rows.filter((r) => r.speedKmh >= 5);

describe.each(['dme-nuh', 'yew-mathura'])('%s', (id) => {
  const c = loadCorridor(id);

  test('loads one N and one S line with a vertex every 10 m, and exclusions', () => {
    expect(c.N.pts.length).toBeGreaterThan(900);
    expect(c.S.pts.length).toBeGreaterThan(900);
    expect(c.exclusions.length).toBeGreaterThanOrEqual(2);
    expect(c.service).toHaveLength(1);
  });

  test("A's stop is ON the N carriageway, away from any exclusion", () => {
    const a = trace(id, 'A_stop');
    const s = stopRow(a);
    const r = project(c, { lat: s.lat, lon: s.lon, headingDeg: null, recent: moving(a).slice(-3).map((x) => ({ ts: x.ts, lat: x.lat, lon: x.lon, speedKmh: x.speedKmh, headingDeg: x.headingDeg })) });
    expect(r.status).toBe('ON');
    expect(r.dir).toBe('N');
    expect(isExcluded(c, s.lat, s.lon)).toBe(false);
  });

  test('B_approach, moving along N, is ON N and upstream of the stop', () => {
    const a = stopRow(trace(id, 'A_stop'));
    const stop = project(c, { lat: a.lat, lon: a.lon, headingDeg: 17 });
    const b = trace(id, 'B_approach')[5];
    const r = project(c, { lat: b.lat, lon: b.lon, headingDeg: b.headingDeg });
    expect([r.status, r.dir]).toEqual(['ON', 'N']);
    expect(stop.chainageM! - r.chainageM!).toBeGreaterThan(1500);
  });
});

describe('dme-nuh negatives', () => {
  const c = loadCorridor('dme-nuh');

  test('N1: the hard stop is inside the toll-plaza exclusion', () => {
    const s = stopRow(trace('dme-nuh', 'N1_toll_stop'));
    expect(isExcluded(c, s.lat, s.lon)).toBe(true);
  });

  test('N2: the phone on the other carriageway is ON S, so Cedar will say wrong carriageway', () => {
    const r = trace('dme-nuh', 'N2_opposite')[10];
    const p = project(c, { lat: r.lat, lon: r.lon, headingDeg: r.headingDeg });
    expect(p.dir).toBe('S');
    expect(p.status).toBe('ON');
  });

  test('N5: the vehicle ahead is ON the same carriageway and further along than the stop, so it is not upstream', () => {
    const stop = stopRow(trace('dme-nuh', 'A_stop'));
    const stopCh = project(c, { lat: stop.lat, lon: stop.lon, headingDeg: 0 }).chainageM as number;
    const rows = trace('dme-nuh', 'N5_vehicle_ahead');
    for (const r of [rows[5], rows[30], rows[55]]) {
      const p = project(c, { lat: r.lat, lon: r.lon, headingDeg: r.headingDeg });
      expect(p.status).toBe('ON');
      expect(p.dir).toBe('N');
      expect((p.chainageM as number) - stopCh).toBeGreaterThan(300);     // past the stop: stop chainage minus its chainage is negative
    }
  });

  test('N3: a phone on the parallel service road is never classed ON', () => {
    const rows = trace('dme-nuh', 'N3_service_road');
    const statuses = rows.map((r) => project(c, { lat: r.lat, lon: r.lon, headingDeg: r.headingDeg }).status);
    expect(statuses).not.toContain('ON');
    expect(statuses.every((s) => s === 'AMBIGUOUS')).toBe(true);
  });
});
