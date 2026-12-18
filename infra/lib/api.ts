import { CfnOutput } from 'aws-cdk-lib';
import * as apigw from 'aws-cdk-lib/aws-apigatewayv2';
import { HttpLambdaIntegration } from 'aws-cdk-lib/aws-apigatewayv2-integrations';
import * as amplify from 'aws-cdk-lib/aws-amplify';
import * as lambda from 'aws-cdk-lib/aws-lambda';
import { Construct } from 'constructs';

/**
 * HTTP API: the dashboard's read-only endpoints and phone registration.
 * Plan B for messaging (if IoT Core sign-in stalls) is an API Gateway WebSocket API
 * with the same Lambdas; it is not built here.
 */
export class Web extends Construct {
  readonly apiUrl: string;
  readonly amplifyAppId: string;

  constructor(scope: Construct, id: string, fns: { api: lambda.IFunction; register: lambda.IFunction }) {
    super(scope, id);
    const api = new apigw.HttpApi(this, 'Http', {
      corsPreflight: {
        allowOrigins: ['*'],
        allowMethods: [apigw.CorsHttpMethod.GET, apigw.CorsHttpMethod.POST, apigw.CorsHttpMethod.OPTIONS],
        allowHeaders: ['content-type'],
      },
    });
    const read = new HttpLambdaIntegration('Read', fns.api);
    for (const p of ['incidents', 'alerts', 'refusals', 'fog', 'latency', 'health']) {
      api.addRoutes({ path: `/${p}`, methods: [apigw.HttpMethod.GET], integration: read });
    }
    api.addRoutes({
      path: '/register',
      methods: [apigw.HttpMethod.POST],
      integration: new HttpLambdaIntegration('Register', fns.register),
    });
    this.apiUrl = api.apiEndpoint;

    // Dashboard hosting: Amplify app with manual deploys (dashboard/deploy.ps1).
    const app = new amplify.CfnApp(this, 'Dashboard', { name: 'kohra-alert-dashboard' });
    new amplify.CfnBranch(this, 'Main', { appId: app.attrAppId, branchName: 'main', stage: 'PRODUCTION' });
    this.amplifyAppId = app.attrAppId;

    new CfnOutput(this, 'ApiUrl', { value: this.apiUrl });
    new CfnOutput(this, 'AmplifyAppId', { value: app.attrAppId });
  }
}
