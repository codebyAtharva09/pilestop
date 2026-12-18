import { describe, expect, test } from 'vitest';
import { addDecision, addIncident, emptyState, explain, MAX_ROWS, parseDecision, parseIncident, type Decision, type Incident } from '../src/state';

const inc: Incident = { incidentId: 'i', level: 'POSSIBLE', status: 'OPEN', corridorDir: 'dme-nuh#N', chainageM: 6000, lat: 28.1, lon: 77, stoppedCount: 1, sos: false, replay: true, ts: 1 };
const dec: Decision = { incidentId: 'i', device: '...abc', ts: 1, decision: 'DENY', policies: ['F-DUPLICATE'], timeToHazardS: 9, distanceM: 200, replay: true };

describe('incidents', () => {
  test('confirmed never goes back to possible, and closed stays closed', () => {
    let s = addIncident(emptyState, inc);
    s = addIncident(s, { ...inc, level: 'CONFIRMED', ts: 2 });
    s = addIncident(s, inc); // a late, older event
    expect(s.incidents.i.level).toBe('CONFIRMED');
    s = addIncident(s, { ...inc, level: 'CONFIRMED', status: 'CLOSED', ts: 3 });
    s = addIncident(s, { ...inc, level: 'CONFIRMED', ts: 4 });
    expect(s.incidents.i.status).toBe('CLOSED');
  });
  test('bad messages are rejected', () => {
    for (const bad of [null, {}, { ...inc, level: 'MAYBE' }, { ...inc, lat: 'x' }, { ...inc, status: 'HALF' }]) expect(parseIncident(bad)).toBeNull();
    expect(parseIncident(inc)).toEqual(inc);
    for (const bad of [null, { ...dec, decision: 'PERHAPS' }, { ...dec, policies: [1] }, { ...dec, device: '' }]) expect(parseDecision(bad)).toBeNull();
    expect(parseDecision(dec)).toEqual(dec);
  });
});

describe('decision log', () => {
  test('a repeated outcome for a phone is one row with a count', () => {
    let s = emptyState;
    for (let t = 1; t <= 5; t++) s = addDecision(s, { ...dec, ts: t });
    expect(s.rows).toHaveLength(1);
    expect(s.rows[0]).toMatchObject({ count: 5, ts: 5 });
  });
  test('a changed outcome is a new row, newest first', () => {
    let s = addDecision(emptyState, { ...dec, decision: 'ALLOW', policies: ['P-PERMIT'] });
    s = addDecision(s, { ...dec, ts: 2 });
    expect(s.rows.map((r) => r.decision)).toEqual(['DENY', 'ALLOW']);
  });
  test('the log is bounded', () => {
    let s = emptyState;
    for (let i = 0; i < MAX_ROWS + 20; i++) s = addDecision(s, { ...dec, device: `d${i}` });
    expect(s.rows).toHaveLength(MAX_ROWS);
  });
  test('reasons are written in words', () => {
    expect(explain({ decision: 'DENY', policies: ['F-WRONG-CARRIAGEWAY'] })).toBe('not behind the stop on this carriageway');
    expect(explain({ decision: 'DENY', policies: [] })).toBe('too far to warn yet');
    expect(explain({ decision: 'DENY', policies: ['F-NEW'] })).toBe('F-NEW');
  });
});
