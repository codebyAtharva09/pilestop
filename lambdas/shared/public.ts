import type { Decision, Incident } from './types';

/** A short, anonymous label for a device id (the ids are already random Cognito ids; this keeps the log readable). */
export const shortId = (deviceId: string) => (deviceId.length > 8 ? `...${deviceId.slice(-6)}` : deviceId);

/** One decision as shown publicly: when, which anonymous phone, allow or deny, why, how far. No positions. */
export function publicDecision(d: Decision) {
  const ctx = d.context as { timeToHazardS?: number; upstreamDistanceM?: number; replay?: boolean };
  const [ts, device] = d.tsDevice.split('#');
  return {
    ts: Number(ts), device: shortId(device ?? ''), decision: d.decision, policies: d.determiningPolicies,
    timeToHazardS: ctx.timeToHazardS ?? null, distanceM: ctx.upstreamDistanceM ?? null, replay: ctx.replay === true,
  };
}

/** One incident as shown publicly: level, road and distance along it. No coordinates, no device ids. */
export function publicIncident(i: Incident) {
  return {
    level: i.level, status: i.status, corridorDir: i.corridorDir, chainageM: Math.round(i.chainageM),
    stoppedCount: i.stoppedDevices.length, sos: i.sos, replay: i.replay, ts: i.t2 ?? i.createdAt,
  };
}
