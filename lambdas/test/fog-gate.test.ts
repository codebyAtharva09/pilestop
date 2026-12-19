import { currentHourVisibility, forecastUrl, isArmed, parseMetarVisibility, refreshFog } from '../fog-gate/handler';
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

describe('parseMetarVisibility: what an airport actually measured', () => {
  const NOW = Date.parse('2026-12-18T16:50:00Z');
  const lines = (...l: string[]) => l.join('\n');

  test('reads the newest report: visibility in metres, station, and when it was observed', () => {
    const raw = lines('METAR VIAG 181630Z VRB01KT 1800 R05/P2000 BR FEW250 11/09 Q1020 BECMG 1500', 'METAR VIAG 181530Z 00000KT 2000 BR FEW250 12/08 Q1020 NOSIG');
    expect(parseMetarVisibility(raw, NOW)).toEqual({ station: 'VIAG', visibilityM: 1800, observedAt: '2026-12-18T16:30:00.000Z' });
  });

  test('CAVOK and 9999 both mean 10 km or more', () => {
    expect(parseMetarVisibility('METAR VIDP 181630Z 24003KT CAVOK 14/06 Q1020 NOSIG', NOW)?.visibilityM).toBe(10_000);
    expect(parseMetarVisibility('METAR VIDP 181630Z 24003KT 9999 FEW030 14/06 Q1020', NOW)?.visibilityM).toBe(10_000);
  });

  test('a wind-variation group between the wind and the visibility is skipped', () => {
    expect(parseMetarVisibility('METAR VIDP 181630Z 35003KT 260V040 0400 FG VV001 10/10 Q1020', NOW)?.visibilityM).toBe(400);
  });

  test('a SPECI report counts, and the newest of several is chosen whatever their order', () => {
    const raw = lines('METAR VIDP 181530Z 24003KT 4000 HZ NSC 14/06 Q1020', 'SPECI VIDP 181645Z 24003KT 0700 FG NSC 14/06 Q1020');
    expect(parseMetarVisibility(raw, NOW)).toMatchObject({ visibilityM: 700, observedAt: '2026-12-18T16:45:00.000Z' });
  });

  test('a report older than two hours is not used: stale fog must not arm the gate', () => {
    expect(parseMetarVisibility('METAR VIDP 181330Z 24003KT 300 FG 14/06 Q1020', NOW)).toBeUndefined();
  });

  test('nothing usable gives undefined, never a guess', () => {
    for (const raw of ['', 'no data', 'METAR VIDP 181630Z AUTO NIL', 'METAR VIDP 181630Z 24003KT XXXX 14/06']) expect(parseMetarVisibility(raw, NOW)).toBeUndefined();
  });

  test('a report from the end of last month is read in the right month', () => {
    expect(parseMetarVisibility('METAR VIDP 302350Z 24003KT 0500 FG 14/06', Date.parse('2026-12-01T00:10:00Z'))?.observedAt).toBe('2026-11-30T23:50:00.000Z');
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
    expect(out).toEqual([{ corridorId: 'dme-nuh', status: 'OK', visibilityM: 120, forecastVisibilityM: 120, armed: true, source: 'open-meteo', validAt: '2026-12-19T05:00:00+05:30', issuedAt: new Date(NOW).toISOString() }]);
    expect(published).toEqual([{ topic: 'kohra/fog/dme-nuh', body: out[0], opts: { qos: 1, retain: true } }]);
    expect(written).toEqual(out);
  });

  describe('with an airport observation', () => {
    const asked: string[] = [];
    const run = async (forecastVis: number, metar: string | Error, ids = ['dme-nuh']) => {
      registerCorridor('dme-nuh', testCorridor('dme-nuh'));
      const written: Record<string, unknown>[] = [];
      const out = await refreshFog({
        fetchJson: async () => payload(forecastVis), putFog: async (i) => { written.push(i as never); }, now: () => NOW,
        fetchText: async (url) => { asked.push(url); if (metar instanceof Error) throw metar; return metar; },
        iot: { publish: async () => undefined },
      }, ids);
      return out;
    };
    const metarAt = (vis: string) => `METAR VIDP 182300Z 24003KT ${vis} NSC 14/06 Q1020`;                // 23:00Z is 04:30 IST, 50 minutes before NOW

    test('fog seen at the airport arms the gate even when the forecast says clear, and the lower visibility is shown', async () => {
      const [m] = await run(8000, metarAt('0600'));
      expect(m).toMatchObject({ armed: true, visibilityM: 600, observed: { station: 'VIDP', visibilityM: 600 } });
    });

    test('clear at the airport and clear in the forecast stays not armed, and the observation is still reported', async () => {
      const [m] = await run(8000, metarAt('3500'));
      expect(m).toMatchObject({ armed: false, visibilityM: 3500, observed: { station: 'VIDP', visibilityM: 3500 } });
    });

    test('the forecast alone can still arm it', async () => {
      const [m] = await run(300, metarAt('9999'));
      expect(m).toMatchObject({ armed: true, visibilityM: 300 });
    });

    test('an airport feed that fails or has no data changes nothing', async () => {
      const [a] = await run(120, new Error('offline'));
      const [b] = await run(120, 'no data');
      for (const m of [a, b]) {
        expect(m).toMatchObject({ armed: true, visibilityM: 120 });
        expect(m.observed).toBeUndefined();
      }
    });

    test('each corridor has its own nearest airport (Agra for the Mathura road)', async () => {
      registerCorridor('yew-mathura', testCorridor('yew-mathura'));
      await run(8000, metarAt('0300'), ['yew-mathura']);
      await run(8000, metarAt('0300'), ['dme-nuh']);
      expect(asked.map((u) => /ids=(\w+)/.exec(u)![1]).slice(-2)).toEqual(['VIAG', 'VIDP']);   // Agra for the Mathura road, Delhi for Nuh
    });
  });

  test('a failed fetch publishes an explicit UNAVAILABLE message (retained), never a made-up value and never silence', async () => {
    registerCorridor('dme-nuh', testCorridor('dme-nuh'));
    const published: { topic: string; body: Record<string, unknown>; opts?: unknown }[] = [];
    const out = await refreshFog({
      fetchJson: async () => { throw new Error('offline'); }, putFog: async () => undefined, now: () => NOW,
      iot: { publish: async (t, body, opts) => { published.push({ topic: t, body: body as never, opts }); } },
    }, ['dme-nuh']);
    expect(out).toEqual([{ corridorId: 'dme-nuh', status: 'UNAVAILABLE', visibilityM: null, forecastVisibilityM: null, armed: false, source: 'open-meteo', validAt: '2026-12-19T05:00:00+05:30', issuedAt: new Date(NOW).toISOString() }]);
    expect(published).toHaveLength(1);
    expect(published[0]).toMatchObject({ topic: 'kohra/fog/dme-nuh', opts: { qos: 1, retain: true } });
    expect(published[0].body.visibilityM).toBeNull();              // an old retained "high risk" is replaced, not left behind
    expect(published[0].body.armed).toBe(false);
  });

  test('forecast missing but a fresh airport report: OK, the forecast is null and the observation stays separate', async () => {
    registerCorridor('dme-nuh', testCorridor('dme-nuh'));
    const [m] = await refreshFog({
      fetchJson: async () => { throw new Error('offline'); }, putFog: async () => undefined, now: () => NOW,
      fetchText: async () => 'METAR VIDP 182300Z 24003KT 0600 NSC 14/06 Q1020',
      iot: { publish: async () => undefined },
    }, ['dme-nuh']);
    expect(m).toMatchObject({ status: 'OK', forecastVisibilityM: null, visibilityM: 600, armed: true, observed: { station: 'VIDP', visibilityM: 600 } });
  });

  test('recovery: after an UNAVAILABLE run, the next run with data publishes OK again', async () => {
    registerCorridor('dme-nuh', testCorridor('dme-nuh'));
    let ok = false;
    const published: Record<string, unknown>[] = [];
    const deps = {
      fetchJson: async () => { if (!ok) throw new Error('offline'); return payload(500); }, putFog: async () => undefined, now: () => NOW,
      iot: { publish: async (_t: string, body: object) => { published.push(body as never); } },
    };
    await refreshFog(deps, ['dme-nuh']);
    ok = true;
    await refreshFog(deps, ['dme-nuh']);
    expect(published.map((m) => m.status)).toEqual(['UNAVAILABLE', 'OK']);
    expect(published[1]).toMatchObject({ forecastVisibilityM: 500, armed: true });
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

