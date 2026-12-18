import { Duration } from 'aws-cdk-lib';
import * as cw from 'aws-cdk-lib/aws-cloudwatch';
import * as events from 'aws-cdk-lib/aws-events';
import * as targets from 'aws-cdk-lib/aws-events-targets';
import * as lambda from 'aws-cdk-lib/aws-lambda';
import * as logs from 'aws-cdk-lib/aws-logs';
import { Construct } from 'constructs';

/**
 * Latency metric and alarms, and the fog-forecast schedule.
 *
 * End-to-end alert time comes from phone acknowledgements (Ack Lambda, Embedded Metric
 * Format): stopped phone at rest -> receiving phone's audio starts. The p95 alarm
 * threshold is an engineering target, not a safety standard.
 */
export class Observability extends Construct {
  readonly endToEnd: cw.Metric;

  constructor(
    scope: Construct,
    id: string,
    fns: { incidentSteps: lambda.Function; fogRefresh: lambda.IFunction },
    p95LimitMs = 5000,
  ) {
    super(scope, id);

    this.endToEnd = new cw.Metric({
      namespace: 'Kohra',
      metricName: 'EndToEndMs',
      statistic: 'p95',
      period: Duration.minutes(5),
    });
    new cw.Alarm(this, 'LatencyP95', {
      metric: this.endToEnd,
      threshold: p95LimitMs,
      evaluationPeriods: 3,
      comparisonOperator: cw.ComparisonOperator.GREATER_THAN_THRESHOLD,
      treatMissingData: cw.TreatMissingData.NOT_BREACHING,
      alarmDescription: `p95 stop-to-audio latency above ${p95LimitMs} ms`,
    });

    // Fail closed AND visible: any time the policy service could not be reached, an alarm fires.
    const policyDown = new logs.MetricFilter(this, 'PolicyUnavailableFilter', {
      logGroup: fns.incidentSteps.logGroup,
      metricNamespace: 'Kohra',
      metricName: 'PolicyUnavailable',
      filterPattern: logs.FilterPattern.anyTerm('PolicyUnavailable'),
      metricValue: '1',
    });
    new cw.Alarm(this, 'PolicyUnavailableAlarm', {
      metric: policyDown.metric({ statistic: 'sum', period: Duration.minutes(1) }),
      threshold: 1,
      evaluationPeriods: 1,
      comparisonOperator: cw.ComparisonOperator.GREATER_THAN_OR_EQUAL_TO_THRESHOLD,
      treatMissingData: cw.TreatMissingData.NOT_BREACHING,
      alarmDescription: 'The policy gate could not be reached: no alerts are being sent',
    });

    // Forecast visibility for each road segment, every 30 minutes.
    new events.Rule(this, 'FogSchedule', {
      schedule: events.Schedule.rate(Duration.minutes(30)),
      targets: [new targets.LambdaFunction(fns.fogRefresh)],
    });
  }
}
