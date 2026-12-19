import { CfnOutput, Duration, Stack, StackProps } from 'aws-cdk-lib';
import * as iam from 'aws-cdk-lib/aws-iam';
import * as destinations from 'aws-cdk-lib/aws-lambda-destinations';
import * as sqs from 'aws-cdk-lib/aws-sqs';
import { Construct } from 'constructs';
import { Data } from './data';
import { Functions } from './functions';
import { Iot } from './iot';
import { PublicView } from './api';
import { Ops } from './ops';
import { PolicyStore } from './policy-store';
import { IncidentWorkflow } from './workflow';

/**
 * Kohra Alert, one stack, deployed to ap-south-1 (Mumbai): IoT Core, Lambda, DynamoDB, Step Functions,
 * Verified Permissions (Cedar), Location Routes (SnapToRoads), Polly clips (rendered by a script), EventBridge,
 * CloudWatch, and Cognito. NO Amazon Location tracker or geofence resources: they are charged per position
 * update, which is the cost trap at 1 Hz (TRD NFR-7).
 *
 *   cdk deploy        then       python scripts/write_config.py
 */
export class KohraStack extends Stack {
  constructor(scope: Construct, id: string, props?: StackProps) {
    super(scope, id, props);

    const data = new Data(this, 'Data');
    // Policy engine: 'avp' (default) = Amazon Verified Permissions. 'local' = the same Cedar policies run by the
    // open-source Cedar engine inside the Lambdas, for accounts without a Verified Permissions subscription
    // (`cdk deploy -c policyEngine=local`). Both fail closed and log the same F- reasons.
    const policyEngine = this.node.tryGetContext('policyEngine') === 'local' ? 'local' : 'avp';
    const policy = policyEngine === 'avp' ? new PolicyStore(this, 'Policy') : undefined;
    // Emergency switches (README): `cdk deploy -c snapMode=off` if SnapToRoads is unavailable in the account,
    // `-c avpTimeoutMs=1200` if the measured Verified Permissions p95 needs more than 800 ms. Both still fail closed.
    const snapMode = this.node.tryGetContext('snapMode') === 'off' ? 'off' : 'required';
    const avpTimeout = String(this.node.tryGetContext('avpTimeoutMs') ?? '');
    const fns = new Functions(this, 'Fn', data, {
      ...(policy ? { POLICY_STORE_ID: policy.store.attrPolicyStoreId, POLICY_NAMES: policy.policyNames } : {}),
      POLICY_ENGINE: policyEngine,
      SNAP_MODE: snapMode, ...(avpTimeout ? { AVP_TIMEOUT_MS: avpTimeout } : {}),
    });
    // A stop that still fails after that one retry goes to this queue (kept 7 days, with an alarm on it) instead of vanishing.
    const failedStops = new sqs.Queue(this, 'FailedStops', { retentionPeriod: Duration.days(7) });
    const workflow = new IncidentWorkflow(this, 'Workflow', fns.targets);
    const iot = new Iot(this, 'Iot', data, fns.candidate);
    new Ops(this, 'Ops', fns, this.node.tryGetContext('alertEmail') || undefined, failedStops);
    new PublicView(this, 'View', fns);

    // ---- permissions that cross constructs
    for (const f of [fns.candidate, fns.targets, fns.fogGate]) {
      f.addEnvironment('IOT_ENDPOINT', iot.endpoint);
    }
    fns.candidate.addEnvironment('STATE_MACHINE_ARN', workflow.machine.stateMachineArn);
    // IoT calls candidate asynchronously: a stop that cannot be handled within two minutes is useless, so do not retry it for hours
    // (the FailedStops queue is created above, next to the functions)
    fns.candidate.configureAsyncInvoke({ maxEventAge: Duration.minutes(2), retryAttempts: 1, onFailure: new destinations.SqsDestination(failedStops) });
    workflow.machine.grantStartExecution(fns.candidate);
    // targets runs inside the workflow: it must not reference the state machine (that would be circular)
    for (const f of [fns.candidate, fns.targets]) {
      policy?.grantCheck(f);
      f.addToRolePolicy(new iam.PolicyStatement({ actions: ['geo-routes:SnapToRoads'], resources: ['*'] }));
      f.addToRolePolicy(new iam.PolicyStatement({
        actions: ['iot:Publish'],
        resources: [`arn:aws:iot:${this.region}:${this.account}:topic/kohra/alert/*`],
      }));
    }
    // the fog message is retained (a phone that connects later still gets it), which needs its own permission
    fns.fogGate.addToRolePolicy(new iam.PolicyStatement({ actions: ['iot:Publish', 'iot:RetainPublish'], resources: [`arn:aws:iot:${this.region}:${this.account}:topic/kohra/fog/*`] }));

    new CfnOutput(this, 'Region', { value: this.region });
    new CfnOutput(this, 'StateMachineArn', { value: workflow.machine.stateMachineArn });
    new CfnOutput(this, 'PolicyEngine', { value: policyEngine });
    if (policy) {
      new CfnOutput(this, 'PolicyStoreId', { value: policy.store.attrPolicyStoreId });
      new CfnOutput(this, 'PolicyIds', { value: policy.policyNames, description: 'Verified Permissions policy id -> F-... name' });
    }
  }
}
