import * as fs from 'fs';
import * as path from 'path';
// eslint-disable-next-line @typescript-eslint/no-var-requires
const cedar = require('@cedar-policy/cedar-wasm/nodejs');
import { buildContext, CedarContext, ContextInput, decide } from '../shared/decisions';

const DIR = path.join(__dirname, '..', '..', 'policies');
const FILES = fs.readdirSync(DIR).filter((f) => f.endsWith('.cedar'));
const policies: Record<string, string> = Object.fromEntries(FILES.map((f) => [f.replace('.cedar', ''), fs.readFileSync(path.join(DIR, f), 'utf-8')]));
const schema = JSON.parse(fs.readFileSync(path.join(DIR, 'schema.cedarschema.json'), 'utf-8'));
// file name -> the name used in the decision log
const NAMES: Record<string, string> = Object.fromEntries(Object.keys(policies).map((k) => [k, k === 'permit' ? 'P-PERMIT' : k.toUpperCase()]));

function evaluate(ctx: CedarContext) {
  const out = cedar.isAuthorized({
    principal: { type: 'Kohra::Device', id: 'dev' },
    action: { type: 'Kohra::Action', id: 'SendAlert' },
    resource: { type: 'Kohra::Incident', id: 'inc' },
    context: ctx,
    policies: { staticPolicies: policies },
    entities: [],
    schema,
  });
  expect(out.type).toBe('success');
  const r = out.response;
  return decide({ decision: r.decision, determiningPolicies: r.diagnostics.reason.map((policyId: string) => ({ policyId })) }, NAMES);
}

const good: ContextInput = {
  level: 'CONFIRMED', timeToHazardS: 150, upstreamDistanceM: 3000, sourceAccM: 7, sourceFixAgeMs: 600, recipientAccM: 8,
  recipientFixAgeMs: 1500, matchConfidencePct: 90, headingDeltaDeg: 4, sameCarriageway: true, upstream: true,
  ambiguous: false, insideCorridor: true, fogDriveOn: true, alreadyAlerted: false,
};
const ctx = (over: Partial<ContextInput> = {}) => buildContext({ ...good, ...over });

describe('the policy set', () => {
  test('is the permit plus seven forbids, and it validates against the schema', () => {
    expect(FILES.sort()).toEqual(['f-ambiguous-road.cedar', 'f-duplicate.cedar', 'f-fog-drive-off.cedar', 'f-outside-corridor.cedar',
      'f-recipient-gps.cedar', 'f-source-gps.cedar', 'f-wrong-carriageway.cedar', 'permit.cedar']);
    const v = cedar.validate({ validationSettings: { mode: 'strict' }, schema, policies: { staticPolicies: policies } });
    expect(v.type).toBe('success');
    expect(v.validationErrors).toEqual([]);
  });
});

describe('P-PERMIT', () => {
  test('a fully valid CONFIRMED context with time to hazard 150 is ALLOW', () => {
    expect(evaluate(ctx())).toEqual({ decision: 'ALLOW', reasons: ['P-PERMIT'] });
  });
  test('CONFIRMED with 151 is DENY and no permit matched (default deny)', () => {
    expect(evaluate(ctx({ timeToHazardS: 151 }))).toEqual({ decision: 'DENY', reasons: [] });
  });
  test('POSSIBLE with 60 is ALLOW, with 61 is DENY', () => {
    expect(evaluate(ctx({ level: 'POSSIBLE', timeToHazardS: 60 })).decision).toBe('ALLOW');
    expect(evaluate(ctx({ level: 'POSSIBLE', timeToHazardS: 61 })).decision).toBe('DENY');
  });
});

describe('each forbid, triggered alone, denies and names itself', () => {
  test.each<[string, Partial<ContextInput>]>([
    ['F-OUTSIDE-CORRIDOR', { insideCorridor: false }],
    ['F-AMBIGUOUS-ROAD', { ambiguous: true }],
    ['F-AMBIGUOUS-ROAD', { matchConfidencePct: 69 }],
    ['F-WRONG-CARRIAGEWAY', { sameCarriageway: false }],
    ['F-WRONG-CARRIAGEWAY', { upstream: false }],
    ['F-WRONG-CARRIAGEWAY', { headingDeltaDeg: 31 }],
    ['F-SOURCE-GPS', { sourceAccM: 31 }],
    ['F-SOURCE-GPS', { sourceFixAgeMs: 11_000 }],
    ['F-RECIPIENT-GPS', { recipientAccM: 31 }],
    ['F-RECIPIENT-GPS', { recipientFixAgeMs: 11_000 }],
    ['F-FOG-DRIVE-OFF', { fogDriveOn: false }],
    ['F-DUPLICATE', { alreadyAlerted: true }],
  ])('%s %j', (name, over) => {
    expect(evaluate(ctx(over))).toEqual({ decision: 'DENY', reasons: [name] });
  });

  test('the boundary values are allowed: 70 percent, 30 m, 10 s, 30 degrees', () => {
    expect(evaluate(ctx({ matchConfidencePct: 70, sourceAccM: 30, recipientAccM: 30, sourceFixAgeMs: 10_000, recipientFixAgeMs: 10_000, headingDeltaDeg: 30 })).decision).toBe('ALLOW');
  });

  test('several forbids at once are all reported, so the log shows every reason', () => {
    const r = evaluate(ctx({ fogDriveOn: false, alreadyAlerted: true }));
    expect(r.decision).toBe('DENY');
    expect(r.reasons.sort()).toEqual(['F-DUPLICATE', 'F-FOG-DRIVE-OFF']);
  });
});

describe('buildContext', () => {
  test('rounds every number to an integer (accuracy 7.6 gives 8) and converts fix age to seconds', () => {
    const c = ctx({ sourceAccM: 7.6, recipientFixAgeMs: 2600, timeToHazardS: 49.6 });
    expect(c.sourceAccuracyM).toBe(8);
    expect(c.recipientFixAgeS).toBe(3);
    expect(c.timeToHazardS).toBe(50);
    for (const v of Object.values(c)) if (typeof v === 'number') expect(Number.isInteger(v)).toBe(true);
  });
  test('has exactly the context fields of the Cedar schema', () => {
    const attrs = Object.keys(schema.Kohra.actions.SendAlert.appliesTo.context.attributes).sort();
    expect(Object.keys(ctx()).sort()).toEqual(attrs);
  });
});

describe('decide', () => {
  test('anything that is not an explicit ALLOW is DENY', () => {
    for (const d of [undefined, '', 'MAYBE', 'ERROR']) expect(decide({ decision: d }, {}).decision).toBe('DENY');
    expect(decide({ decision: 'ALLOW' }, {}).decision).toBe('ALLOW');
  });
  test('maps Verified Permissions policy ids to names, keeping unknown ids visible', () => {
    expect(decide({ decision: 'DENY', determiningPolicies: [{ policyId: 'abc' }, { policyId: 'zzz' }] }, { abc: 'F-DUPLICATE' }).reasons).toEqual(['F-DUPLICATE', 'zzz']);
  });
});
