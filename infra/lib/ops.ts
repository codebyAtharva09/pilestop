import { Duration } from 'aws-cdk-lib';
import * as cw from 'aws-cdk-lib/aws-cloudwatch';
import * as cwActions from 'aws-cdk-lib/aws-cloudwatch-actions';
import * as iam from 'aws-cdk-lib/aws-iam';
import * as lambda from 'aws-cdk-lib/aws-lambda';
import * as scheduler from 'aws-cdk-lib/aws-scheduler';
import * as sns from 'aws-cdk-lib/aws-sns';
import * as subs from 'aws-cdk-lib/aws-sns-subscriptions';
import { Construct } from 'constructs';

/**
 * The fog-gate schedule (EventBridge Scheduler, every 15 minutes)
 * and the latency alarms. The p95 limits are engineering targets (NFR-1: p95 under 5 s end to end), not safety standards.
 */
export class Ops extends Construct {
  constructor(scope: Construct, id: string, fns: { candidate: lambda.IFunction; targets: lambda.IFunction; fogGate: lambda.IFunction }, alertEmail?: string) {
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

    // Alarms on the alert path itself: any error or throttle in the three functions that decide and send warnings.
    // The email subscription exists only when an address is given at deploy time (-c alertEmail=...), never in the repo.
    const action = alertEmail
      ? (() => {
          const topic = new sns.Topic(this, 'AlarmTopic', { displayName: 'Kohra Alert alarms' });
          topic.addSubscription(new subs.EmailSubscription(alertEmail));
          return new cwActions.SnsAction(topic);
        })()
      : undefined;
    for (const [name, fn] of [['Candidate', fns.candidate], ['Targets', fns.targets], ['FogGate', fns.fogGate]] as const) {
      for (const [what, m] of [['Errors', fn.metricErrors({ period: Duration.minutes(5) })], ['Throttles', fn.metricThrottles({ period: Duration.minutes(5) })]] as const) {
        new cw.Alarm(this, `${name}${what}`, {
          metric: m, threshold: 1, evaluationPeriods: 1, comparisonOperator: cw.ComparisonOperator.GREATER_THAN_OR_EQUAL_TO_THRESHOLD,
          treatMissingData: cw.TreatMissingData.NOT_BREACHING, alarmDescription: `${name}: ${what.toLowerCase()} in the last 5 minutes`,
        });
      }
    }
    // every alarm in this construct, the two latency ones included, tells the same topic
    for (const a of this.node.findAll().filter((n): n is cw.Alarm => n instanceof cw.Alarm)) {
      if (action) a.addAlarmAction(action);
    }
  }
}
