import { isWellFormed, processStop } from '../candidate/handler';
import { isWellFormedPosition, runTargets } from '../targets/handler';
import { T0, makeDeps, phone, stopEvent } from './fakes';

const CH = 3000;
const good = () => stopEvent('a', CH, T0) as Record<string, any>;
const withTrace = (mutate: (t: Record<string, any>[]) => void) => { const e = good(); mutate(e.trace); return e; };

describe('a stop event must be exactly what the phone sends', () => {
  test('the real shape is accepted, for STOP and for SOS, with and without a rule', () => {
    expect(isWellFormed(good())).toBe(true);
    expect(isWellFormed({ ...good(), type: 'SOS', rule: undefined })).toBe(true);
    expect(isWellFormed({ ...good(), trace: [] })).toBe(true);
    expect(isWellFormed(withTrace((t) => { t[0].headingDeg = null; }))).toBe(true);
  });

  const bad: [string, Record<string, unknown>][] = [
    ['null', null as never], ['a string', 'stop' as never], ['an array', [] as never],
    ['empty deviceId', { ...good(), deviceId: '' }],
    ['over-long deviceId', { ...good(), deviceId: 'x'.repeat(101) }],
    ['numeric deviceId', { ...good(), deviceId: 12345 }],
    ['empty eventId', { ...good(), eventId: '' }],
    ['over-long eventId', { ...good(), eventId: 'e'.repeat(101) }],
    ['unknown type', { ...good(), type: 'CRASH' }],
    ['lower-case type', { ...good(), type: 'stop' }],
    ['unknown rule', { ...good(), rule: 'WHENEVER' }],
    ['replay as a string', { ...good(), replay: 'false' }],
    ['replay missing', { ...good(), replay: undefined }],
    ['replay as a number', { ...good(), replay: 0 }],
    ['t0 as a string', { ...good(), t0: String(T0) }],
    ['t0 NaN', { ...good(), t0: NaN }],
    ['t0 Infinity', { ...good(), t0: Infinity }],
    ['t0 zero', { ...good(), t0: 0 }],
    ['latitude 91', { ...good(), lat: 91 }],
    ['latitude -90.5', { ...good(), lat: -90.5 }],
    ['longitude 181', { ...good(), lon: 181 }],
    ['longitude as text', { ...good(), lon: '77.1' }],
    ['latitude NaN', { ...good(), lat: NaN }],
    ['accuracy negative', { ...good(), accM: -1 }],
    ['accuracy absurd', { ...good(), accM: 1e9 }],
    ['accuracy as text', { ...good(), accM: '5' }],
    ['fix age negative', { ...good(), fixAgeMs: -5 }],
    ['fix age Infinity', { ...good(), fixAgeMs: Infinity }],
    ['trace missing', { ...good(), trace: undefined }],
    ['trace as an object', { ...good(), trace: {} }],
    ['trace of 11 fixes', { ...good(), trace: Array.from({ length: 11 }, () => good().trace[0]) }],
    ['a trace point that is a string', withTrace((t) => { t[1] = 'x' as never; })],
    ['a trace point that is an array', withTrace((t) => { t[1] = [] as never; })],
    ['a trace point that is null', withTrace((t) => { t[1] = null as never; })],
    ['trace latitude 95', withTrace((t) => { t[0].lat = 95; })],
    ['trace longitude -200', withTrace((t) => { t[0].lon = -200; })],
    ['trace speed negative', withTrace((t) => { t[0].speedKmh = -1; })],
    ['trace speed 900 km/h', withTrace((t) => { t[0].speedKmh = 900; })],
    ['trace speed as text', withTrace((t) => { t[0].speedKmh = '60'; })],
    ['trace heading 400', withTrace((t) => { t[0].headingDeg = 400; })],
    ['trace heading as text', withTrace((t) => { t[0].headingDeg = 'north'; })],
    ['trace timestamp NaN', withTrace((t) => { t[0].ts = NaN; })],
    ['trace running backwards in time', withTrace((t) => { t[0].ts = T0 - 500; t[1].ts = T0 - 9000; })],
    ['trace from after the event', withTrace((t) => { t[2].ts = T0 + 60_000; })],
    ['trace from an hour before the event', withTrace((t) => { t[0].ts = T0 - 3_600_000; t[1].ts = T0 - 3_599_000; })],
    ['trace 50 km from the stop', withTrace((t) => { t[0].lat += 0.5; })],
  ];
  test.each(bad)('is refused: %s', (_name, ev) => { expect(isWellFormed(ev)).toBe(false); });

  test('refused events leave a MALFORMED decision and warn nobody', async () => {
    const ctx = makeDeps();
    ctx.repo.putPosition(phone('b', CH, 1000, ctx.deps.now()));
    for (const [, ev] of bad) {
      const r = await processStop(ctx.deps, ev as never);
      expect(r).toEqual({ status: 'refused', reason: 'MALFORMED' });
    }
    expect(ctx.published).toHaveLength(0);
    expect(ctx.repo.incidents.size).toBe(0);
  });

  test('an oversized event with a huge trace is refused without being walked', async () => {
    const ctx = makeDeps();
    const e = good();
    e.trace = Array.from({ length: 100_000 }, () => e.trace[0]);
    expect(await processStop(ctx.deps, e as never)).toEqual({ status: 'refused', reason: 'MALFORMED' });
  });

  test('a stale event is refused as STALE (the existing 5-minute skew rule), a well-formed future one too', async () => {
    const ctx = makeDeps();
    expect(await processStop(ctx.deps, stopEvent('a', CH, T0 - 6 * 60_000) as never)).toEqual({ status: 'refused', reason: 'STALE' });
    expect(await processStop(ctx.deps, stopEvent('a', CH, T0 + 6 * 60_000) as never)).toEqual({ status: 'refused', reason: 'STALE' });
  });
});

describe('a stored recipient position must be what a phone sends', () => {
  const p = () => phone('p', CH, 1000, T0) as Record<string, any>;
  test('the real shape is accepted', () => { expect(isWellFormedPosition(p())).toBe(true); });

  const bad: [string, Record<string, unknown>][] = [
    ['latitude 100', { ...p(), lat: 100 }], ['longitude 200', { ...p(), lon: 200 }], ['speed negative', { ...p(), speedKmh: -3 }],
    ['speed 5000', { ...p(), speedKmh: 5000 }], ['accuracy negative', { ...p(), accM: -1 }], ['heading 361', { ...p(), headingDeg: 361 }],
    ['fogDrive as text', { ...p(), fogDrive: 'yes' }], ['replay missing', { ...p(), replay: undefined }], ['vehicle type unknown', { ...p(), vehicleType: 'ROCKET' }],
    ['empty deviceId', { ...p(), deviceId: '' }], ['ts NaN', { ...p(), ts: NaN }], ['recent as a string', { ...p(), recent: 'x' }],
    ['21 recent fixes', { ...p(), recent: Array.from({ length: 21 }, () => p().recent[0]) }],
    ['a recent fix with latitude 99', { ...p(), recent: [{ ...p().recent[0], lat: 99 }] }],
    ['a recent fix that is an array', { ...p(), recent: [[]] }],
  ];
  test.each(bad)('is rejected: %s', (_n, pos) => { expect(isWellFormedPosition(pos)).toBe(false); });

  test('a position with an impossible speed is skipped, logged MALFORMED, and the good phone is still warned', async () => {
    const ctx = makeDeps({ runTargets: async () => undefined });
    const { incidentId } = (await processStop(ctx.deps, stopEvent('s', CH, T0))) as { incidentId: string };
    await processStop(ctx.deps, stopEvent('s', CH, T0 + 1000, { type: 'SOS', rule: undefined }));
    ctx.repo.putPosition(phone('good', CH, 1000, ctx.deps.now()));
    ctx.repo.putPosition({ ...phone('fast', CH, 900, ctx.deps.now()), speedKmh: 5000 });
    const r = await runTargets(ctx.deps, incidentId);
    expect(r.sent).toBe(1);
    expect(ctx.published.map((x) => x.topic)).toEqual(['kohra/alert/good']);
    expect(ctx.repo.decisions.filter((d) => d.tsDevice.endsWith('#fast')).map((d) => d.determiningPolicies[0])).toEqual(['MALFORMED']);
  });
});
