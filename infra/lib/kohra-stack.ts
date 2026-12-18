import { CfnOutput, Stack, StackProps } from 'aws-cdk-lib';
import * as iam from 'aws-cdk-lib/aws-iam';
import * as sns from 'aws-cdk-lib/aws-sns';
import * as subs from 'aws-cdk-lib/aws-sns-subscriptions';
import { Construct } from 'constructs';
import { Web } from './api';
import { Data } from './data';
import { Functions } from './functions';
import { Iot, DEVELOPER_PROVIDER } from './iot';
import { Observability } from './observability';
import { PolicyStore } from './policy-store';
import { IncidentWorkflow } from './workflow';

/**
 * Kohra Alert, everything as code. Pick ONE region where IoT Core, Verified Permissions,
 * Step Functions, Polly (neural Hindi, Kajal) and Location Routes all run; the plan's
 * recommendation is ap-south-1 (Mumbai).
 *
 *   cdk deploy -c fleetCode=<shared fleet code> [-c patrolEmail=<address>]
 */
export class KohraStack extends Stack {
  constructor(scope: Construct, id: string, props?: StackProps) {
    super(scope, id, props);

    const fleetCode = String(this.node.tryGetContext('fleetCode') ?? 'kohra-demo');
    const patrolEmail = this.node.tryGetContext('patrolEmail') as string | undefined;

    const data = new Data(this, 'Data');
    const policy = new PolicyStore(this, 'Policy');

    // The patrol recipient is SIMULATED: no public patrol API exists. An email address
    // can be subscribed to show the message arriving.
    const patrolTopic = new sns.Topic(this, 'PatrolTopic', { displayName: 'Kohra Alert patrol (simulated)' });
    if (patrolEmail) patrolTopic.addSubscription(new subs.EmailSubscription(patrolEmail));

    // Placeholders for values that exist only after other resources; filled in below.
    const shared: Record<string, string> = {
      POLICY_STORE_ID: policy.store.attrPolicyStoreId,
      PATROL_TOPIC_ARN: patrolTopic.topicArn,
      FLEET_CODE: fleetCode,
      DEVELOPER_PROVIDER,
    };
    const fns = new Functions(this, 'Fn', data, shared);
    const workflow = new IncidentWorkflow(this, 'Workflow', fns.incidentSteps);
    const iot = new Iot(this, 'Iot', data, fns);

    for (const f of [fns.onStop, fns.incidentSteps, fns.ack, fns.register, fns.api]) {
      f.addEnvironment('IOT_ENDPOINT', iot.endpoint);
    }
    // Only OnStop starts runs. IncidentSteps must NOT reference the state machine: the
    // machine's role references IncidentSteps, so that would be a circular dependency.
    fns.onStop.addEnvironment('STATE_MACHINE_ARN', workflow.machine.stateMachineArn);
    fns.register.addEnvironment('IDENTITY_POOL_ID', iot.identityPoolId);
    fns.register.addEnvironment('IOT_POLICY_NAME', iot.policyName);

    // ---- permissions that cross constructs
    workflow.machine.grantStartExecution(fns.onStop);
    fns.onStop.addToRolePolicy(new iam.PolicyStatement({ actions: ['geo-routes:SnapToRoads'], resources: ['*'] }));
    policy.grantCheck(fns.incidentSteps);
    patrolTopic.grantPublish(fns.incidentSteps);
    fns.incidentSteps.addToRolePolicy(
      new iam.PolicyStatement({
        actions: ['iot:Publish'],
        resources: [`arn:aws:iot:${this.region}:${this.account}:topic/kohra/v1/device/*/alert`],
      }),
    );
    fns.register.addToRolePolicy(
      new iam.PolicyStatement({
        actions: ['cognito-identity:GetOpenIdTokenForDeveloperIdentity'],
        resources: [`arn:aws:cognito-identity:${this.region}:${this.account}:identitypool/${iot.identityPoolId}`],
      }),
    );
    fns.register.addToRolePolicy(
      new iam.PolicyStatement({
        actions: ['iot:AttachPolicy'],
        resources: ['*'], // AttachPolicy targets a Cognito identity id, which has no ARN to scope to
      }),
    );

    new Observability(this, 'Obs', fns);
    const web = new Web(this, 'Web', fns);

    new CfnOutput(this, 'Region', { value: this.region });
    new CfnOutput(this, 'IdentityPoolId', { value: iot.identityPoolId });
    new CfnOutput(this, 'DeveloperProvider', { value: DEVELOPER_PROVIDER });
    new CfnOutput(this, 'StateMachineArn', { value: workflow.machine.stateMachineArn });
    new CfnOutput(this, 'PolicyStoreId', { value: policy.store.attrPolicyStoreId });
    new CfnOutput(this, 'RegisterUrl', { value: `${web.apiUrl}/register` });
  }
}
