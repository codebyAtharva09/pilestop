import { pointAt, type Collection } from './road';
import { addDecision, addIncident, emptyState, type State } from './state';

/** Shown only when there is no config.json, and labelled on screen as sample data. It mirrors scenario I1. */
export function sampleState(road: Collection): State {
  const [lon, lat] = pointAt(road, 'N', 6000) ?? [76.999, 28.111];
  const base = { incidentId: 'sample-incident', replay: true };
  let s = addIncident(emptyState, { ...base, level: 'CONFIRMED', status: 'OPEN', corridorDir: 'dme-nuh#N', chainageM: 6000, lat, lon, stoppedCount: 2, sos: false, ts: 1 });
  s = addDecision(s, { ...base, device: '...phoneB', ts: 2, decision: 'ALLOW', policies: ['P-PERMIT'], timeToHazardS: 86, distanceM: 1800 });
  s = addDecision(s, { ...base, device: '...phoneC', ts: 3, decision: 'DENY', policies: ['F-WRONG-CARRIAGEWAY'], timeToHazardS: null, distanceM: null });
  return s;
}
