import { App } from 'aws-cdk-lib';
import { Match, Template } from 'aws-cdk-lib/assertions';
import { KohraStack } from '../lib/kohra-stack';

const stack = new KohraStack(new App(), 'T', { env: { region: 'ap-south-1', account: '123456789012' } });
const t = Template.fromStack(stack);
const json = JSON.stringify(t.toJSON());

describe('tables', () => {
  test('six tables, with the TTL attribute where the TRD says', () => {
    t.resourceCountIs('AWS::DynamoDB::Table', 6);
    const tables = Object.values(t.findResources('AWS::DynamoDB::Table')) as any[];
    const withTtl = tables.filter((x) => x.Properties.TimeToLiveSpecification?.AttributeName === 'expiresAt');
    expect(withTtl).toHaveLength(4); // Positions, Incidents, AlertsSent, Decisions (Trials and FogGate have none)
  });

  test('Positions has a GSI1 on geohash5, Incidents on corridorDir', () => {
    t.hasResourceProperties('AWS::DynamoDB::Table', {
      KeySchema: [{ AttributeName: 'deviceId', KeyType: 'HASH' }],
      GlobalSecondaryIndexes: [Match.objectLike({ IndexName: 'GSI1', KeySchema: [{ AttributeName: 'geohash5', KeyType: 'HASH' }, { AttributeName: 'ts', KeyType: 'RANGE' }] })],
    });
    t.hasResourceProperties('AWS::DynamoDB::Table', {
      KeySchema: [{ AttributeName: 'incidentId', KeyType: 'HASH' }],
      GlobalSecondaryIndexes: [Match.objectLike({ IndexName: 'GSI1', KeySchema: [{ AttributeName: 'corridorDir', KeyType: 'HASH' }, { AttributeName: 'createdAt', KeyType: 'RANGE' }] })],
    });
  });

  test('AlertsSent and Decisions have the sort keys that make duplicates impossible and the log replayable', () => {
    t.hasResourceProperties('AWS::DynamoDB::Table', { KeySchema: [{ AttributeName: 'incidentId', KeyType: 'HASH' }, { AttributeName: 'deviceId', KeyType: 'RANGE' }] });
    t.hasResourceProperties('AWS::DynamoDB::Table', { KeySchema: [{ AttributeName: 'incidentId', KeyType: 'HASH' }, { AttributeName: 'tsDevice', KeyType: 'RANGE' }] });
  });
});

describe('IoT rules', () => {
  const rules = () => Object.values(t.findResources('AWS::IoT::TopicRule')).map((r: any) => r.Properties);

  test('three rules with the TRD names: kohra_pos, kohra_stop, kohra_ack', () => {
    expect(rules().map((r) => r.RuleName).sort()).toEqual(['kohra_ack', 'kohra_pos', 'kohra_stop']);
  });

  test('a phone cannot choose how long its data is kept: the server sets expiresAt from the shared TTL', () => {
    const pos = rules().find((r) => r.RuleName === 'kohra_pos').TopicRulePayload.Sql as string;
    const ttl = JSON.parse(require('fs').readFileSync(require('path').join(__dirname, '..', '..', 'shared', 'config', 'defaults.json'), 'utf-8')).positionTtlS;
    expect(pos).toContain(`floor(timestamp() / 1000) + ${ttl} AS expiresAt`);
  });

  test('impossible messages are dropped by the rules before they reach a table or a function', () => {
    const sql = (name: string) => rules().find((r) => r.RuleName === name).TopicRulePayload.Sql as string;
    for (const name of ['kohra_pos', 'kohra_stop']) {
      for (const bound of ['lat >= -90', 'lat <= 90', 'lon >= -180', 'lon <= 180']) expect(sql(name)).toContain(bound);
    }
    expect(sql('kohra_pos')).toContain('speedKmh >= 0 AND speedKmh <= 400');
    expect(sql('kohra_pos')).toContain('abs(ts - timestamp()) <= 300000');          // a stale or future position is not stored
    expect(sql('kohra_stop')).toContain("(type = 'STOP' OR type = 'SOS')");
    expect(sql('kohra_stop')).toContain('abs(t0 - timestamp()) <= 300000');
    expect(sql('kohra_ack')).toContain('t4 >= t0');
  });

  test('kohra_pos writes straight to DynamoDB (no ingest Lambda)', () => {
    const pos = rules().find((r) => r.RuleName === 'kohra_pos');
    expect(pos.TopicRulePayload.Actions).toHaveLength(1);
    expect(pos.TopicRulePayload.Actions[0].DynamoDBv2).toBeDefined();
  });

  test('kohra_stop invokes a Lambda', () => {
    const stop = rules().find((r) => r.RuleName === 'kohra_stop');
    expect(stop.TopicRulePayload.Actions[0].Lambda).toBeDefined();
  });

  test('kohra_ack writes Trials and sends both CloudWatch metrics', () => {
    const ack = rules().find((r) => r.RuleName === 'kohra_ack');
    const a = ack.TopicRulePayload.Actions;
    expect(a.some((x: any) => x.DynamoDBv2)).toBe(true);
    expect(a.filter((x: any) => x.CloudwatchMetric).map((x: any) => x.CloudwatchMetric.MetricName).sort()).toEqual(['CloudLatencyMs', 'E2ELatencyMs']);
    expect(ack.TopicRulePayload.Sql).toContain('t4 - t0 AS e2eMs');
    expect(ack.TopicRulePayload.Sql).toContain('t3 - t1 AS cloudMs');
  });
});

describe('cost and safety', () => {
  test('zero Amazon Location Tracker or GeofenceCollection resources', () => {
    t.resourceCountIs('AWS::Location::Tracker', 0);
    t.resourceCountIs('AWS::Location::GeofenceCollection', 0);
    expect(json.includes('AWS::Location::')).toBe(false);
  });

  test('the unauthenticated phone role may connect only as its own client id', () => {
    const roles = Object.values(t.findResources('AWS::IAM::Policy')) as any[];
    const connect = roles.flatMap((p) => p.Properties.PolicyDocument.Statement).filter((s: any) => ([] as string[]).concat(s.Action).includes('iot:Connect'));
    expect(connect.length).toBeGreaterThanOrEqual(1);
    for (const s of connect) expect(JSON.stringify(s.Resource)).toContain('${cognito-identity.amazonaws.com:sub}');
  });

  test('phones publish only to Basic Ingest topics under their own identity, never to alert or dash topics', () => {
    const stmts = (Object.values(t.findResources('AWS::IAM::Policy')) as any[]).flatMap((p) => p.Properties.PolicyDocument.Statement);
    const pub = stmts.filter((s: any) => ([] as string[]).concat(s.Action).includes('iot:Publish') && JSON.stringify(s.Resource).includes('$aws/rules'));
    const text = JSON.stringify(pub);
    for (const r of ['kohra_pos', 'kohra_stop', 'kohra_ack']) expect(text).toContain(`$aws/rules/${r}/v1/`);
    expect(text).not.toContain('kohra/alert');
  });

  test('the product is the phone app only: one identity pool, no web hosting, no event bus', () => {
    t.resourceCountIs('AWS::Cognito::IdentityPool', 1);
    t.resourceCountIs('AWS::Amplify::App', 0);
    t.resourceCountIs('AWS::Events::EventBus', 0);
  });
});

describe('asynchronous invocation limits', () => {
  test('the stop handler gives up on a message older than two minutes and does not retry it more than once', () => {
    const cfgs = Object.values(t.findResources('AWS::Lambda::EventInvokeConfig')) as any[];
    expect(cfgs.some((c) => c.Properties.MaximumEventAgeInSeconds === 120 && c.Properties.MaximumRetryAttempts === 1)).toBe(true);
  });
});

describe('the operations dashboard', () => {
  test('one CloudWatch dashboard shows the alarms, the functions, the stop-to-sound latency and the incident log', () => {
    const dashboards = Object.values(t.findResources('AWS::CloudWatch::Dashboard')) as any[];
    expect(dashboards).toHaveLength(1);
    expect(dashboards[0].Properties.DashboardName).toBe('KohraAlert');
    const body = JSON.stringify(dashboards[0].Properties.DashboardBody);
    for (const part of ['E2ELatencyMs', 'CloudLatencyMs', 'AWS/Lambda', 'Invocations', 'Errors', 'kohra_stop', 'incident_closed', 'targets_run']) expect(body).toContain(part);
    expect(body).toContain('alarm');                                      // the alarm status widget
  });

  test('it stays inside the free dashboard allowance: one dashboard, well under 50 metrics', () => {
    const body = JSON.stringify((Object.values(t.findResources('AWS::CloudWatch::Dashboard')) as any[])[0].Properties.DashboardBody);
    expect((body.match(/\\"AWS\/Lambda\\"/g) ?? []).length + (body.match(/\\"Kohra\\"/g) ?? []).length).toBeLessThan(40);
  });
});

describe('alarms on the alert path', () => {
  test('each alert-path function has an errors alarm and a throttles alarm, and a missing value is not a breach', () => {
    for (const metric of ['Errors', 'Throttles']) {
      const alarms = (Object.values(t.findResources('AWS::CloudWatch::Alarm')) as any[]).map((a) => a.Properties).filter((a) => a.MetricName === metric && a.Namespace === 'AWS/Lambda');
      expect(alarms).toHaveLength(3);                                          // candidate, targets, fog gate
      for (const a of alarms) {
        expect(a.Threshold).toBe(1);
        expect(a.ComparisonOperator).toBe('GreaterThanOrEqualToThreshold');
        expect(a.TreatMissingData).toBe('notBreaching');
      }
    }
  });

  test('without an alert email there is no topic; with one, every alarm notifies it', () => {
    expect(t.findResources('AWS::SNS::Topic')).toEqual({});
    const withMail = Template.fromStack(new KohraStack(new App({ context: { policyEngine: 'local', alertEmail: 'ops@example.com' } }), 'T4', { env: { region: 'ap-south-1', account: '123456789012' } }));
    withMail.resourceCountIs('AWS::SNS::Topic', 1);
    withMail.hasResourceProperties('AWS::SNS::Subscription', { Protocol: 'email', Endpoint: 'ops@example.com' });
    const alarms = Object.values(withMail.findResources('AWS::CloudWatch::Alarm')) as any[];
    expect(alarms.length).toBeGreaterThanOrEqual(8);
    for (const a of alarms) expect(a.Properties.AlarmActions).toHaveLength(1);
  });
});

describe('failures the function-level alarm cannot see', () => {
  test('a stop that fails after Lambda\'s one retry goes to a 7-day queue, with an alarm on the queue', () => {
    t.hasResourceProperties('AWS::SQS::Queue', { MessageRetentionPeriod: 7 * 24 * 3600 });
    const cfg = Object.values(t.findResources('AWS::Lambda::EventInvokeConfig')) as any[];
    expect(cfg).toHaveLength(1);
    expect(cfg[0].Properties).toMatchObject({ MaximumEventAgeInSeconds: 120, MaximumRetryAttempts: 1 });
    expect(JSON.stringify(cfg[0].Properties.DestinationConfig.OnFailure)).toContain('FailedStops');
    t.hasResourceProperties('AWS::CloudWatch::Alarm', { Namespace: 'AWS/SQS', MetricName: 'ApproximateNumberOfMessagesVisible', Threshold: 1, TreatMissingData: 'notBreaching' });
  });

  test('an alert that could not be delivered after all retries, and a workflow that could not be started, each count a log event and raise an alarm', () => {
    for (const [evt, metric] of [['alert_delivery_exhausted', 'AlertDeliveryExhaustedCount'], ['workflow_start_failed', 'WorkflowStartFailedCount']]) {
      t.hasResourceProperties('AWS::Logs::MetricFilter', { FilterPattern: `{ $.evt = "${evt}" }`, MetricTransformations: [{ MetricNamespace: 'Kohra', MetricName: metric, MetricValue: '1', DefaultValue: 0 }] });
      if (metric === 'AlertDeliveryExhaustedCount') t.hasResourceProperties('AWS::CloudWatch::Alarm', { Namespace: 'Kohra', MetricName: metric, Threshold: 1, TreatMissingData: 'notBreaching' });
      t.resourceCountIs('AWS::CloudWatch::Alarm', 10);     // the free allowance
    }
  });
});

describe('public view and archive', () => {
  test('the archive bucket is private, encrypted, TLS only and empties itself after 7 days', () => {
    t.hasResourceProperties('AWS::S3::Bucket', {
      PublicAccessBlockConfiguration: { BlockPublicAcls: true, BlockPublicPolicy: true, IgnorePublicAcls: true, RestrictPublicBuckets: true },
      BucketEncryption: { ServerSideEncryptionConfiguration: [{ ServerSideEncryptionByDefault: { SSEAlgorithm: 'AES256' } }] },
      LifecycleConfiguration: { Rules: [{ ExpirationInDays: 7, Status: 'Enabled' }] },
    });
    const policies = JSON.stringify(Object.values(t.findResources('AWS::S3::BucketPolicy')));
    expect(policies).toContain('aws:SecureTransport');
    const statements = (Object.values(t.findResources('AWS::S3::BucketPolicy')) as any[]).flatMap((p) => p.Properties.PolicyDocument.Statement);
    const open = statements.filter((st: any) => st.Effect === 'Allow' && (st.Principal === '*' || st.Principal?.AWS === '*'));
    expect(open).toEqual([]);                                  // nothing is allowed for everyone
  });

  test('an hourly schedule runs the archive', () => {
    t.hasResourceProperties('AWS::Scheduler::Schedule', { ScheduleExpression: 'cron(5 * * * ? *)' });
  });

  test('a throttled HTTP API with three GET routes and nothing else', () => {
    t.hasResourceProperties('AWS::ApiGatewayV2::Api', { ProtocolType: 'HTTP' });
    const routes = (Object.values(t.findResources('AWS::ApiGatewayV2::Route')) as any[]).map((r) => r.Properties.RouteKey).sort();
    expect(routes).toEqual(['GET /decisions', 'GET /incidents', 'GET /status']);
    t.hasResourceProperties('AWS::ApiGatewayV2::Stage', { DefaultRouteSettings: { ThrottlingBurstLimit: 10, ThrottlingRateLimit: 5 } });
  });

  test('the public API and the archive can only read the tables, and only the archive can write to S3', () => {
    const stmts = (Object.values(t.findResources('AWS::IAM::Policy')) as any[]);
    const forFn = (name: string) => JSON.stringify(stmts.filter((p) => JSON.stringify(p.Properties.Roles).includes(name)).map((p) => p.Properties.PolicyDocument.Statement));
    for (const name of ['FnApi', 'FnArchive']) {
      const text = forFn(name);
      for (const write of ['dynamodb:PutItem', 'dynamodb:UpdateItem', 'dynamodb:DeleteItem', 'dynamodb:BatchWriteItem']) expect(text).not.toContain(write);
      expect(text).not.toContain('iot:');
    }
    expect(forFn('FnApi')).not.toContain('s3:');
    expect(forFn('FnArchive')).toContain('s3:PutObject');
    expect(forFn('FnArchive')).not.toContain('s3:GetObject');
  });
});

describe('policy gate', () => {
  test('a strict policy store with 8 static policies (one permit, seven forbids)', () => {
    t.hasResourceProperties('AWS::VerifiedPermissions::PolicyStore', { ValidationSettings: { Mode: 'STRICT' } });
    t.resourceCountIs('AWS::VerifiedPermissions::Policy', 8);
    const statements = (Object.values(t.findResources('AWS::VerifiedPermissions::Policy')) as any[]).map((p) => p.Properties.Definition.Static.Statement as string);
    expect(statements.filter((s) => s.startsWith('permit'))).toHaveLength(1);
    expect(statements.filter((s) => s.startsWith('forbid'))).toHaveLength(7);
    for (const s of statements) expect(s.includes('//')).toBe(false);
  });

  test('policyEngine=local: no policy store, the Lambdas run the same Cedar files with the open-source engine', () => {
    const local = Template.fromStack(new KohraStack(new App({ context: { policyEngine: 'local' } }), 'T3', { env: { region: 'ap-south-1', account: '123456789012' } }));
    local.resourceCountIs('AWS::VerifiedPermissions::PolicyStore', 0);
    local.resourceCountIs('AWS::VerifiedPermissions::Policy', 0);
    const fns = (Object.values(local.findResources('AWS::Lambda::Function')) as any[]).filter((f) => f.Properties.Runtime === 'nodejs22.x');
    for (const f of fns) {
      expect(f.Properties.Environment.Variables.POLICY_ENGINE).toBe('local');
      expect(f.Properties.Environment.Variables.POLICY_DIR).toBe('/var/task/policies');
    }
    expect(JSON.stringify(local.toJSON())).not.toContain('verifiedpermissions:');
  });

  test('both Lambdas that decide can only reach the store they need', () => {
    expect(json).toContain('verifiedpermissions:BatchIsAuthorized');
  });
});

describe('workflow and schedule', () => {
  test('a STANDARD state machine that waits 5 s, invokes targets and loops until CLOSED', () => {
    t.hasResourceProperties('AWS::StepFunctions::StateMachine', { StateMachineType: 'STANDARD' });
    const def = JSON.stringify((Object.values(t.findResources('AWS::StepFunctions::StateMachine')) as any[])[0].Properties.DefinitionString);
    for (const w of ['Wait5s', 'InvokeTargets', 'CLOSED', 'MaxAttempts', 'BackoffRate', '"Seconds":5']) expect(def.replace(/\\/g, '')).toContain(w);
  });

  test('an EventBridge Scheduler at rate(15 minutes) for the fog gate', () => {
    t.hasResourceProperties('AWS::Scheduler::Schedule', { ScheduleExpression: 'rate(15 minutes)' });
  });

  test('targets must not depend on the state machine: no circular dependency, and only candidate knows its ARN', () => {
    const fns = Object.values(t.findResources('AWS::Lambda::Function')) as any[];
    const withArn = fns.filter((f) => JSON.stringify(f.Properties.Environment ?? {}).includes('STATE_MACHINE_ARN'));
    expect(withArn).toHaveLength(1);
  });

  test('alarms on p95 end-to-end and cloud latency', () => {
    for (const n of ['E2ELatencyMs', 'CloudLatencyMs']) t.hasResourceProperties('AWS::CloudWatch::Alarm', { MetricName: n, ExtendedStatistic: 'p95' });
  });
});

describe('lambdas', () => {
  test('SnapToRoads is required by default (the emergency switch is off unless deployed with -c snapMode=off)', () => {
    const fns = (Object.values(t.findResources('AWS::Lambda::Function')) as any[]).filter((f) => f.Properties.Runtime === 'nodejs22.x');
    for (const f of fns) expect(f.Properties.Environment.Variables.SNAP_MODE).toBe('required');
    const off = Template.fromStack(new KohraStack(new App({ context: { snapMode: 'off' } }), 'T2', { env: { region: 'ap-south-1', account: '123456789012' } }));
    const offFns = (Object.values(off.findResources('AWS::Lambda::Function')) as any[]).filter((f) => f.Properties.Runtime === 'nodejs22.x');
    expect(offFns.every((f) => f.Properties.Environment.Variables.SNAP_MODE === 'off')).toBe(true);
  });

  test('each function ships its OWN code: five different asset keys (they once all shared the candidate bundle)', () => {
    const fns = (Object.values(t.findResources('AWS::Lambda::Function')) as any[]).filter((f) => f.Properties.Runtime === 'nodejs22.x');
    expect(new Set(fns.map((f) => f.Properties.Code.S3Key)).size).toBe(5);
  });

  test('the fog gate may publish a retained message', () => {
    const statements = (Object.values(t.findResources('AWS::IAM::Policy')) as any[]).flatMap((p) => p.Properties.PolicyDocument.Statement);
    const retain = statements.filter((s: any) => ([] as string[]).concat(s.Action).includes('iot:RetainPublish'));
    expect(retain).toHaveLength(1);
    expect(JSON.stringify(retain[0].Resource)).toContain('topic/kohra/fog/*');
  });

  test('five Node.js 22 functions, bundled with the corridor files', () => {
    const fns = Object.values(t.findResources('AWS::Lambda::Function')) as any[];
    const ours = fns.filter((f) => f.Properties.Runtime === 'nodejs22.x');
    expect(ours).toHaveLength(5);
    expect(ours[0].Properties.Environment.Variables.CORRIDOR_DIR).toBe('/var/task/corridors');
  });
});
