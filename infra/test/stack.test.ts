import { test } from 'node:test';
import * as assert from 'node:assert/strict';
import { App } from 'aws-cdk-lib';
import { Match, Template } from 'aws-cdk-lib/assertions';
import { KohraStack } from '../lib/kohra-stack';
import { splitCedar } from '../lib/policy-store';
import * as fs from 'fs';
import * as path from 'path';

const app = new App();
const stack = new KohraStack(app, 'T', { env: { region: 'ap-south-1', account: '123456789012' } });
const t = Template.fromStack(stack);
const json = JSON.stringify(t.toJSON());

test('tables: positions keyed by geohash cell with a TTL, incidents have a road index', () => {
  t.hasResourceProperties('AWS::DynamoDB::Table', {
    KeySchema: [{ AttributeName: 'cell', KeyType: 'HASH' }, { AttributeName: 'device_id', KeyType: 'RANGE' }],
    TimeToLiveSpecification: { AttributeName: 'expires_at', Enabled: true },
  });
  t.hasResourceProperties('AWS::DynamoDB::Table', {
    GlobalSecondaryIndexes: [Match.objectLike({ IndexName: 'road_id-index' })],
  });
  t.resourceCountIs('AWS::DynamoDB::Table', 6);
});

test('cost trap avoided: no Amazon Location tracker or geofence resources', () => {
  assert.equal(json.includes('AWS::Location::'), false);
});

test('the services the plan scores on are all present', () => {
  t.resourceCountIs('AWS::StepFunctions::StateMachine', 1);
  t.resourceCountIs('AWS::VerifiedPermissions::PolicyStore', 1);
  t.resourceCountIs('AWS::Cognito::IdentityPool', 1);
  t.resourceCountIs('AWS::Amplify::App', 1);
  t.resourceCountIs('AWS::Events::Rule', 1);          // fog forecast schedule
  t.resourceCountIs('AWS::IoT::TopicRule', 4);        // position, stop, sos, ack
  t.resourceCountIs('AWS::ApiGatewayV2::Api', 1);
});

test('Cedar policy store is strict and carries all three statements', () => {
  t.hasResourceProperties('AWS::VerifiedPermissions::PolicyStore', { ValidationSettings: { Mode: 'STRICT' } });
  t.resourceCountIs('AWS::VerifiedPermissions::Policy', 3);
  const text = fs.readFileSync(path.join(__dirname, '..', '..', 'policy', 'kohra.cedar'), 'utf-8');
  const statements = splitCedar(text);
  assert.equal(statements.length, 3);
  for (const s of statements) {
    assert.match(s, /^(permit|forbid) \(/);
    assert.match(s, /\};$/);
    assert.equal(s.includes('//'), false);
  }
});

test('phones can only touch topics under their own identity id', () => {
  const policy = Object.values(t.findResources('AWS::IoT::Policy'))[0] as any;
  const text = JSON.stringify(policy.Properties.PolicyDocument);
  assert.ok(text.includes('${cognito-identity.amazonaws.com:sub}'));
  assert.equal(text.includes('kohra/v1/device/*'), false, 'no wildcard device topics');
  assert.equal(JSON.parse(text).Version, '2012-10-17');
});

test('position rule writes straight to DynamoDB; stop and sos tag their kind', () => {
  const rules = Object.values(t.findResources('AWS::IoT::TopicRule')).map((r: any) => r.Properties.TopicRulePayload);
  const pos = rules.find((r) => r.Sql.includes('/position'))!;
  assert.ok(pos.Actions[0].DynamoDBv2);
  assert.ok(rules.find((r) => r.Sql.includes("'stop' AS kind") && r.Sql.includes('/stop')));
  assert.ok(rules.find((r) => r.Sql.includes("'sos' AS kind") && r.Sql.includes('/sos')));
});

test('alarms: latency p95 and policy-unavailable', () => {
  t.hasResourceProperties('AWS::CloudWatch::Alarm', { MetricName: 'EndToEndMs', ExtendedStatistic: 'p95' });
  t.hasResourceProperties('AWS::Logs::MetricFilter', { FilterPattern: Match.stringLikeRegexp('PolicyUnavailable') });
});

test('IncidentSteps does not reference the state machine (that would be circular)', () => {
  const fns = t.findResources('AWS::Lambda::Function');
  const steps = Object.values(fns).find((f: any) => f.Properties.Handler === 'lambdas.incident_steps.handler') as any;
  assert.equal(JSON.stringify(steps.Properties.Environment).includes('STATE_MACHINE_ARN'), false);
  const onStop = Object.values(fns).find((f: any) => f.Properties.Handler === 'lambdas.on_stop.handler') as any;
  assert.ok(JSON.stringify(onStop.Properties.Environment).includes('STATE_MACHINE_ARN'));
});

test('every handler named in the stack exists in the backend package', () => {
  const handlers = Object.values(t.findResources('AWS::Lambda::Function'))
    .map((f: any) => f.Properties.Handler as string)
    .filter((h) => h && h.startsWith('lambdas.'));
  assert.equal(handlers.length, 6);
  for (const h of handlers) {
    const file = path.join(__dirname, '..', '..', 'backend', ...h.split('.').slice(0, -1)) + '.py';
    assert.ok(fs.existsSync(file), `${file} missing`);
  }
});

test('state machine loops: a Wait and a Choice with CLOSE, PATROL and a default', () => {
  const sm = Object.values(t.findResources('AWS::StepFunctions::StateMachine'))[0] as any;
  const def = JSON.stringify(sm.Properties.DefinitionString);
  for (const word of ['build_zone', 'recheck', 'escalate', 'CLOSE', 'PATROL', 'Wait', 'Seconds']) {
    assert.ok(def.includes(word), word);
  }
});
