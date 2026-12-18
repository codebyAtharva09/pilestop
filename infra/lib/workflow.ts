import { Duration } from 'aws-cdk-lib';
import * as lambda from 'aws-cdk-lib/aws-lambda';
import * as sfn from 'aws-cdk-lib/aws-stepfunctions';
import * as tasks from 'aws-cdk-lib/aws-stepfunctions-tasks';
import { Construct } from 'constructs';

/**
 * One Standard workflow run per incident (TRD 6.3), visible in the console during the demo:
 *
 *   Wait 5 s -> Invoke targets -> status == CLOSED ? Succeed : loop
 *
 * It is OFF the hot path: `candidate` already ran targeting in the same invocation, so the first alert never waits
 * for workflow start-up. This loop re-runs targeting every 5 s so phones that arrive later are warned, and it ends
 * when targets reports CLOSED. At most 240 loops in 20 minutes, about 1,000 transitions per incident.
 */
export class IncidentWorkflow extends Construct {
  readonly machine: sfn.StateMachine;

  constructor(scope: Construct, id: string, targets: lambda.IFunction) {
    super(scope, id);
    const wait = new sfn.Wait(this, 'Wait5s', { time: sfn.WaitTime.duration(Duration.seconds(5)) });
    const run = new tasks.LambdaInvoke(this, 'InvokeTargets', {
      lambdaFunction: targets,
      payload: sfn.TaskInput.fromObject({ 'incidentId.$': '$.incidentId' }),
      payloadResponseOnly: true,
      resultPath: '$.result',
    });
    run.addRetry({ maxAttempts: 2, interval: Duration.seconds(1), backoffRate: 2 }); // Lambda errors are retried twice, with backoff
    const done = new sfn.Succeed(this, 'IncidentClosed');
    const check = new sfn.Choice(this, 'Closed?').when(sfn.Condition.stringEquals('$.result.status', 'CLOSED'), done).otherwise(wait);
    this.machine = new sfn.StateMachine(this, 'Machine', {
      stateMachineType: sfn.StateMachineType.STANDARD,
      definitionBody: sfn.DefinitionBody.fromChainable(wait.next(run).next(check)),
      timeout: Duration.minutes(30),
    });
  }
}
