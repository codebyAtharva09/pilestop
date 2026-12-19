import Ajv2020 from 'ajv/dist/2020';
import addFormats from 'ajv-formats';
import * as fs from 'fs';
import * as path from 'path';

const ROOT = path.join(__dirname, '..');
const NAMES = ['position', 'stop', 'alert', 'ack', 'fog', 'control'] as const;
const read = (p: string) => JSON.parse(fs.readFileSync(path.join(ROOT, p), 'utf-8'));

const ajv = new Ajv2020({ allErrors: true, strict: true });
addFormats(ajv);
const validators = Object.fromEntries(NAMES.map((n) => [n, ajv.compile(read(`schemas/${n}.schema.json`))]));
const fixture = (n: string) => read(`fixtures/${n}.json`);

describe('each fixture validates against its schema', () => {
  test.each(NAMES)('%s', (n) => {
    const ok = validators[n](fixture(n));
    expect(validators[n].errors).toBeNull();
    expect(ok).toBe(true);
  });
});

describe('fog message with an airport observation', () => {
  test('the example validates, and the field stays optional', () => {
    expect(validators.fog(fixture('fog-observed'))).toBe(true);
    expect(validators.fog(fixture('fog'))).toBe(true);
  });
  test('an observation needs its station, a visibility within 0 to 10 km, and a time', () => {
    for (const bad of [{ visibilityM: 100, observedAt: '2026-12-18T16:30:00Z' }, { station: 'VIAG', visibilityM: 99999, observedAt: '2026-12-18T16:30:00Z' }, { station: 'viag', visibilityM: 10, observedAt: '2026-12-18T16:30:00Z' }, { station: 'VIAG', visibilityM: 10 }]) {
      const m = fixture('fog-observed');
      m.observed = bad;
      expect(validators.fog(m)).toBe(false);
    }
  });
});

describe('fog message freshness contract', () => {
  test('an UNAVAILABLE message validates, with null numbers and not armed', () => {
    expect(validators.fog(fixture('fog-unavailable'))).toBe(true);
  });
  test('a message without status or issuedAt, or with a text visibility, is rejected', () => {
    for (const drop of ['status', 'issuedAt', 'forecastVisibilityM']) {
      const m = fixture('fog');
      delete m[drop];
      expect(validators.fog(m)).toBe(false);
    }
    const bad = fixture('fog');
    bad.visibilityM = 'low';
    expect(validators.fog(bad)).toBe(false);
    const neg = fixture('fog');
    neg.forecastVisibilityM = -5;
    expect(validators.fog(neg)).toBe(false);
  });
});

describe('invalid messages are rejected', () => {
  test('position without deviceId fails', () => {
    const p = fixture('position');
    delete p.deviceId;
    expect(validators.position(p)).toBe(false);
  });
  test('position with more than 5 recent fixes fails', () => {
    const p = fixture('position');
    p.recent = Array(6).fill(p.recent[0]);
    expect(validators.position(p)).toBe(false);
  });
  test('position headingDeg may be null (no usable heading at low speed)', () => {
    const p = fixture('position');
    p.headingDeg = null;
    expect(validators.position(p)).toBe(true);
  });
  test('stop with type CRASH fails', () => {
    const s = fixture('stop');
    s.type = 'CRASH';
    expect(validators.stop(s)).toBe(false);
  });
  test('SOS needs no rule', () => {
    const s = fixture('stop');
    s.type = 'SOS';
    delete s.rule;
    expect(validators.stop(s)).toBe(true);
  });
  test('alert with level MAYBE fails', () => {
    const a = fixture('alert');
    a.level = 'MAYBE';
    expect(validators.alert(a)).toBe(false);
  });
  test('alert with a distance bucket that is not 500, 1000, 2000 or 3000 fails', () => {
    const a = fixture('alert');
    a.distanceBucketM = 750;
    expect(validators.alert(a)).toBe(false);
  });
  test('ack must carry clockOffsetMs, and it may be null', () => {
    const a = fixture('ack');
    a.clockOffsetMs = null;
    expect(validators.ack(a)).toBe(true);
    delete a.clockOffsetMs;
    expect(validators.ack(a)).toBe(false);
  });
  test('control with an unknown command or a bad trace id fails', () => {
    const c = fixture('control');
    expect(validators.control({ ...c, cmd: 'REBOOT' })).toBe(false);
    expect(validators.control({ ...c, traceId: '../etc/passwd' })).toBe(false);
  });
  test('no schema allows extra fields (names and phone numbers cannot sneak in)', () => {
    for (const n of NAMES) expect(validators[n]({ ...fixture(n), phoneNumber: '+91' })).toBe(false);
  });
});

describe('defaults.json', () => {
  const expected = [
    'preSpeedKmh', 'preHoldS', 'dropToKmh', 'dropWithinS', 'holdFromKmh', 'holdToKmh', 'holdS', 'maxAccM',
    'maxFixAgeS', 'consecutiveGoodFixes', 'exclusionRadiusM', 'cooldownS', 'confirmRadiusM', 'confirmWindowS',
    'possibleTthS', 'confirmedTthS', 'speedFloorKmh', 'candidateRangeM', 'carriagewayMaxDistM',
    'maxHeadingDeltaDeg', 'minMatchConfidencePct', 'possibleTimeoutS', 'maxIncidentS', 'closeSpeedKmh',
    'alertTtlS', 'avpTimeoutMs', 'positionTtlS',
  ];
  test('has exactly the agreed keys', () => {
    expect(Object.keys(read('config/defaults.json')).sort()).toEqual([...expected].sort());
  });
  test('values follow the TRD', () => {
    const d = read('config/defaults.json');
    expect(d).toMatchObject({ preSpeedKmh: 50, dropToKmh: 10, dropWithinS: 4, maxAccM: 30, maxFixAgeS: 10,
      exclusionRadiusM: 150, cooldownS: 120, confirmRadiusM: 200, confirmWindowS: 120, possibleTthS: 60,
      confirmedTthS: 150, speedFloorKmh: 20, candidateRangeM: 3200, carriagewayMaxDistM: 12,
      maxHeadingDeltaDeg: 30, minMatchConfidencePct: 70, avpTimeoutMs: 800, alertTtlS: 30, positionTtlS: 300 });
  });
});
