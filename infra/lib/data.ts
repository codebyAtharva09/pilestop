import { RemovalPolicy } from 'aws-cdk-lib';
import * as ddb from 'aws-cdk-lib/aws-dynamodb';
import { Construct } from 'constructs';

/**
 * The six DynamoDB tables (plan section 11). On-demand billing; everything is
 * removable because this is a hackathon stack. Positions, Incidents, Alerts and
 * Refusals expire by TTL, so we keep personal location data only as long as needed.
 */
export class Data extends Construct {
  readonly devices: ddb.Table;
  readonly incidents: ddb.Table;
  readonly alerts: ddb.Table;
  readonly refusals: ddb.Table;
  readonly fogState: ddb.Table;
  readonly positions: ddb.Table;

  constructor(scope: Construct, id: string) {
    super(scope, id);
    const base = {
      billingMode: ddb.BillingMode.PAY_PER_REQUEST,
      removalPolicy: RemovalPolicy.DESTROY,
      timeToLiveAttribute: 'expires_at',
    };

    // Anonymous device id, consent time, vehicle type, app version.
    this.devices = new ddb.Table(this, 'Devices', {
      ...base,
      partitionKey: { name: 'device_id', type: ddb.AttributeType.STRING },
    });

    // One row per incident. The road index finds the open incident on a carriageway.
    this.incidents = new ddb.Table(this, 'Incidents', {
      ...base,
      partitionKey: { name: 'incident_id', type: ddb.AttributeType.STRING },
    });
    this.incidents.addGlobalSecondaryIndex({
      indexName: 'road_id-index',
      partitionKey: { name: 'road_id', type: ddb.AttributeType.STRING },
      sortKey: { name: 'opened_at', type: ddb.AttributeType.NUMBER },
    });

    // One row per (incident, device): the conditional write is what makes "one alert
    // per vehicle per incident" true even if two Lambdas race.
    this.alerts = new ddb.Table(this, 'Alerts', {
      ...base,
      partitionKey: { name: 'incident_id', type: ddb.AttributeType.STRING },
      sortKey: { name: 'device_id', type: ddb.AttributeType.STRING },
    });

    // Every refusal with its reason.
    this.refusals = new ddb.Table(this, 'Refusals', {
      ...base,
      partitionKey: { name: 'event_id', type: ddb.AttributeType.STRING },
    });

    this.fogState = new ddb.Table(this, 'FogState', {
      ...base,
      partitionKey: { name: 'segment_id', type: ddb.AttributeType.STRING },
    });

    // Latest position per device, keyed by geohash cell so "who is behind this stop"
    // is a few cheap Query calls. Rows live about two minutes (TTL).
    this.positions = new ddb.Table(this, 'Positions', {
      ...base,
      partitionKey: { name: 'cell', type: ddb.AttributeType.STRING },
      sortKey: { name: 'device_id', type: ddb.AttributeType.STRING },
    });
  }
}
