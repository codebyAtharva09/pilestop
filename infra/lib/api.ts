import { CfnOutput, Duration, RemovalPolicy } from 'aws-cdk-lib';
import * as apigw from 'aws-cdk-lib/aws-apigatewayv2';
import * as integrations from 'aws-cdk-lib/aws-apigatewayv2-integrations';
import * as iam from 'aws-cdk-lib/aws-iam';
import * as lambda from 'aws-cdk-lib/aws-lambda';
import * as s3 from 'aws-cdk-lib/aws-s3';
import * as scheduler from 'aws-cdk-lib/aws-scheduler';
import { Construct } from 'constructs';

/**
 * Two small, read-only extras around the alert path, neither of which can change an alert:
 *  - an S3 bucket that receives the decision log once an hour (files deleted after 7 days, like the table), and
 *  - a public HTTP API (API Gateway) with the fog forecast, the latest decisions and the incidents, throttled.
 */
export class PublicView extends Construct {
  constructor(scope: Construct, id: string, fns: { api: lambda.IFunction; archive: lambda.Function }) {
    super(scope, id);

    const bucket = new s3.Bucket(this, 'Archive', {
      blockPublicAccess: s3.BlockPublicAccess.BLOCK_ALL,
      encryption: s3.BucketEncryption.S3_MANAGED,
      enforceSSL: true,
      lifecycleRules: [{ expiration: Duration.days(7) }],
      removalPolicy: RemovalPolicy.DESTROY,
      autoDeleteObjects: true,
    });
    bucket.grantPut(fns.archive);
    fns.archive.addEnvironment('ARCHIVE_BUCKET', bucket.bucketName);

    const role = new iam.Role(this, 'ArchiveSchedulerRole', { assumedBy: new iam.ServicePrincipal('scheduler.amazonaws.com') });
    fns.archive.grantInvoke(role);
    new scheduler.CfnSchedule(this, 'ArchiveSchedule', {
      scheduleExpression: 'cron(5 * * * ? *)',           // five past every hour, for the hour that just ended
      flexibleTimeWindow: { mode: 'OFF' },
      target: { arn: fns.archive.functionArn, roleArn: role.roleArn },
      description: 'Copies the previous hour of the decision log to S3',
    });

    const api = new apigw.HttpApi(this, 'Api', { apiName: 'kohra-alert-public', createDefaultStage: false });
    const integration = new integrations.HttpLambdaIntegration('ApiIntegration', fns.api);
    for (const path of ['/status', '/decisions', '/incidents']) {
      api.addRoutes({ path, methods: [apigw.HttpMethod.GET], integration });
    }
    // a small rate limit: the page is for reviewers, and a flood must not turn into a bill
    new apigw.HttpStage(this, 'Stage', { httpApi: api, stageName: '$default', autoDeploy: true, throttle: { rateLimit: 5, burstLimit: 10 } });

    new CfnOutput(this, 'ApiUrl', { value: api.apiEndpoint });
    new CfnOutput(this, 'ArchiveBucketName', { value: bucket.bucketName });
  }
}
