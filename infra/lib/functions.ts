import * as path from 'path';
import { Duration, RemovalPolicy } from 'aws-cdk-lib';
import * as lambda from 'aws-cdk-lib/aws-lambda';
import * as logs from 'aws-cdk-lib/aws-logs';
import { Construct } from 'constructs';
import { Data } from './data';

const BACKEND_DIR = path.join(__dirname, '..', '..', 'backend');

/** The Lambda handlers. All of them ship the same package: the kohra decision code. */
export class Functions extends Construct {
  readonly onStop: lambda.Function;
  readonly incidentSteps: lambda.Function;
  readonly ack: lambda.Function;
  readonly fogRefresh: lambda.Function;
  readonly api: lambda.Function;
  readonly register: lambda.Function;

  constructor(scope: Construct, id: string, data: Data, shared: Record<string, string>) {
    super(scope, id);
    const code = lambda.Code.fromAsset(BACKEND_DIR, {
      exclude: ['tests', '**/__pycache__', '*.pyc', '.pytest_cache'],
    });
    const env = {
      ...shared,
      TABLE_DEVICES: data.devices.tableName,
      TABLE_INCIDENTS: data.incidents.tableName,
      TABLE_ALERTS: data.alerts.tableName,
      TABLE_REFUSALS: data.refusals.tableName,
      TABLE_FOGSTATE: data.fogState.tableName,
      TABLE_POSITIONS: data.positions.tableName,
    };
    const make = (name: string, handler: string, timeout = 15): lambda.Function =>
      new lambda.Function(this, name, {
        runtime: lambda.Runtime.PYTHON_3_12,
        code,
        handler,
        timeout: Duration.seconds(timeout),
        memorySize: 256,
        environment: env,
        logGroup: new logs.LogGroup(this, `${name}Logs`, {
          retention: logs.RetentionDays.ONE_MONTH,
          removalPolicy: RemovalPolicy.DESTROY,
        }),
      });

    this.onStop = make('OnStop', 'lambdas.on_stop.handler');
    this.incidentSteps = make('IncidentSteps', 'lambdas.incident_steps.handler', 30);
    this.ack = make('Ack', 'lambdas.ack.handler');
    this.fogRefresh = make('FogRefresh', 'lambdas.fog_refresh.handler', 30);
    this.api = make('Api', 'lambdas.api.handler');
    this.register = make('Register', 'lambdas.register.handler');

    // Each function gets only the table access it needs.
    data.incidents.grantReadWriteData(this.onStop);
    data.refusals.grantWriteData(this.onStop);
    data.fogState.grantReadData(this.onStop);

    data.incidents.grantReadWriteData(this.incidentSteps);
    data.alerts.grantReadWriteData(this.incidentSteps);
    data.refusals.grantWriteData(this.incidentSteps);
    data.fogState.grantReadData(this.incidentSteps);
    data.positions.grantReadData(this.incidentSteps);

    data.alerts.grantReadWriteData(this.ack);
    data.fogState.grantReadWriteData(this.fogRefresh);

    for (const t of [data.incidents, data.alerts, data.refusals, data.fogState]) {
      t.grantReadData(this.api);
    }
    data.devices.grantWriteData(this.register);

  }
}
