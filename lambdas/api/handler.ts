import { DynamoDBClient, ScanCommand, type ScanCommandInput } from '@aws-sdk/client-dynamodb';
import { unmarshall } from '@aws-sdk/util-dynamodb';
import { publicDecision, publicIncident } from '../shared/public';
import type { Decision, Incident } from '../shared/types';

export type FogRow = { corridorId: string; status?: 'OK' | 'UNAVAILABLE'; visibilityM: number | null; forecastVisibilityM?: number | null; armed: boolean; validAt: string; issuedAt?: string };
export type ApiDeps = {
  decisionsSince(ms: number): Promise<Decision[]>;
  incidentsSince(ms: number): Promise<Incident[]>;
  fogRows(): Promise<FogRow[]>;
  now(): number;
};
type ApiEvent = { rawPath?: string; requestContext?: { http?: { method?: string } } };

const HOUR_MS = 3_600_000;
const SHOWN = 50;
const reply = (statusCode: number, body: unknown) => ({
  statusCode, headers: { 'content-type': 'application/json', 'cache-control': 'no-store' }, body: JSON.stringify(body),
});

/**
 * A public, read-only view of the backend for anyone with the link: the fog forecast, the latest decisions and the
 * open incidents. It is meant for a reviewer, so it carries no coordinates, no names and only a short anonymous
 * label for each phone. Throttled at the gateway.
 */
export async function handleApi(ev: ApiEvent, deps: ApiDeps) {
  if ((ev.requestContext?.http?.method ?? 'GET') !== 'GET') return reply(405, { error: 'only GET' });
  const since = deps.now() - HOUR_MS;
  try {
    switch (ev.rawPath) {
      case '/status': {
        const [fog, decisions, incidents] = await Promise.all([deps.fogRows(), deps.decisionsSince(since), deps.incidentsSince(since)]);
        const allowed = decisions.filter((d) => d.decision === 'ALLOW').length;
        return reply(200, {
          service: 'kohra-alert', fog,
          lastHour: { decisions: decisions.length, allowed, denied: decisions.length - allowed, incidents: incidents.length },
          note: 'Fog forecast is model output (Open-Meteo), not an observation. Replayed drives are labelled replay.',
        });
      }
      case '/decisions': {
        const rows = (await deps.decisionsSince(since)).map(publicDecision).sort((a, b) => b.ts - a.ts).slice(0, SHOWN);
        return reply(200, { decisions: rows });
      }
      case '/incidents': {
        const rows = (await deps.incidentsSince(since)).map(publicIncident).sort((a, b) => b.ts - a.ts).slice(0, SHOWN);
        return reply(200, { incidents: rows });
      }
      default:
        return reply(404, { error: 'try /status, /decisions or /incidents' });
    }
  } catch {
    return reply(503, { error: 'temporarily unavailable' });         // never echo what failed
  }
}

async function scanAll<T>(input: ScanCommandInput): Promise<T[]> {
  const client = new DynamoDBClient({ region: process.env.AWS_REGION });
  const out: T[] = [];
  let key: ScanCommandInput['ExclusiveStartKey'];
  do {
    const r = await client.send(new ScanCommand({ ...input, ExclusiveStartKey: key }));
    out.push(...(r.Items ?? []).map((i) => unmarshall(i) as T));
    key = r.LastEvaluatedKey;
  } while (key);
  return out;
}

export const realApiDeps = (): ApiDeps => ({
  decisionsSince: (ms) => scanAll<Decision>({
    TableName: process.env.TABLE_DECISIONS, FilterExpression: 'tsDevice >= :f', ExpressionAttributeValues: { ':f': { S: String(ms) } },
  }),
  incidentsSince: (ms) => scanAll<Incident>({
    TableName: process.env.TABLE_INCIDENTS, FilterExpression: 'createdAt >= :f', ExpressionAttributeValues: { ':f': { N: String(ms) } },
  }),
  fogRows: () => scanAll<FogRow>({ TableName: process.env.TABLE_FOG_GATE }),
  now: () => Date.now(),
});

export const handler = (ev: ApiEvent) => handleApi(ev, realApiDeps());
