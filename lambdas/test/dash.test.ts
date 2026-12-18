import { processStop } from '../candidate/handler';
import { runTargets } from '../targets/handler';
import { decisionEvent, incidentEvent, shortId } from '../shared/dash';
import { T0, makeDeps, oppositePhone, phone, stopEvent } from './fakes';

const CH = 3000;

describe('dashboard feed', () => {
  test('incident events carry the position and the level, but no device ids', async () => {
    const { deps, events } = makeDeps({ runTargets: async () => undefined });
    await processStop(deps, stopEvent('stopper-device-id-123456', CH, T0));
    const e = events[0].detail as Record<string, unknown>;
    expect(e).toMatchObject({ level: 'POSSIBLE', status: 'OPEN', corridorDir: 'dme-nuh#N', stoppedCount: 1, replay: false });
    expect(typeof e.lat).toBe('number');
    expect(JSON.stringify(e)).not.toContain('stopper-device-id');
  });

  test('every decision goes to the dashboard with its policies, and a refusal before an incident too', async () => {
    const sent: Record<string, unknown>[] = [];
    const { deps, repo } = makeDeps({ dash: async (d) => { sent.push(d); } });
    await processStop(deps, stopEvent('a', CH, T0, { accM: 45 }));
    expect(sent[0]).toMatchObject({ decision: 'DENY', policies: ['SOURCE-GPS'] });

    deps.runTargets = async () => undefined;
    const { incidentId } = (await processStop(deps, stopEvent('stopper', CH, T0))) as { incidentId: string };
    await processStop(deps, stopEvent('stopper', CH, T0 + 1000, { type: 'SOS', rule: undefined }));
    repo.putPosition(phone('behind-phone-0001', CH, 1000, deps.now()));
    repo.putPosition(oppositePhone('opposite-phone-0002', CH - 800, deps.now()));
    await runTargets(deps, incidentId);
    const forIncident = sent.filter((d) => d.incidentId === incidentId);
    expect(forIncident.map((d) => [d.device, d.decision])).toEqual(expect.arrayContaining([['...e-0001', 'ALLOW'], ['...e-0002', 'DENY']]));
    expect(forIncident.find((d) => d.device === '...e-0002')!.policies).toContain('F-WRONG-CARRIAGEWAY');
  });

  test('a failing dashboard feed never blocks or changes an alert', async () => {
    const { deps, repo, published } = makeDeps({ runTargets: async () => undefined, dash: async () => { throw new Error('iot down'); } });
    const { incidentId } = (await processStop(deps, stopEvent('stopper', CH, T0))) as { incidentId: string };
    await processStop(deps, stopEvent('stopper', CH, T0 + 1000, { type: 'SOS', rule: undefined }));
    repo.putPosition(phone('b', CH, 1000, deps.now()));
    expect((await runTargets(deps, incidentId)).sent).toBe(1);
    expect(published).toHaveLength(1);
  });

  test('helpers', () => {
    expect(shortId('ap-south-1:1234567890')).toBe('...567890');
    expect(shortId('abc')).toBe('abc');
    const d = decisionEvent({ incidentId: 'i', tsDevice: '1000#ap-south-1:abcdefgh', decision: 'DENY', determiningPolicies: ['F-DUPLICATE'], context: { timeToHazardS: 9, upstreamDistanceM: 200 }, expiresAt: 0 }, true);
    expect(d).toEqual({ incidentId: 'i', device: '...cdefgh', ts: 1000, decision: 'DENY', policies: ['F-DUPLICATE'], timeToHazardS: 9, distanceM: 200, replay: true });
    expect(incidentEvent({ incidentId: 'i', corridorDir: 'x#N', chainageM: 10.4, lat: 1, lon: 2, level: 'POSSIBLE', status: 'OPEN', stoppedDevices: ['a'], sos: false, t0First: 0, version: 1, replay: false, createdAt: 5, expiresAt: 0 }, 'CLOSED').status).toBe('CLOSED');
  });
});
