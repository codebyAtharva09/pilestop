import { RemovalPolicy } from 'aws-cdk-lib';
import * as ddb from 'aws-cdk-lib/aws-dynamodb';
import { Construct } from 'constructs';

const S = ddb.AttributeType.STRING;
const N = ddb.AttributeType.NUMBER;

/**
 * The six DynamoDB tables (TRD 5), on-demand. Positions expire after 5 minutes; Incidents, AlertsSent and
 * Decisions after 7 days (all through the `expiresAt` attribute, epoch seconds); Trials are kept until submission.
 */
export class Data extends Construct {
  readonly positions: ddb.Table;
  readonly incidents: ddb.Table;
  readonly alertsSent: ddb.Table;
  readonly decisions: ddb.Table;
  readonly trials: ddb.Table;
  readonly fogGate: ddb.Table;

  constructor(scope: Construct, id: string) {
    super(scope, id);
    const base = { billingMode: ddb.BillingMode.PAY_PER_REQUEST, removalPolicy: RemovalPolicy.DESTROY };
    const ttl = { ...base, timeToLiveAttribute: 'expiresAt' };

    // Latest position per device; GSI1 finds the phones in a geohash cell (a Query, never a Scan).
    this.positions = new ddb.Table(this, 'Positions', { ...ttl, partitionKey: { name: 'deviceId', type: S } });
    this.positions.addGlobalSecondaryIndex({
      indexName: 'GSI1',
      partitionKey: { name: 'geohash5', type: S },
      sortKey: { name: 'ts', type: N },
    });

    // One row per incident; GSI1 finds the open incident on a corridor and direction. `version` guards updates.
    this.incidents = new ddb.Table(this, 'Incidents', { ...ttl, partitionKey: { name: 'incidentId', type: S } });
    this.incidents.addGlobalSecondaryIndex({
      indexName: 'GSI1',
      partitionKey: { name: 'corridorDir', type: S },
      sortKey: { name: 'createdAt', type: N },
    });

    // One row per (incident, device): the conditional write is what makes "one alert per vehicle" true.
    this.alertsSent = new ddb.Table(this, 'AlertsSent', {
      ...ttl,
      partitionKey: { name: 'incidentId', type: S },
      sortKey: { name: 'deviceId', type: S },
    });

    // Every ALLOW and DENY with the policies that decided it and the full Cedar context.
    this.decisions = new ddb.Table(this, 'Decisions', {
      ...ttl,
      partitionKey: { name: 'incidentId', type: S },
      sortKey: { name: 'tsDevice', type: S },
    });

    // One row per acknowledged alert: t0 to t4, clock offset, network.
    this.trials = new ddb.Table(this, 'Trials', {
      ...base,
      partitionKey: { name: 'trialId', type: S },
      sortKey: { name: 'alertId', type: S },
    });

    this.fogGate = new ddb.Table(this, 'FogGate', { ...base, partitionKey: { name: 'corridorId', type: S } });
  }
}
