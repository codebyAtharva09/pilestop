import { archiveHour, hourWindow } from '../archive/handler';
import { handleApi, type ApiDeps } from '../api/handler';

const NOW = Date.parse('2026-12-19T10:20:00Z');
const decision = (ts: number, device: string, decision: 'ALLOW' | 'DENY', policies: string[], extra: Record<string, unknown> = {}) => ({
  incidentId: 'inc-1', tsDevice: `${ts}#${device}`, decision, determiningPolicies: policies,
  context: { upstreamDistanceM: 1800, timeToHazardS: 86, accuracyM: 6, replay: true, ...extra }, expiresAt: 0,
});
const incident = {
  incidentId: 'inc-1', corridorDir: 'dme-nuh#N', chainageM: 6012.4, lat: 28.1012, lon: 77.0034, level: 'CONFIRMED', status: 'OPEN',
  stoppedDevices: ['ap-south-1:aaaaaaaa-1111', 'ap-south-1:bbbbbbbb-2222'], sos: true, replay: true, createdAt: NOW - 60_000, t2: NOW - 30_000,
};
const deps = (over: Partial<ApiDeps> = {}): ApiDeps => ({
  decisionsSince: async () => [
    decision(NOW - 30_000, 'ap-south-1:11111111-2222-3333-4444-5555abcdef', 'ALLOW', ['P-PERMIT']),
    decision(NOW - 10_000, 'ap-south-1:99999999-8888-7777-6666-5555fedcba', 'DENY', ['F-WRONG-CARRIAGEWAY']),
  ],
  incidentsSince: async () => [incident as never],
  fogRows: async () => [{ corridorId: 'dme-nuh', visibilityM: 6580, armed: false, validAt: '2026-12-19T15:00:00+05:30' }],
  now: () => NOW,
  ...over,
});
const get = (path: string, d = deps()) => handleApi({ rawPath: path, requestContext: { http: { method: 'GET' } } }, d);

describe('public read-only API', () => {
  test('/status lists the fog forecast and the counts of the last hour', async () => {
    const r = await get('/status');
    expect(r.statusCode).toBe(200);
    expect(JSON.parse(r.body)).toMatchObject({
      service: 'kohra-alert', fog: [{ corridorId: 'dme-nuh', visibilityM: 6580, armed: false }],
      lastHour: { decisions: 2, allowed: 1, denied: 1, incidents: 1 },
    });
  });

  test('/decisions is newest first and shows only a short anonymous device label and the reasons', async () => {
    const body = JSON.parse((await get('/decisions')).body);
    expect(body.decisions.map((d: { decision: string }) => d.decision)).toEqual(['DENY', 'ALLOW']);
    expect(body.decisions[0]).toMatchObject({ device: '...fedcba', policies: ['F-WRONG-CARRIAGEWAY'], distanceM: 1800, replay: true });
    expect(JSON.stringify(body)).not.toContain('99999999');
  });

  test('/incidents shows level, road and distance along it, with no coordinates and no device ids', async () => {
    const text = (await get('/incidents')).body;
    expect(JSON.parse(text).incidents[0]).toMatchObject({ level: 'CONFIRMED', status: 'OPEN', corridorDir: 'dme-nuh#N', chainageM: 6012, stoppedCount: 2, sos: true, replay: true });
    for (const secret of ['28.1012', '77.0034', 'aaaaaaaa', 'bbbbbbbb']) expect(text).not.toContain(secret);
  });

  test('anything else is a 404, and a database failure is a plain 503 without details', async () => {
    expect((await get('/admin')).statusCode).toBe(404);
    const r = await get('/status', deps({ fogRows: async () => { throw new Error('arn:aws:dynamodb:secret-table'); } }));
    expect(r.statusCode).toBe(503);
    expect(r.body).not.toContain('secret-table');
  });

  test('only GET is answered', async () => {
    const r = await handleApi({ rawPath: '/status', requestContext: { http: { method: 'POST' } } }, deps());
    expect(r.statusCode).toBe(405);
  });
});

describe('decision log archive', () => {
  test('the window is the whole previous UTC hour', () => {
    expect(hourWindow(NOW)).toEqual({ from: Date.parse('2026-12-19T09:00:00Z'), to: Date.parse('2026-12-19T10:00:00Z'), key: 'decisions/2026/12/19/09.ndjson' });
  });

  test('every decision of that hour goes to one file, one JSON object per line', async () => {
    const put: { key: string; body: string }[] = [];
    const rows = [decision(Date.parse('2026-12-19T09:10:00Z'), 'ap-south-1:aaaaaaaa-1', 'ALLOW', ['P-PERMIT']), decision(Date.parse('2026-12-19T09:50:00Z'), 'ap-south-1:bbbbbbbb-2', 'DENY', ['F-DUPLICATE'])];
    const n = await archiveHour({ decisionsBetween: async () => rows, put: async (key, body) => { put.push({ key, body }); }, now: () => NOW });
    expect(n).toBe(2);
    expect(put).toHaveLength(1);
    expect(put[0].key).toBe('decisions/2026/12/19/09.ndjson');
    const lines = put[0].body.trim().split('\n').map((l) => JSON.parse(l));
    expect(lines.map((l) => l.decision)).toEqual(['ALLOW', 'DENY']);
    expect(lines[0].device).toBe('...aaaa-1');                               // short label only
    expect(JSON.stringify(lines)).not.toContain('ap-south-1');
  });

  test('an hour with no decisions writes nothing', async () => {
    const put: string[] = [];
    expect(await archiveHour({ decisionsBetween: async () => [], put: async (k) => { put.push(k); }, now: () => NOW })).toBe(0);
    expect(put).toEqual([]);
  });
});
