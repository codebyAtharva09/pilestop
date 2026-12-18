import { Duration } from 'aws-cdk-lib';
import * as cw from 'aws-cdk-lib/aws-cloudwatch';
import * as iam from 'aws-cdk-lib/aws-iam';
import * as lambda from 'aws-cdk-lib/aws-lambda';
import * as scheduler from 'aws-cdk-lib/aws-scheduler';
import { Construct } from 'constructs';

/**
 * The fog-gate schedule (EventBridge Scheduler, every 15 minutes)
 * and the latency alarms. The p95 limits are engineering targets (NFR-1: p95 under 5 s end to end), not safety standards.
 */
export class Ops extends Construct {
  constructor(scope: Construct, id: string, fns: { fogGate: lambda.IFunction }) {
    super(scope, id);

    const role = new iam.Role(this, 'SchedulerRole', { assumedBy: new iam.ServicePrincipal('scheduler.amazonaws.com') });
    fns.fogGate.grantInvoke(role);
    new scheduler.CfnSchedule(this, 'FogGateSchedule', {
      scheduleExpression: 'rate(15 minutes)',
      flexibleTimeWindow: { mode: 'OFF' },
      target: { arn: fns.fogGate.functionArn, roleArn: role.roleArn },
      description: 'Open-Meteo visibility for the demo corridors; suggests Fog Drive',
    });

    const metric = (name: string) => new cw.Metric({ namespace: 'Kohra', metricName: name, statistic: 'p95', period: Duration.minutes(5) });
    new cw.Alarm(this, 'E2EP95', {
      metric: metric('E2ELatencyMs'), threshold: 5000, evaluationPeriods: 3, treatMissingData: cw.TreatMissingData.NOT_BREACHING,
      alarmDescription: 'p95 stop-to-audio above 5 s (NFR-1)',
    });
    new cw.Alarm(this, 'CloudP95', {
      metric: metric('CloudLatencyMs'), threshold: 1000, evaluationPeriods: 3, treatMissingData: cw.TreatMissingData.NOT_BREACHING,
      alarmDescription: 'p95 backend receive-to-publish above 1 s (NFR-2)',
    });
  }
}
