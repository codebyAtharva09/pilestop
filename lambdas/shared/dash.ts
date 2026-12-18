import type { Decision, Incident } from './types';

/** What the dashboard receives on kohra/dash/incidents (through EventBridge and dash-publisher). */
export function incidentEvent(inc: Incident, status: Incident['status'] = inc.status) {
  return {
    incidentId: inc.incidentId, level: inc.level, status, corridorDir: inc.corridorDir, chainageM: Math.round(inc.chainageM),
    lat: inc.lat, lon: inc.lon, stoppedCount: inc.stoppedDevices.length, sos: inc.sos, replay: inc.replay, ts: inc.t2 ?? inc.createdAt,
  };
}

/** A short, anonymous label for a device id (the ids are already anonymous Cognito ids; this just keeps the log readable). */
export const shortId = (deviceId: string) => (deviceId.length > 8 ? `...${deviceId.slice(-6)}` : deviceId);

/** What the dashboard receives on kohra/dash/decisions: the decision log, without positions. */
export function decisionEvent(d: Decision, replay: boolean) {
  const ctx = d.context as { timeToHazardS?: number; upstreamDistanceM?: number };
  return {
    incidentId: d.incidentId, device: shortId(d.tsDevice.split('#')[1] ?? ''), ts: Number(d.tsDevice.split('#')[0]),
    decision: d.decision, policies: d.determiningPolicies, timeToHazardS: ctx.timeToHazardS ?? null,
    distanceM: ctx.upstreamDistanceM ?? null, replay,
  };
}
