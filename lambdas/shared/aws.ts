import { DynamoDBClient } from '@aws-sdk/client-dynamodb';
import { EventBridgeClient, PutEventsCommand } from '@aws-sdk/client-eventbridge';
import { GeoRoutesClient, SnapToRoadsCommand } from '@aws-sdk/client-geo-routes';
import { IoTDataPlaneClient, PublishCommand } from '@aws-sdk/client-iot-data-plane';
import { SFNClient, StartExecutionCommand, ExecutionAlreadyExists } from '@aws-sdk/client-sfn';
import { BatchIsAuthorizedCommand, VerifiedPermissionsClient } from '@aws-sdk/client-verifiedpermissions';
import { DynamoDBDocumentClient } from '@aws-sdk/lib-dynamodb';
import { randomUUID } from 'crypto';
import type { CedarContext } from './decisions';
import type { Authorizer, AuthRequest, Deps, EventPublisher, IotPublisher, SnapClient, WorkflowStarter } from './ports';
import { LocalCedarAuthorizer } from './cedar-local';
import { DynamoRepo } from './repo';
import type { Fix } from './types';

const region = process.env.AWS_REGION ?? 'ap-south-1';

/** Run a call but give up after `ms`: a hung dependency must never delay or approve an alert. */
export async function withTimeout<T>(p: Promise<T>, ms: number, what: string): Promise<T> {
  let timer: NodeJS.Timeout | undefined;
  const timeout = new Promise<never>((_, rej) => { timer = setTimeout(() => rej(new Error(`${what} timed out after ${ms} ms`)), ms); });
  try {
    return await Promise.race([p, timeout]);
  } finally {
    if (timer) clearTimeout(timer);
  }
}

const typed = (ctx: CedarContext) =>
  Object.fromEntries(Object.entries(ctx).map(([k, v]) => [k, typeof v === 'boolean' ? { boolean: v } : typeof v === 'number' ? { long: v } : { string: String(v) }]));

export class AvpAuthorizer implements Authorizer {
  constructor(private client = new VerifiedPermissionsClient({ region }), private storeId = process.env.POLICY_STORE_ID ?? '') {}

  async batchIsAuthorized(requests: AuthRequest[], timeoutMs: number) {
    const out: Awaited<ReturnType<Authorizer['batchIsAuthorized']>> = [];
    for (let i = 0; i < requests.length; i += 30) {
      const chunk = requests.slice(i, i + 30);
      const resp = await withTimeout(
        this.client.send(new BatchIsAuthorizedCommand({
          policyStoreId: this.storeId,
          requests: chunk.map((r) => ({
            principal: { entityType: 'Kohra::Device', entityId: r.deviceId },
            action: { actionType: 'Kohra::Action', actionId: 'SendAlert' },
            resource: { entityType: 'Kohra::Incident', entityId: r.incidentId },
            context: { contextMap: typed(r.context) as never },
          })),
        })),
        timeoutMs,
        'Verified Permissions',
      );
      const results = resp.results ?? [];
      if (results.length !== chunk.length) throw new Error('Verified Permissions returned the wrong number of results');
      out.push(...results.map((r) => ({ decision: r.decision, determiningPolicies: r.determiningPolicies })));
    }
    return out;
  }
}

export class LocationSnapper implements SnapClient {
  constructor(private client = new GeoRoutesClient({ region })) {}

  async snap(trace: Fix[], mode: 'Car' | 'Truck', timeoutMs: number) {
    if (trace.length < 2) throw new Error('SnapToRoads needs at least two points');
    const resp = await withTimeout(
      this.client.send(new SnapToRoadsCommand({
        TracePoints: trace.map((f) => ({ Position: [f.lon, f.lat], Timestamp: new Date(f.ts).toISOString(), Speed: f.speedKmh, Heading: f.headingDeg ?? undefined })),
        SnapRadius: 50,
        TravelMode: mode,
      } as never)),
      timeoutMs,
      'SnapToRoads',
    );
    const last = resp.SnappedTracePoints?.[resp.SnappedTracePoints.length - 1];
    if (!last?.SnappedPosition) throw new Error('SnapToRoads found no match');
    return { lat: last.SnappedPosition[1], lon: last.SnappedPosition[0], confidencePct: Math.round((last.Confidence ?? 0) * 100) };
  }
}

export class SfnStarter implements WorkflowStarter {
  constructor(private client = new SFNClient({ region }), private arn = process.env.STATE_MACHINE_ARN ?? '') {}

  async start(incidentId: string) {
    try {
      const r = await this.client.send(new StartExecutionCommand({ stateMachineArn: this.arn, name: incidentId, input: JSON.stringify({ incidentId }) }));
      return r.executionArn;
    } catch (e) {
      if (e instanceof ExecutionAlreadyExists || (e as { name?: string }).name === 'ExecutionAlreadyExists') return undefined;
      throw e;
    }
  }
}

export class BusEvents implements EventPublisher {
  constructor(private client = new EventBridgeClient({ region }), private bus = process.env.EVENT_BUS ?? 'kohra') {}

  async put(detailType: string, detail: Record<string, unknown>) {
    await this.client.send(new PutEventsCommand({ Entries: [{ EventBusName: this.bus, Source: 'kohra.alert', DetailType: detailType, Detail: JSON.stringify(detail) }] }));
  }
}

export class IotPublish implements IotPublisher {
  constructor(private client = new IoTDataPlaneClient({ region, endpoint: process.env.IOT_ENDPOINT ? `https://${process.env.IOT_ENDPOINT}` : undefined })) {}

  async publish(topic: string, payload: object, opts: { qos?: 0 | 1; retain?: boolean } = {}) {
    await this.client.send(new PublishCommand({ topic, qos: opts.qos ?? 1, retain: opts.retain ?? false, payload: Buffer.from(JSON.stringify(payload)) }));
  }
}

let cached: Deps | undefined;
export function realDeps(): Deps {
  cached ??= {
    repo: new DynamoRepo(DynamoDBDocumentClient.from(new DynamoDBClient({ region }), { marshallOptions: { removeUndefinedValues: true } })),
    snap: new LocationSnapper(),
    workflow: new SfnStarter(),
    events: new BusEvents(),
    iot: new IotPublish(),
    // POLICY_ENGINE=local: the same Cedar policies, run by the open-source Cedar engine in the Lambda (see cedar-local.ts)
    authorizer: process.env.POLICY_ENGINE === 'local' ? new LocalCedarAuthorizer() : new AvpAuthorizer(),
    now: () => Date.now(),
    newId: () => randomUUID(),
    snapMode: process.env.SNAP_MODE === 'off' ? 'off' : 'required',
  };
  const iot = cached.iot;
  cached.dash = (d) => iot.publish('kohra/dash/decisions', d, { qos: 0 });
  return cached;
}
