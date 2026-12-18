import { processStop } from '../candidate/handler';
import { runTargets } from '../targets/handler';
import { logEvent, safeFields } from '../shared/log';
import { T0, makeDeps, phone, stopEvent } from './fakes';

describe('structured logs', () => {
  test('one JSON line with the event name, a timestamp and the fields', () => {
    const lines: string[] = [];
    logEvent('incident_created', { incidentId: 'i1', level: 'POSSIBLE' }, (l) => lines.push(l), () => 1_000);
    expect(lines).toHaveLength(1);
    expect(JSON.parse(lines[0])).toEqual({ evt: 'incident_created', ts: 1_000, incidentId: 'i1', level: 'POSSIBLE' });
  });

  test('device ids are shortened and coordinates never appear, whatever the caller passes', () => {
    const out = safeFields({ deviceId: 'ap-south-1:11111111-2222-3333-4444-555555abcdef', device: 'ap-south-1:99999999-8888-7777-6666-5555aaaaaa', lat: 28.1, lon: 77.0, latitude: 1, longitude: 2, speedKmh: 70, reason: 'EXCLUDED' });
    expect(out).toEqual({ deviceId: '...abcdef', device: '...aaaaaa', speedKmh: 70, reason: 'EXCLUDED' });
    expect(JSON.stringify(out)).not.toMatch(/ap-south-1|28\.1|77\.0/);
  });

  test('a huge string from a malformed message is cut short instead of filling the log', () => {
    const out = safeFields({ type: 'x'.repeat(5000), reason: 'MALFORMED' });
    expect((out.type as string).length).toBeLessThanOrEqual(121);
    expect(out.reason).toBe('MALFORMED');
  });

  test('a value that cannot be written as JSON never throws out of the function that is logging', () => {
    const circular: Record<string, unknown> = {};
    circular.self = circular;
    expect(() => logEvent('x', { circular }, () => undefined)).not.toThrow();
  });

  test('a failing sink never throws either: logging must not be able to break an alert', () => {
    expect(() => logEvent('x', { a: 1 }, () => { throw new Error('disk full'); })).not.toThrow();
  });
});

describe('the alert path writes the events needed to trace an incident', () => {
  const capture = async (run: () => Promise<unknown>) => {
    const lines: string[] = [];
    const spy = jest.spyOn(console, 'log').mockImplementation((l: string) => { lines.push(l); });
    delete process.env.KOHRA_QUIET;
    try { await run(); } finally { process.env.KOHRA_QUIET = '1'; spy.mockRestore(); }
    return lines.map((l) => JSON.parse(l) as Record<string, unknown>);
  };

  test('a refused stop, a new incident, a confirmation, a targeting run: each is one line with the incident id', async () => {
    const { deps, repo } = makeDeps({ runTargets: async () => undefined });
    const events = await capture(async () => {
      await processStop(deps, stopEvent('ap-south-1:aaaaaaaa-1111-2222-3333-444444abcdef', 3000, T0, { accM: 45 }));
      const r = (await processStop(deps, stopEvent('stopper-one', 3000, T0))) as { incidentId: string };
      await processStop(deps, stopEvent('stopper-one', 3000, T0 + 1000, { type: 'SOS', rule: undefined }));
      repo.putPosition(phone('behind-phone-0001', 3000, 1000, deps.now()));
      await runTargets(deps, r.incidentId);
    });
    const names = events.map((e) => e.evt);
    expect(names).toEqual(expect.arrayContaining(['stop_refused', 'incident_created', 'incident_updated', 'targets_run']));
    expect(events.find((e) => e.evt === 'stop_refused')).toMatchObject({ reason: 'SOURCE-GPS', deviceId: '...abcdef' });
    expect(events.find((e) => e.evt === 'incident_created')).toMatchObject({ level: 'POSSIBLE', corridorDir: 'dme-nuh#N' });
    expect(events.find((e) => e.evt === 'incident_updated')).toMatchObject({ level: 'CONFIRMED', confirmed: true });
    expect(events.find((e) => e.evt === 'targets_run')).toMatchObject({ sent: 1 });
    const all = JSON.stringify(events);
    expect(all).not.toContain('ap-south-1:aaaaaaaa');
    expect(all).not.toMatch(/"lat"|"lon"/);
  });

  test('closing an incident says why', async () => {
    const { deps, repo } = makeDeps({ runTargets: async () => undefined });
    const r = (await processStop(deps, stopEvent('stopper-one', 3000, T0))) as { incidentId: string };
    deps.clock.advance(121_000);
    const events = await capture(() => runTargets(deps, r.incidentId));
    expect(events.find((e) => e.evt === 'incident_closed')).toMatchObject({ incidentId: r.incidentId, why: 'POSSIBLE_TIMEOUT' });
    expect(repo.incidents.get(r.incidentId)!.status).toBe('CLOSED');
  });
});
