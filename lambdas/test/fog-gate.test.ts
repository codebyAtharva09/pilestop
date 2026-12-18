import { currentHourVisibility, forecastUrl, isArmed, refreshFog } from '../fog-gate/handler';
import { publishIncident } from '../dash-publisher/handler';
import { registerCorridor } from '../shared/corridor';
import { testCorridor } from './fixtures';

const ist = (s: string) => new Date(`${s}+05:30`);

describe('isArmed', () => {
  test('visibility 800 m at 05:00 IST on 19 Dec is armed', () => expect(isArmed([800], ist('2026-12-19T05:00:00'))).toBe(true));
  test('visibility 800 m at 10:00 IST is not (outside 04:00 to 09:00)', () => expect(isArmed([800], ist('2026-12-19T10:00:00'))).toBe(false));
  test('visibility 800 m at 05:00 IST on 10 Jul is not (outside November to February)', () => expect(isArmed([800], ist('2026-07-10T05:00:00'))).toBe(false));
  test('visibility exactly 1000 m is not armed: the rule is strictly under 1,000', () => expect(isArmed([1000], ist('2026-12-19T05:00:00'))).toBe(false));
  test('the window is 04:00 up to but not including 09:00', () => {
    expect(isArmed([100], ist('2026-12-19T04:00:00'))).toBe(true);
    expect(isArmed([100], ist('2026-12-19T08:59:00'))).toBe(true);
    expect(isArmed([100], ist('2026-12-19T09:00:00'))).toBe(false);
    expect(isArmed([100], ist('2026-12-19T03:59:00'))).toBe(false);
  });
  test('the minimum over the corridor points decides', () => expect(isArmed([4000, 900, 8000], ist('2026-12-19T06:00:00'))).toBe(true));
  test('no readings means not armed', () => expect(isArmed([], ist('2026-12-19T06:00:00'))).toBe(false));
  test('November, December, January and February count; March does not', () => {
    for (const m of ['2026-11-20', '2027-01-15', '2027-02-10']) expect(isArmed([300], ist(`${m}T06:00:00`))).toBe(true);
    expect(isArmed([300], ist('2027-03-05T06:00:00'))).toBe(false);
  });
  test('the IST wall clock is used even when the process runs in UTC', () => {
    expect(isArmed([300], new Date('2026-12-18T23:30:00Z'))).toBe(true); // 05:00 IST on the 19th
  });
});

describe('refreshFog', () => {
  const NOW = ist('2026-12-19T05:20:00').getTime();
  const payload = (vis: number) => ({ hourly: { time: ['2026-12-19T04:00', '2026-12-19T05:00', '2026-12-19T06:00'], visibility: [9000, vis, 9000] } });

  test('publishes a retained message that matches the fog schema, and writes FogGate', async () => {
    registerCorridor('dme-nuh', testCorridor('dme-nuh'));
    const published: unknown[] = [];
    const written: unknown[] = [];
    const out = await refreshFog({
      fetchJson: async () => payload(120), putFog: async (i) => { written.push(i); }, now: () => NOW,
      iot: { publish: async (topic, body, opts) => { published.push({ topic, body, opts }); } },
    }, ['dme-nuh']);
    expect(out).toEqual([{ corridorId: 'dme-nuh', visibilityM: 120, armed: true, source: 'open-meteo', validAt: '2026-12-19T05:00:00+05:30' }]);
    expect(published).toEqual([{ topic: 'kohra/fog/dme-nuh', body: out[0], opts: { qos: 1, retain: true } }]);
    expect(written).toEqual(out);
  });

  test('a failed fetch publishes nothing instead of a made-up value', async () => {
    registerCorridor('dme-nuh', testCorridor('dme-nuh'));
    const published: unknown[] = [];
    const out = await refreshFog({
      fetchJson: async () => { throw new Error('offline'); }, putFog: async () => undefined, now: () => NOW,
      iot: { publish: async (t) => { published.push(t); } },
    }, ['dme-nuh']);
    expect(out).toEqual([]);
    expect(published).toEqual([]);
  });

  test('currentHourVisibility finds the hour containing now, or nothing', () => {
    expect(currentHourVisibility(payload(350), NOW)).toBe(350);
    expect(currentHourVisibility({ hourly: { time: ['2026-12-19T09:00'], visibility: [1] } }, NOW)).toBeUndefined();
    expect(currentHourVisibility({}, NOW)).toBeUndefined();
  });

  test('forecastUrl asks for hourly visibility in Asia/Kolkata', () => {
    const u = forecastUrl(28.1, 77.0);
    expect(u).toContain('hourly=visibility');
    expect(u).toContain('timezone=Asia%2FKolkata');
  });
});

describe('dash-publisher', () => {
  test('forwards an incident event to kohra/dash/incidents', async () => {
    const sent: unknown[] = [];
    await publishIncident({ publish: async (t, b) => { sent.push([t, b]); } }, { detail: { incidentId: 'i1', level: 'CONFIRMED' } });
    expect(sent).toEqual([['kohra/dash/incidents', { incidentId: 'i1', level: 'CONFIRMED' }]]);
  });
});
