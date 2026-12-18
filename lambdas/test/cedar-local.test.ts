import * as fs from 'fs';
import * as os from 'os';
import * as path from 'path';
import { LocalCedarAuthorizer, policyName } from '../shared/cedar-local';
import { buildContext, decide } from '../shared/decisions';

const ctx = (over = {}) => buildContext({
  level: 'CONFIRMED', timeToHazardS: 120, upstreamDistanceM: 1800, sourceAccM: 7, sourceFixAgeMs: 600, recipientAccM: 8, recipientFixAgeMs: 900,
  matchConfidencePct: 90, headingDeltaDeg: 4, sameCarriageway: true, upstream: true, ambiguous: false, insideCorridor: true, fogDriveOn: true,
  alreadyAlerted: false, ...over,
});

describe('LocalCedarAuthorizer (open-source Cedar inside the Lambda)', () => {
  const a = new LocalCedarAuthorizer();

  test('allows a valid alert and names the permit', async () => {
    const [r] = await a.batchIsAuthorized([{ deviceId: 'd', incidentId: 'i', context: ctx() }]);
    expect(decide(r, {})).toEqual({ decision: 'ALLOW', reasons: ['P-PERMIT'] });
  });

  test('denies with the F- name of the forbid, without any id mapping', async () => {
    const [r] = await a.batchIsAuthorized([{ deviceId: 'd', incidentId: 'i', context: ctx({ sameCarriageway: false }) }]);
    expect(decide(r, {})).toEqual({ decision: 'DENY', reasons: ['F-WRONG-CARRIAGEWAY'] });
  });

  test('answers a batch in order', async () => {
    const rs = await a.batchIsAuthorized([
      { deviceId: 'a', incidentId: 'i', context: ctx() },
      { deviceId: 'b', incidentId: 'i', context: ctx({ fogDriveOn: false }) },
    ]);
    expect(rs.map((r) => decide(r, {}).reasons)).toEqual([['P-PERMIT'], ['F-FOG-DRIVE-OFF']]);
  });

  test('fails closed when the policy folder is missing or invalid', async () => {
    await expect(new LocalCedarAuthorizer(path.join(os.tmpdir(), 'no-such-kohra-dir')).batchIsAuthorized([{ deviceId: 'd', incidentId: 'i', context: ctx() }])).rejects.toThrow();
    const bad = fs.mkdtempSync(path.join(os.tmpdir(), 'kohra-bad-'));
    fs.copyFileSync(path.join(__dirname, '..', '..', 'policies', 'schema.cedarschema.json'), path.join(bad, 'schema.cedarschema.json'));
    fs.writeFileSync(path.join(bad, 'permit.cedar'), 'permit (principal, action, resource) when { context.noSuchField };');
    await expect(new LocalCedarAuthorizer(bad).batchIsAuthorized([{ deviceId: 'd', incidentId: 'i', context: ctx() }])).rejects.toThrow(/validate/);
  });

  test('policy names match the deployed Verified Permissions names', () => {
    expect(policyName('permit')).toBe('P-PERMIT');
    expect(policyName('f-ambiguous-road')).toBe('F-AMBIGUOUS-ROAD');
  });
});
