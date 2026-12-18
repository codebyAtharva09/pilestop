import { Aws, CfnOutput } from 'aws-cdk-lib';
import * as cognito from 'aws-cdk-lib/aws-cognito';
import * as iam from 'aws-cdk-lib/aws-iam';
import * as iot from 'aws-cdk-lib/aws-iot';
import * as lambda from 'aws-cdk-lib/aws-lambda';
import * as cr from 'aws-cdk-lib/custom-resources';
import { Construct } from 'constructs';
import { Data } from './data';

const SUB = '${cognito-identity.amazonaws.com:sub}';
const arn = (kind: string, name: string) => `arn:aws:iot:${Aws.REGION}:${Aws.ACCOUNT_ID}:${kind}/${name}`;

import * as fs from 'fs';
import * as path from 'path';

/** How long a position is kept (shared/config/defaults.json), set by the rule so a phone cannot keep data longer. */
const POSITION_TTL_S: number = JSON.parse(fs.readFileSync(path.join(__dirname, '..', '..', 'shared', 'config', 'defaults.json'), 'utf-8')).positionTtlS;
const IN_THE_EARTH = 'lat >= -90 AND lat <= 90 AND lon >= -180 AND lon <= 180';
/** Impossible values and old or future timestamps (more than 5 minutes off) never reach a table or a function. */
const PLAUSIBLE_POSITION = `${IN_THE_EARTH} AND speedKmh >= 0 AND speedKmh <= 400 AND accM >= 0 AND abs(ts - timestamp()) <= 300000`;
const PLAUSIBLE_STOP = `${IN_THE_EARTH} AND (type = 'STOP' OR type = 'SOS') AND abs(t0 - timestamp()) <= 300000`;

/**
 * IoT Core, Cognito and the three rules (TRD 4.1, 8).
 *
 *  Phone to cloud uses Basic Ingest topics `$aws/rules/<rule>/v1/{deviceId}`: no messaging charge for rule-bound
 *  traffic. Cloud to phone: kohra/alert/{deviceId}, kohra/control/{deviceId}, kohra/fog/{corridorId} (retained).
 *  deviceId is the Cognito identity id and the MQTT client id MUST equal it; the IAM role enforces both.
 *  Unauthenticated identities are demo grade; production uses signed-in fleet accounts and rate limits.
 */
export class Iot extends Construct {
  readonly endpoint: string;
  readonly identityPoolId: string;

  constructor(scope: Construct, id: string, data: Data, candidate: lambda.IFunction) {
    super(scope, id);

    const ep = new cr.AwsCustomResource(this, 'Endpoint', {
      onUpdate: { service: 'Iot', action: 'describeEndpoint', parameters: { endpointType: 'iot:Data-ATS' }, physicalResourceId: cr.PhysicalResourceId.of('iot-data-ats') },
      policy: cr.AwsCustomResourcePolicy.fromSdkCalls({ resources: cr.AwsCustomResourcePolicy.ANY_RESOURCE }),
      installLatestAwsSdk: false,
    });
    this.endpoint = ep.getResponseField('endpointAddress');

    // ---- phones: unauthenticated Cognito identities, least privilege on their own client id and topics
    const phones = new cognito.CfnIdentityPool(this, 'PhonePool', { allowUnauthenticatedIdentities: true });
    const phoneRole = this.unauthRole('PhoneRole', phones.ref);
    const up = (rule: string) => arn('topic', `$aws/rules/${rule}/v1/${SUB}`);
    phoneRole.addToPolicy(new iam.PolicyStatement({ actions: ['iot:Connect'], resources: [arn('client', SUB)] }));
    phoneRole.addToPolicy(new iam.PolicyStatement({ actions: ['iot:Publish'], resources: [up('kohra_pos'), up('kohra_stop'), up('kohra_ack')] }));
    phoneRole.addToPolicy(new iam.PolicyStatement({
      actions: ['iot:Subscribe'],
      resources: [arn('topicfilter', `kohra/alert/${SUB}`), arn('topicfilter', `kohra/control/${SUB}`), arn('topicfilter', 'kohra/fog/*')],
    }));
    phoneRole.addToPolicy(new iam.PolicyStatement({
      actions: ['iot:Receive'],
      resources: [arn('topic', `kohra/alert/${SUB}`), arn('topic', `kohra/control/${SUB}`), arn('topic', 'kohra/fog/*')],
    }));
    this.attach('PhoneRoles', phones.ref, phoneRole);
    this.identityPoolId = phones.ref;

    // ---- rules
    const writeRole = new iam.Role(this, 'RuleRole', { assumedBy: new iam.ServicePrincipal('iot.amazonaws.com') });
    data.positions.grantWriteData(writeRole);
    data.trials.grantWriteData(writeRole);
    writeRole.addToPolicy(new iam.PolicyStatement({ actions: ['cloudwatch:PutMetricData'], resources: ['*'] }));

    // Basic Ingest: the rule name is in the publish topic, the SQL filters on what follows it ("v1/{deviceId}")
    new iot.CfnTopicRule(this, 'PosRule', {
      ruleName: 'kohra_pos',
      topicRulePayload: {
        // the server, not the phone, decides when a position expires, and impossible or stale ones are dropped
        sql: `SELECT *, topic(2) AS deviceId, floor(timestamp() / 1000) + ${POSITION_TTL_S} AS expiresAt FROM 'v1/+' WHERE ${PLAUSIBLE_POSITION}`,
        awsIotSqlVersion: '2016-03-23', ruleDisabled: false,
        actions: [{ dynamoDBv2: { roleArn: writeRole.roleArn, putItem: { tableName: data.positions.tableName } } }],
      },
    });
    const stop = new iot.CfnTopicRule(this, 'StopRule', {
      ruleName: 'kohra_stop',
      topicRulePayload: {
        sql: `SELECT *, topic(2) AS deviceId FROM 'v1/+' WHERE ${PLAUSIBLE_STOP}`, awsIotSqlVersion: '2016-03-23', ruleDisabled: false,
        actions: [{ lambda: { functionArn: candidate.functionArn } }],
      },
    });
    candidate.addPermission('StopRuleInvoke', { principal: new iam.ServicePrincipal('iot.amazonaws.com'), sourceArn: stop.attrArn });
    const metric = (name: string, value: string) => ({
      cloudwatchMetric: { roleArn: writeRole.roleArn, metricName: name, metricNamespace: 'Kohra', metricUnit: 'Milliseconds', metricValue: value },
    });
    new iot.CfnTopicRule(this, 'AckRule', {
      ruleName: 'kohra_ack',
      topicRulePayload: {
        // e2eMs = t4 - t0 and cloudMs = t3 - t1: every timestamp is already phone clock + ClockSync offset
        sql: "SELECT *, topic(2) AS deviceId, t4 - t0 AS e2eMs, t3 - t1 AS cloudMs FROM 'v1/+' WHERE t4 >= t0 AND t4 - t0 < 3600000", awsIotSqlVersion: '2016-03-23', ruleDisabled: false,
        actions: [
          { dynamoDBv2: { roleArn: writeRole.roleArn, putItem: { tableName: data.trials.tableName } } },
          metric('E2ELatencyMs', '${e2eMs}'),
          metric('CloudLatencyMs', '${cloudMs}'),
        ],
      },
    });

    new CfnOutput(this, 'IotEndpoint', { value: this.endpoint });
    new CfnOutput(this, 'IdentityPoolId', { value: this.identityPoolId });
  }

  private unauthRole(id: string, poolId: string): iam.Role {
    return new iam.Role(this, id, {
      assumedBy: new iam.FederatedPrincipal(
        'cognito-identity.amazonaws.com',
        { StringEquals: { 'cognito-identity.amazonaws.com:aud': poolId }, 'ForAnyValue:StringLike': { 'cognito-identity.amazonaws.com:amr': 'unauthenticated' } },
        'sts:AssumeRoleWithWebIdentity',
      ),
    });
  }

  private attach(id: string, poolId: string, role: iam.Role) {
    new cognito.CfnIdentityPoolRoleAttachment(this, id, { identityPoolId: poolId, roles: { unauthenticated: role.roleArn } });
  }
}
