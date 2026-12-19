import { processStop } from '../candidate/handler';
import { T0, makeDeps, stopEvent } from './fakes';

test('an SOS after standing still is accepted when the trace carries the last moving heading, and refused without any', async () => {
  const still = (heading: number | null) => {
    const ev = stopEvent('a', 3000, T0, { type: 'SOS', rule: undefined });
    return { ...ev, trace: ev.trace.map((f) => ({ ...f, lat: ev.lat, lon: ev.lon, speedKmh: 0, headingDeg: heading })) };
  };
  const ok = await processStop(makeDeps().deps, still(0));
  expect(ok).toMatchObject({ status: 'incident' });
  const bad = await processStop(makeDeps().deps, still(null));
  expect(bad).not.toMatchObject({ status: 'incident' });
});
