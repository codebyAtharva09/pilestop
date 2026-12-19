import { processStop } from '../candidate/handler';
import { countFogReports, FOG_REPORT_WINDOW_MS, isWellFormedPosition } from '../targets/handler';
import { T0, makeDeps, phone, stopEvent } from './fakes';

const CH = 3000;
type Alert = { fogReports?: number };
const at = phone('x', CH, 0, T0);                       // the place of the stop
const inc = { lat: at.lat, lon: at.lon, stoppedDevices: ['a'], replay: false };
const report = (t = T0) => ({ fogReportedAt: t, fogReportLat: at.lat, fogReportLon: at.lon });
const stopped = (id: string, over = {}) => phone(id, CH, 0, T0, { speedKmh: 0, ...report(), ...over });

describe('driver fog reports as evidence', () => {
  test('one, two, and the same vehicle twice', () => {
    expect(countFogReports([stopped('a')], inc, T0)).toBe(1);
    expect(countFogReports([stopped('a'), stopped('c')], inc, T0)).toBe(2);
    expect(countFogReports([stopped('a'), stopped('a')], inc, T0)).toBe(1);
  });

  test('old, future, or removed reports do not count', () => {
    expect(countFogReports([stopped('a', report(T0 - FOG_REPORT_WINDOW_MS - 1))], inc, T0)).toBe(0);
    expect(countFogReports([stopped('a', report(T0 + 10 * 60_000))], inc, T0)).toBe(0);
    expect(countFogReports([phone('a', CH, 0, T0), undefined], inc, T0)).toBe(0);
  });

  test('a report made far away does not travel with the phone', () => {
    const far = phone('x', CH, 5000, T0);
    expect(countFogReports([stopped('a', { fogReportLat: far.lat, fogReportLon: far.lon })], inc, T0)).toBe(0);
  });

  test('a moving vehicle that is not a confirmed stop does not count, nor does the other replay mode', () => {
    expect(countFogReports([stopped('z', { speedKmh: 80 })], inc, T0)).toBe(0);
    expect(countFogReports([stopped('a', { replay: true })], inc, T0)).toBe(0);
  });

  test('a malformed report makes the position malformed', () => {
    const p = phone('b', CH, 1000, T0);
    expect(isWellFormedPosition(p)).toBe(true);
    expect(isWellFormedPosition({ ...p, ...report() })).toBe(true);
    expect(isWellFormedPosition({ ...p, fogReportedAt: 'yesterday' })).toBe(false);
    expect(isWellFormedPosition({ ...p, fogReportLat: 999 })).toBe(false);
  });

  test('the alert carries the number of reporting vehicles, and nothing when there are none', async () => {
    for (const [extra, expected] of [[true, 1], [false, undefined]] as const) {
      const ctx = makeDeps();
      const now = ctx.deps.now();
      ctx.repo.putPosition(phone('b', CH, 1000, now));
      ctx.repo.putPosition(phone('a', CH, 0, now, { speedKmh: 0, ...(extra ? report(now - 60_000) : {}) }));
      await processStop(ctx.deps, stopEvent('a', CH, T0, { type: 'SOS', rule: undefined }));
      expect((ctx.published.find((p) => p.topic === 'kohra/alert/b')!.payload as Alert).fogReports).toBe(expected);
    }
  });
});
