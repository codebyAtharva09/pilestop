import { CfnOutput, Stack, StackProps } from 'aws-cdk-lib';
import * as iam from 'aws-cdk-lib/aws-iam';
import { Construct } from 'constructs';
import { Data } from './data';
import { Functions } from './functions';
import { Hosting } from './hosting';
import { Iot } from './iot';
import { Ops } from './ops';
import { PolicyStore } from './policy-store';
import { IncidentWorkflow } from './workflow';

/**
 * Kohra Alert, one stack, deployed to ap-south-1 (Mumbai): IoT Core, Lambda, DynamoDB, Step Functions,
 * Verified Permissions (Cedar), Location Routes (SnapToRoads), Polly clips (rendered by a script), EventBridge,
 * CloudWatch, Cognito and Amplify. NO Amazon Location tracker or geofence resources: they are charged per position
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
      POLICY_ENGINE: policyEngine, EVENT_BUS: 'kohra',
      SNAP_MODE: snapMode, ...(avpTimeout ? { AVP_TIMEOUT_MS: avpTimeout } : {}),
    });
    const workflow = new IncidentWorkflow(this, 'Workflow', fns.targets);
    const iot = new Iot(this, 'Iot', data, fns.candidate);
    const ops = new Ops(this, 'Ops', fns);
    new Hosting(this, 'Hosting');

    // ---- permissions that cross constructs
    for (const f of [fns.candidate, fns.targets, fns.fogGate, fns.dashPublisher]) {
      f.addEnvironment('IOT_ENDPOINT', iot.endpoint);
    }
    fns.candidate.addEnvironment('STATE_MACHINE_ARN', workflow.machine.stateMachineArn);
    workflow.machine.grantStartExecution(fns.candidate);
    ops.bus.grantPutEventsTo(fns.candidate);
    ops.bus.grantPutEventsTo(fns.targets);
    // targets runs inside the workflow: it must not reference the state machine (that would be circular)
    for (const f of [fns.candidate, fns.targets]) {
      policy?.grantCheck(f);
      f.addToRolePolicy(new iam.PolicyStatement({ actions: ['geo-routes:SnapToRoads'], resources: ['*'] }));
      f.addToRolePolicy(new iam.PolicyStatement({
        actions: ['iot:Publish'],
        resources: [`arn:aws:iot:${this.region}:${this.account}:topic/kohra/alert/*`, `arn:aws:iot:${this.region}:${this.account}:topic/kohra/dash/*`],
      }));
    }
    // the fog message is retained (a phone that connects later still gets it), which needs its own permission
    fns.fogGate.addToRolePolicy(new iam.PolicyStatement({ actions: ['iot:Publish', 'iot:RetainPublish'], resources: [`arn:aws:iot:${this.region}:${this.account}:topic/kohra/fog/*`] }));
    fns.dashPublisher.addToRolePolicy(new iam.PolicyStatement({ actions: ['iot:Publish'], resources: [`arn:aws:iot:${this.region}:${this.account}:topic/kohra/dash/*`] }));

    new CfnOutput(this, 'Region', { value: this.region });
    new CfnOutput(this, 'StateMachineArn', { value: workflow.machine.stateMachineArn });
    new CfnOutput(this, 'PolicyEngine', { value: policyEngine });
    if (policy) {
      new CfnOutput(this, 'PolicyStoreId', { value: policy.store.attrPolicyStoreId });
      new CfnOutput(this, 'PolicyIds', { value: policy.policyNames, description: 'Verified Permissions policy id -> F-... name' });
    }
  }
}
