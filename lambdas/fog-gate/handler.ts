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

/** What an airport measured (METAR). */
export type Observation = { station: string; visibilityM: number; observedAt: string };
/**
 * The retained fog state of one road (topic kohra/fog/{corridorId}). The freshness contract:
 *  - status OK: at least one source (forecast, airport report) was read in this run. `forecastVisibilityM` is the forecast alone
 *    (null if only the airport could be read) and `observed` is the airport alone, so the two stay distinguishable;
 *    `visibilityM` is the lowest of both.
 *  - status UNAVAILABLE: this run could read neither. It is PUBLISHED (retained) so a phone never keeps showing an older
 *    reading as if it were current. `visibilityM` and `forecastVisibilityM` are null and `armed` is false.
 *  - `issuedAt` is when this message was made, `validAt` the start of the forecast hour it describes. A phone treats the
 *    message as stale once either is too old (see FogForecasts in the Android core).
 */
export type FogMessage = {
  corridorId: string; status: 'OK' | 'UNAVAILABLE';
  visibilityM: number | null; forecastVisibilityM: number | null;
  armed: boolean; source: 'open-meteo'; validAt: string; issuedAt: string; observed?: Observation;
};

/** The airport nearest to each corridor: Delhi for the Delhi-Mumbai Expressway at Nuh, Agra for the Yamuna Expressway at Mathura. */
export const OBSERVATION_STATIONS: Record<string, string> = { 'dme-nuh': 'VIDP', 'yew-mathura': 'VIAG' };
const MAX_OBSERVATION_AGE_MS = 2 * 3_600_000;
export const metarUrl = (station: string) => `https://aviationweather.gov/api/data/metar?ids=${station}&format=raw&hours=3`;

/**
 * Visibility from the NEWEST airport report in a METAR text (metres; CAVOK and 9999 mean 10 km or more). A report
 * older than two hours, or one that cannot be read, gives undefined: stale or guessed fog must never arm the gate.
 */
export function parseMetarVisibility(raw: string, nowMs: number): Observation | undefined {
  const now = new Date(nowMs);
  let best: (Observation & { at: number }) | undefined;
  for (const line of raw.split(/\r?\n/)) {
    const m = line.match(/^(?:METAR|SPECI)\s+(?:COR\s+)?([A-Z]{4})\s+(\d{2})(\d{2})(\d{2})Z\s+(.*)$/);
    if (!m) continue;
    const [, station, dd, hh, mi, rest] = m;
    const tokens = rest.split(/\s+/).filter((t) => t !== 'AUTO' && t !== 'COR');
    let i = tokens.findIndex((t) => /^(VRB|\d{3})\d{2,3}(G\d{2,3})?(KT|MPS)$/.test(t));
    i = i + 1;                                                                    // the group after the wind
    if (tokens[i] && /^\d{3}V\d{3}$/.test(tokens[i])) i++;                          // skip a wind-variation group
    const vis = tokens[i] === 'CAVOK' ? 10_000 : tokens[i] && /^\d{4}$/.test(tokens[i]) ? (Number(tokens[i]) >= 9999 ? 10_000 : Number(tokens[i])) : undefined;
    if (vis === undefined) continue;
    let at = Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), Number(dd), Number(hh), Number(mi));
    if (at > nowMs + 3_600_000) at = Date.UTC(now.getUTCFullYear(), now.getUTCMonth() - 1, Number(dd), Number(hh), Number(mi));   // a report from last month
    if (nowMs - at > MAX_OBSERVATION_AGE_MS || at - nowMs > 3_600_000) continue;
    if (!best || at > best.at) best = { station, visibilityM: vis, observedAt: new Date(at).toISOString(), at };
  }
  return best ? { station: best.station, visibilityM: best.visibilityM, observedAt: best.observedAt } : undefined;
}
export type FogDeps = {
  fetchJson: (url: string) => Promise<{ hourly?: { time?: string[]; visibility?: (number | null)[] } }>;
  /** Airport reports as text. Optional: without it, or if it fails, only the forecast is used. */
  fetchText?: (url: string) => Promise<string>;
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
        // a failed point is simply missing; with no readings at all an UNAVAILABLE message is published (below)
      }
    }
    // what the nearest airport measured, if it can be had: real fog beats a forecast that missed it
    let observed: Observation | undefined;
    const station = OBSERVATION_STATIONS[corridorId];
    if (station && deps.fetchText) {
      try { observed = parseMetarVisibility(await deps.fetchText(metarUrl(station)), now); } catch { /* the forecast alone is used */ }
    }
    const validAt = istIso(now).slice(0, 13) + ':00:00+05:30';
    const issuedAt = new Date(now).toISOString();
    const msg: FogMessage = readings.length === 0 && !observed
      // nothing could be read: say so, and replace the retained message, which is now older than this run
      ? { corridorId, status: 'UNAVAILABLE', visibilityM: null, forecastVisibilityM: null, armed: false, source: 'open-meteo', validAt, issuedAt }
      : {
        corridorId, status: 'OK',
        visibilityM: Math.min(...(observed ? [...readings, observed.visibilityM] : readings)),
        forecastVisibilityM: readings.length > 0 ? Math.min(...readings) : null,
        armed: isArmed(readings, new Date(now)) || (observed !== undefined && observed.visibilityM < VISIBILITY_LIMIT_M),   // observed fog arms it at any hour
        source: 'open-meteo', validAt, issuedAt, ...(observed ? { observed } : {}),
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
    fetchText: async (url) => (await fetch(url, { signal: AbortSignal.timeout(6_000) })).text(),
    putFog: async (item) => { await doc.send(new PutCommand({ TableName: process.env.TABLE_FOG_GATE ?? 'FogGate', Item: item })); },
    iot: new IotPublish(),
    now: () => Date.now(),
  });
};
