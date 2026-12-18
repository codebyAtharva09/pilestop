import { Duration } from 'aws-cdk-lib';
import * as sfn from 'aws-cdk-lib/aws-stepfunctions';
import * as tasks from 'aws-cdk-lib/aws-stepfunctions-tasks';
import * as lambda from 'aws-cdk-lib/aws-lambda';
import { Construct } from 'constructs';

/**
 * One Step Functions run per incident (visible in the console during the demo):
 *
 *   BuildZone -> AlertUpstream -> Wait 10 s -> Recheck -+- CONTINUE -> AlertUpstream
 *                                                      +- PATROL   -> Escalate -> AlertUpstream
 *                                                      +- CLOSE    -> Close
 *
 * The loop is what warns vehicles that arrive later. 10-second passes over 20 minutes
 * are about 120 transitions per incident: negligible cost.
 */
export class IncidentWorkflow extends Construct {
  readonly machine: sfn.StateMachine;

  constructor(scope: Construct, id: string, steps: lambda.IFunction, waitSeconds = 10) {
    super(scope, id);
    const call = (name: string, action: string, extra: Record<string, unknown> = {}) =>
      new tasks.LambdaInvoke(this, name, {
        lambdaFunction: steps,
        payload: sfn.TaskInput.fromObject({ action, 'incident_id.$': '$.incident_id', ...extra }),
        payloadResponseOnly: true,
        resultPath: `$.${action}_result`,
        retryOnServiceExceptions: true,
      });

    const buildZone = call('BuildZone', 'build_zone');
    const alert = call('AlertUpstream', 'alert');
    const wait = new sfn.Wait(this, 'Wait', { time: sfn.WaitTime.duration(Duration.seconds(waitSeconds)) });
    const recheck = call('Recheck', 'recheck');
    const escalate = call('Escalate', 'escalate');
    const close = call('Close', 'close', { 'reason.$': '$.recheck_result.reason' });
    const done = new sfn.Succeed(this, 'IncidentClosed');

    const decide = new sfn.Choice(this, 'Decision')
      .when(sfn.Condition.stringEquals('$.recheck_result.decision', 'CLOSE'), close.next(done))
      .when(sfn.Condition.stringEquals('$.recheck_result.decision', 'PATROL'), escalate.next(alert))
      .otherwise(alert);

    this.machine = new sfn.StateMachine(this, 'Machine', {
      definitionBody: sfn.DefinitionBody.fromChainable(buildZone.next(alert).next(wait).next(recheck).next(decide)),
      timeout: Duration.minutes(40),
      tracingEnabled: false,
    });
  }
}
