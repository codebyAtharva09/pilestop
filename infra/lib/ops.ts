import { Duration } from 'aws-cdk-lib';
import * as cw from 'aws-cdk-lib/aws-cloudwatch';
import * as cwActions from 'aws-cdk-lib/aws-cloudwatch-actions';
import * as iam from 'aws-cdk-lib/aws-iam';
import * as lambda from 'aws-cdk-lib/aws-lambda';
import * as logs from 'aws-cdk-lib/aws-logs';
import * as sqs from 'aws-cdk-lib/aws-sqs';
import * as scheduler from 'aws-cdk-lib/aws-scheduler';
import * as sns from 'aws-cdk-lib/aws-sns';
import * as subs from 'aws-cdk-lib/aws-sns-subscriptions';
import { Construct } from 'constructs';

/**
 * The fog-gate schedule (EventBridge Scheduler, every 15 minutes)
 * and the latency alarms. The p95 limits are engineering targets (NFR-1: p95 under 5 s end to end), not safety standards.
 */
export class Ops extends Construct {
  constructor(scope: Construct, id: string, fns: { candidate: lambda.Function; targets: lambda.Function; fogGate: lambda.Function }, alertEmail?: string, failedStops?: sqs.Queue) {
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
    // Failures that the function-level Errors alarm cannot see, because the function itself succeeded:
    //  - an alert whose MQTT publish failed on every attempt (the row stays PENDING and is not delivered): log line alert_delivery_exhausted
    //  - an incident whose Step Functions workflow could not be started: log line workflow_start_failed
    //  - a stop that failed even after Lambda's one retry: a message in the FailedStops queue
    const countLogEvent = (name: string, fn: lambda.Function, evt: string, description?: string) => {
      const metricName = `${name}Count`;
      new logs.MetricFilter(this, `${name}Filter`, {
        logGroup: fn.logGroup, filterPattern: logs.FilterPattern.stringValue('$.evt', '=', evt),
        metricNamespace: 'Kohra', metricName, metricValue: '1', defaultValue: 0,
      });
      if (description) new cw.Alarm(this, `${name}Alarm`, {
        metric: new cw.Metric({ namespace: 'Kohra', metricName, statistic: 'Sum', period: Duration.minutes(5) }),
        threshold: 1, evaluationPeriods: 1, comparisonOperator: cw.ComparisonOperator.GREATER_THAN_OR_EQUAL_TO_THRESHOLD,
        treatMissingData: cw.TreatMissingData.NOT_BREACHING, alarmDescription: description,
      });
    };
    countLogEvent('AlertDeliveryExhausted', fns.targets, 'alert_delivery_exhausted', 'An alert could not be published after all retries: a driver was not warned');
    // counted but not alarmed, to stay within CloudWatch's 10 free alarms: a stop that keeps failing reaches the FailedStops queue, which alarms
    countLogEvent('WorkflowStartFailed', fns.candidate, 'workflow_start_failed');
    if (failedStops) {
      new cw.Alarm(this, 'FailedStopsAlarm', {
        metric: failedStops.metricApproximateNumberOfMessagesVisible({ period: Duration.minutes(5), statistic: 'Maximum' }),
        threshold: 1, evaluationPeriods: 1, comparisonOperator: cw.ComparisonOperator.GREATER_THAN_OR_EQUAL_TO_THRESHOLD,
        treatMissingData: cw.TreatMissingData.NOT_BREACHING, alarmDescription: 'A stop event failed even after the retry and is waiting in the FailedStops queue',
      });
    }

    // every alarm in this construct, the two latency ones included, tells the same topic
    for (const a of this.node.findAll().filter((n): n is cw.Alarm => n instanceof cw.Alarm)) {
      if (action) a.addAlarmAction(action);
    }

    // One screen that shows the whole system working, for a reviewer or a screen recording. Everything on it is a free
    // CloudWatch metric or a Logs Insights query over the structured log lines the functions write.
    const fiveMin = Duration.minutes(1);
    const lambdaMetric = (fn: lambda.Function, name: string, statistic = 'Sum') => fn.metric(name, { statistic, period: fiveMin, label: `${fn.node.id}` });
    const dash = new cw.Dashboard(this, 'Dashboard', { dashboardName: 'KohraAlert' });
    const allAlarms = this.node.findAll().filter((n): n is cw.Alarm => n instanceof cw.Alarm);
    dash.addWidgets(
      new cw.TextWidget({ width: 24, height: 2, markdown: '# Kohra Alert\nA phone stops suddenly: the phones behind it are warned. Every number below comes from the deployed stack in ap-south-1.' }),
      new cw.AlarmStatusWidget({ title: 'Alarms (all green = healthy)', alarms: allAlarms, width: 24, height: 4 }),
    );
    dash.addWidgets(
      new cw.GraphWidget({
        title: 'Stop to sound on the phone, p50 and p95 (ms)', width: 12, height: 6,
        left: [
          new cw.Metric({ namespace: 'Kohra', metricName: 'E2ELatencyMs', statistic: 'p50', period: Duration.minutes(5), label: 'stop to sound p50' }),
          new cw.Metric({ namespace: 'Kohra', metricName: 'E2ELatencyMs', statistic: 'p95', period: Duration.minutes(5), label: 'stop to sound p95' }),
          new cw.Metric({ namespace: 'Kohra', metricName: 'CloudLatencyMs', statistic: 'p95', period: Duration.minutes(5), label: 'inside AWS p95' }),
        ],
      }),
      new cw.GraphWidget({
        title: 'Messages that passed each IoT rule', width: 12, height: 6,
        left: ['kohra_pos', 'kohra_stop', 'kohra_ack'].map((r) => new cw.Metric({ namespace: 'AWS/IoT', metricName: 'TopicMatch', dimensionsMap: { RuleName: r }, statistic: 'Sum', period: fiveMin, label: r })),
      }),
    );
    dash.addWidgets(
      new cw.GraphWidget({ title: 'Function calls', width: 8, height: 6, left: [lambdaMetric(fns.candidate, 'Invocations'), lambdaMetric(fns.targets, 'Invocations'), lambdaMetric(fns.fogGate, 'Invocations')] }),
      new cw.GraphWidget({ title: 'Function errors and throttles (should stay at zero)', width: 8, height: 6, left: [lambdaMetric(fns.candidate, 'Errors'), lambdaMetric(fns.targets, 'Errors'), lambdaMetric(fns.candidate, 'Throttles'), lambdaMetric(fns.targets, 'Throttles')] }),
      new cw.GraphWidget({ title: 'Function time, p95 (ms)', width: 8, height: 6, left: [lambdaMetric(fns.candidate, 'Duration', 'p95'), lambdaMetric(fns.targets, 'Duration', 'p95')] }),
    );
    dash.addWidgets(
      new cw.LogQueryWidget({
        title: 'Latest incidents and decisions (structured log lines)', width: 24, height: 8,
        logGroupNames: [fns.candidate.logGroup.logGroupName, fns.targets.logGroup.logGroupName],
        queryString: 'fields @timestamp, evt, incidentId, level, why, candidates, sent, denied, reason | filter ispresent(evt) and evt in ["incident_created","incident_updated","incident_merged","incident_closed","stop_refused","targets_run"] and (evt != "targets_run" or sent > 0) | sort @timestamp desc | limit 25',
      }),
    );
  }
}
