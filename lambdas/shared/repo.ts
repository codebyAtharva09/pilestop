import { ConditionalCheckFailedException } from '@aws-sdk/client-dynamodb';
import { DynamoDBDocumentClient, GetCommand, PutCommand, QueryCommand, UpdateCommand } from '@aws-sdk/lib-dynamodb';
import type { AlertSent, Decision, Incident, Level, Position } from './types';

/** Everything the Lambdas need from DynamoDB. A DynamoRepo for AWS, a MemoryRepo in the tests. */
export interface Repo {
  getIncident(incidentId: string): Promise<Incident | undefined>;
  /** Conditional create. False if an incident with this id exists (a concurrent stop got there first). */
  createIncident(inc: Incident): Promise<boolean>;
  /** Optimistic update: succeeds only if the stored version equals `inc.version - 1`. */
  updateIncident(inc: Incident): Promise<boolean>;
  /** OPEN incidents on a corridor+direction created at or after `sinceMs` (GSI1). */
  openIncidents(corridorDir: string, sinceMs: number): Promise<Incident[]>;
  putDecision(d: Decision): Promise<void>;
  /** Write once per (incident, device). With `upgradeFrom`, allow replacing a row of that level (POSSIBLE -> CONFIRMED). */
  putAlertSent(a: AlertSent, upgradeFrom?: Level): Promise<boolean>;
  getAlertSent(incidentId: string, deviceId: string): Promise<AlertSent | undefined>;
  /**
   * Take the retry lease on a PENDING alert row (same alertId, fewer than `maxAttempts` tries so far, no live lease).
   * False if another worker holds the lease, the alert was already delivered, was replaced by an upgrade, or ran out of tries.
   */
  claimAlertRetry(incidentId: string, deviceId: string, alertId: string, now: number, leaseMs: number, maxAttempts: number): Promise<boolean>;
  /** Record a successful publish. Only changes the row if it still holds this alertId. */
  markAlertSent(incidentId: string, deviceId: string, alertId: string): Promise<void>;
  /** Latest position of every device in these geohash cells with ts >= sinceTs (GSI1). */
  positionsInCells(cells: string[], sinceTs: number): Promise<Position[]>;
  latestPosition(deviceId: string): Promise<Position | undefined>;
}

export type Tables = { positions: string; incidents: string; alertsSent: string; decisions: string };

export const tablesFromEnv = (): Tables => ({
  positions: process.env.TABLE_POSITIONS ?? 'Positions',
  incidents: process.env.TABLE_INCIDENTS ?? 'Incidents',
  alertsSent: process.env.TABLE_ALERTS_SENT ?? 'AlertsSent',
  decisions: process.env.TABLE_DECISIONS ?? 'Decisions',
});

const isConditionFailure = (e: unknown) =>
  e instanceof ConditionalCheckFailedException || (e as { name?: string })?.name === 'ConditionalCheckFailedException';

export class DynamoRepo implements Repo {
  constructor(private doc: DynamoDBDocumentClient, private t: Tables = tablesFromEnv()) {}

  async getIncident(incidentId: string) {
    const r = await this.doc.send(new GetCommand({ TableName: this.t.incidents, Key: { incidentId }, ConsistentRead: true }));
    return r.Item as Incident | undefined;
  }

  async createIncident(inc: Incident) {
    try {
      await this.doc.send(new PutCommand({ TableName: this.t.incidents, Item: inc, ConditionExpression: 'attribute_not_exists(incidentId)' }));
      return true;
    } catch (e) {
      if (isConditionFailure(e)) return false;
      throw e;
    }
  }

  async updateIncident(inc: Incident) {
    try {
      await this.doc.send(new PutCommand({
        TableName: this.t.incidents, Item: inc,
        ConditionExpression: '#v = :prev', ExpressionAttributeNames: { '#v': 'version' }, ExpressionAttributeValues: { ':prev': inc.version - 1 },
      }));
      return true;
    } catch (e) {
      if (isConditionFailure(e)) return false;
      throw e;
    }
  }

  async openIncidents(corridorDir: string, sinceMs: number) {
    const r = await this.doc.send(new QueryCommand({
      TableName: this.t.incidents, IndexName: 'GSI1',
      KeyConditionExpression: 'corridorDir = :c AND createdAt >= :s', FilterExpression: '#st = :open',
      ExpressionAttributeNames: { '#st': 'status' }, ExpressionAttributeValues: { ':c': corridorDir, ':s': sinceMs, ':open': 'OPEN' },
    }));
    return (r.Items ?? []) as Incident[];
  }

  async putDecision(d: Decision) {
    await this.doc.send(new PutCommand({ TableName: this.t.decisions, Item: d }));
  }

  async putAlertSent(a: AlertSent, upgradeFrom?: Level) {
    try {
      await this.doc.send(new PutCommand({
        TableName: this.t.alertsSent, Item: a,
        ...(upgradeFrom
          ? { ConditionExpression: '#l = :from', ExpressionAttributeNames: { '#l': 'level' }, ExpressionAttributeValues: { ':from': upgradeFrom } }
          : { ConditionExpression: 'attribute_not_exists(deviceId)' }),
      }));
      return true;
    } catch (e) {
      if (isConditionFailure(e)) return false;
      throw e;
    }
  }

  async claimAlertRetry(incidentId: string, deviceId: string, alertId: string, now: number, leaseMs: number, maxAttempts: number) {
    try {
      await this.doc.send(new UpdateCommand({
        TableName: this.t.alertsSent, Key: { incidentId, deviceId },
        UpdateExpression: 'SET leaseUntil = :until, attempts = if_not_exists(attempts, :zero) + :one',
        ConditionExpression: 'alertId = :a AND #s = :pending AND (attribute_not_exists(leaseUntil) OR leaseUntil < :now) AND (attribute_not_exists(attempts) OR attempts < :max)',
        ExpressionAttributeNames: { '#s': 'status' },
        ExpressionAttributeValues: { ':a': alertId, ':pending': 'PENDING', ':now': now, ':until': now + leaseMs, ':zero': 0, ':one': 1, ':max': maxAttempts },
      }));
      return true;
    } catch (e) {
      if (isConditionFailure(e)) return false;
      throw e;
    }
  }

  async markAlertSent(incidentId: string, deviceId: string, alertId: string) {
    try {
      await this.doc.send(new UpdateCommand({
        TableName: this.t.alertsSent, Key: { incidentId, deviceId },
        UpdateExpression: 'SET #s = :sent REMOVE leaseUntil',
        ConditionExpression: 'alertId = :a',
        ExpressionAttributeNames: { '#s': 'status' }, ExpressionAttributeValues: { ':sent': 'SENT', ':a': alertId },
      }));
    } catch (e) {
      if (!isConditionFailure(e)) throw e;   // the row was replaced by an upgrade: nothing to mark
    }
  }

  async getAlertSent(incidentId: string, deviceId: string) {
    const r = await this.doc.send(new GetCommand({ TableName: this.t.alertsSent, Key: { incidentId, deviceId }, ConsistentRead: true }));
    return r.Item as AlertSent | undefined;
  }

  async positionsInCells(cells: string[], sinceTs: number) {
    const out: Position[] = [];
    for (const cell of cells) {
      const r = await this.doc.send(new QueryCommand({
        TableName: this.t.positions, IndexName: 'GSI1',
        KeyConditionExpression: 'geohash5 = :g AND ts >= :t', ExpressionAttributeValues: { ':g': cell, ':t': sinceTs },
      }));
      out.push(...((r.Items ?? []) as Position[]));
    }
    return out;
  }

  async latestPosition(deviceId: string) {
    const r = await this.doc.send(new GetCommand({ TableName: this.t.positions, Key: { deviceId } }));
    return r.Item as Position | undefined;
  }
}
