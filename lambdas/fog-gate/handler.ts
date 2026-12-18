import { DynamoDBClient } from '@aws-sdk/client-dynamodb';
import { DynamoDBDocumentClient, PutCommand } from '@aws-sdk/lib-dynamodb';
import { IotPublish } from '../shared/aws';
import { CORRIDOR_IDS, loadCorridor } from '../shared/corridor';
import type { IotPublisher } from '../shared/ports';

export const VISIBILITY_LIMIT_M = 1000;
const IST_OFFSET_MS = 330 * 60_000;

/**
 * Fog risk: the forecast visibility is under 1,000 m, between 04:00 and 09:00 IST, from November to
 * February. This only SUGGESTS Fog Drive ("Fog risk HIGH, turn on Fog Drive"): the driver's switch arms the
 * app and the gate never arms or disarms it. The research found Open-Meteo's skill for dense fog over the
 * Indo-Gangetic plain is unproven, so 1,000 m is a starting value, not a validated trigger.
 */
export function isArmed(hourlyVisibilityM: number[], nowIst: Date): boolean {
  const ist = new Date(nowIst.getTime() + IST_OFFSET_MS); // read the IST wall clock through the UTC getters
  const hour = ist.getUTCHours();
  const month = ist.getUTCMonth(); // 0 = January
  const winter = month >= 10 || month <= 1;
  if (!winter || hour < 4 || hour >= 9) return false;
  const finite = hourlyVisibilityM.filter((v) => Number.isFinite(v));
  return finite.length > 0 && Math.min(...finite) < VISIBILITY_LIMIT_M;
}

export type FogMessage = { corridorId: string; visibilityM: number; armed: boolean; source: 'open-meteo'; validAt: string };
export type FogDeps = {
  fetchJson: (url: string) => Promise<{ hourly?: { time?: string[]; visibility?: (number | null)[] } }>;
  putFog: (item: FogMessage) => Promise<void>;
  iot: IotPublisher;
  now: () => number;
};

export const forecastUrl = (lat: number, lon: number) =>
  `https://api.open-meteo.com/v1/forecast?latitude=${lat.toFixed(4)}&longitude=${lon.toFixed(4)}&hourly=visibility&timezone=Asia%2FKolkata&forecast_days=2`;

/** Three points along a corridor (start, middle, end of the northbound line). */
export function samplePoints(corridorId: string): [number, number][] {
  const pts = loadCorridor(corridorId).N.pts;
  return [pts[0], pts[Math.floor(pts.length / 2)], pts[pts.length - 1]];
}

const istIso = (ms: number) => new Date(ms + IST_OFFSET_MS).toISOString().replace(/\.\d+Z$/, '+05:30');

/** Visibility of the hour containing `nowMs` (IST), or undefined if the forecast does not cover it. */
export function currentHourVisibility(payload: Awaited<ReturnType<FogDeps['fetchJson']>>, nowMs: number): number | undefined {
  const stamp = istIso(nowMs).slice(0, 13) + ':00'; // "2026-12-19T05:00"
  const i = payload.hourly?.time?.indexOf(stamp) ?? -1;
  const v = i >= 0 ? payload.hourly?.visibility?.[i] : undefined;
  return typeof v === 'number' ? v : undefined;
}

export async function refreshFog(deps: FogDeps, ids: string[] = CORRIDOR_IDS): Promise<FogMessage[]> {
  const now = deps.now();
  const out: FogMessage[] = [];
  for (const corridorId of ids) {
    const readings: number[] = [];
    for (const [lat, lon] of samplePoints(corridorId)) {
      try {
        const v = currentHourVisibility(await deps.fetchJson(forecastUrl(lat, lon)), now);
        if (v !== undefined) readings.push(v);
      } catch {
        // a failed point is simply missing; with no readings at all the gate is not armed and nothing is published
      }
    }
    if (readings.length === 0) continue;
    const msg: FogMessage = {
      corridorId, visibilityM: Math.min(...readings), armed: isArmed(readings, new Date(now)), source: 'open-meteo',
      validAt: istIso(now).slice(0, 13) + ':00:00+05:30',
    };
    await deps.putFog(msg);
    await deps.iot.publish(`kohra/fog/${corridorId}`, msg, { qos: 1, retain: true });
    out.push(msg);
  }
  return out;
}

export const handler = async () => {
  const doc = DynamoDBDocumentClient.from(new DynamoDBClient({ region: process.env.AWS_REGION }));
  return refreshFog({
    fetchJson: async (url) => (await fetch(url, { signal: AbortSignal.timeout(6_000) })).json() as never,
    putFog: async (item) => { await doc.send(new PutCommand({ TableName: process.env.TABLE_FOG_GATE ?? 'FogGate', Item: item })); },
    iot: new IotPublish(),
    now: () => Date.now(),
  });
};
