import { Aws, CfnOutput } from 'aws-cdk-lib';
import * as cognito from 'aws-cdk-lib/aws-cognito';
import * as iam from 'aws-cdk-lib/aws-iam';
import * as iot from 'aws-cdk-lib/aws-iot';
import * as lambda from 'aws-cdk-lib/aws-lambda';
import * as cr from 'aws-cdk-lib/custom-resources';
import { Construct } from 'constructs';
import { Data } from './data';

export const DEVELOPER_PROVIDER = 'login.kohra';
const SUB = '${cognito-identity.amazonaws.com:sub}';
const TOPIC = 'kohra/v1/device';

/**
 * Phones <-> IoT Core over MQTT (WebSocket, SigV4). Topics:
 *   up   kohra/v1/device/{id}/position  1 Hz while Fog Drive is on
 *        kohra/v1/device/{id}/stop      a suspected sudden stop (with a short trace)
 *        kohra/v1/device/{id}/sos       passenger SOS
 *        kohra/v1/device/{id}/ack       "alert received / audio started" for latency
 *   down kohra/v1/device/{id}/alert     the warning
 * A phone may only use topics with ITS OWN identity id, and may only subscribe to its
 * own /alert topic.
 */
export class Iot extends Construct {
  readonly endpoint: string;
  readonly policyName: string;
  readonly identityPoolId: string;

  constructor(scope: Construct, id: string, data: Data, fns: { onStop: lambda.IFunction; ack: lambda.IFunction }) {
    super(scope, id);

    // ---- the IoT data endpoint for this account and region
    const endpoint = new cr.AwsCustomResource(this, 'Endpoint', {
      onUpdate: {
        service: 'Iot',
        action: 'describeEndpoint',
        parameters: { endpointType: 'iot:Data-ATS' },
        physicalResourceId: cr.PhysicalResourceId.of('iot-data-ats-endpoint'),
      },
      policy: cr.AwsCustomResourcePolicy.fromSdkCalls({ resources: cr.AwsCustomResourcePolicy.ANY_RESOURCE }),
      installLatestAwsSdk: false, // describeEndpoint exists in Lambda's built-in SDK
    });
    this.endpoint = endpoint.getResponseField('endpointAddress');

    // ---- the policy attached to each phone's identity by the Register Lambda
    const arn = (kind: string, name: string) => `arn:aws:iot:${Aws.REGION}:${Aws.ACCOUNT_ID}:${kind}/${name}`;
    const devicePolicy = new iot.CfnPolicy(this, 'DevicePolicy', {
      policyDocument: {
        Version: '2012-10-17',
        Statement: [
          { Effect: 'Allow', Action: 'iot:Connect', Resource: arn('client', SUB) },
          {
            Effect: 'Allow',
            Action: 'iot:Publish',
            Resource: ['position', 'stop', 'sos', 'ack'].map((t) => arn('topic', `${TOPIC}/${SUB}/${t}`)),
          },
          { Effect: 'Allow', Action: 'iot:Subscribe', Resource: arn('topicfilter', `${TOPIC}/${SUB}/alert`) },
          { Effect: 'Allow', Action: 'iot:Receive', Resource: arn('topic', `${TOPIC}/${SUB}/alert`) },
        ],
      },
    });
    this.policyName = devicePolicy.ref;

    // ---- Cognito: developer-authenticated identities (no guest access, no AWS SDK on the phone)
    const pool = new cognito.CfnIdentityPool(this, 'Pool', {
      allowUnauthenticatedIdentities: false,
      developerProviderName: DEVELOPER_PROVIDER,
    });
    this.identityPoolId = pool.ref;
    const role = new iam.Role(this, 'DeviceRole', {
      assumedBy: new iam.FederatedPrincipal(
        'cognito-identity.amazonaws.com',
        {
          StringEquals: { 'cognito-identity.amazonaws.com:aud': pool.ref },
          'ForAnyValue:StringLike': { 'cognito-identity.amazonaws.com:amr': 'authenticated' },
        },
        'sts:AssumeRoleWithWebIdentity',
      ),
    });
    // Both the IAM role AND the attached IoT policy must allow an action; scope both to the caller.
    role.addToPolicy(new iam.PolicyStatement({ actions: ['iot:Connect'], resources: [arn('client', SUB)] }));
    role.addToPolicy(
      new iam.PolicyStatement({
        actions: ['iot:Publish'],
        resources: ['position', 'stop', 'sos', 'ack'].map((t) => arn('topic', `${TOPIC}/${SUB}/${t}`)),
      }),
    );
    role.addToPolicy(
      new iam.PolicyStatement({ actions: ['iot:Subscribe'], resources: [arn('topicfilter', `${TOPIC}/${SUB}/alert`)] }),
    );
    role.addToPolicy(
      new iam.PolicyStatement({ actions: ['iot:Receive'], resources: [arn('topic', `${TOPIC}/${SUB}/alert`)] }),
    );
    new cognito.CfnIdentityPoolRoleAttachment(this, 'Roles', {
      identityPoolId: pool.ref,
      roles: { authenticated: role.roleArn },
    });

    // ---- rules: position -> DynamoDB directly (cheap, 1 Hz); stop/sos/ack -> Lambda
    const writeRole = new iam.Role(this, 'RuleRole', { assumedBy: new iam.ServicePrincipal('iot.amazonaws.com') });
    data.positions.grantWriteData(writeRole);

    new iot.CfnTopicRule(this, 'PositionRule', {
      topicRulePayload: {
        sql: `SELECT *, topic(4) AS device_id, floor(timestamp() / 1000) + 120 AS expires_at FROM '${TOPIC}/+/position'`,
        awsIotSqlVersion: '2016-03-23',
        ruleDisabled: false,
        actions: [{ dynamoDBv2: { roleArn: writeRole.roleArn, putItem: { tableName: data.positions.tableName } } }],
      },
    });
    this.lambdaRule('StopRule', 'stop', "'stop' AS kind, ", fns.onStop);
    this.lambdaRule('SosRule', 'sos', "'sos' AS kind, ", fns.onStop);
    this.lambdaRule('AckRule', 'ack', '', fns.ack);

    new CfnOutput(this, 'IotEndpoint', { value: this.endpoint });
  }

  private lambdaRule(id: string, topic: string, kind: string, fn: lambda.IFunction): void {
    const rule = new iot.CfnTopicRule(this, id, {
      topicRulePayload: {
        sql: `SELECT *, ${kind}topic(4) AS device_id FROM '${TOPIC}/+/${topic}'`,
        awsIotSqlVersion: '2016-03-23',
        ruleDisabled: false,
        actions: [{ lambda: { functionArn: fn.functionArn } }],
      },
    });
    fn.addPermission(`${id}Invoke`, {
      principal: new iam.ServicePrincipal('iot.amazonaws.com'),
      sourceArn: rule.attrArn,
    });
  }
}
