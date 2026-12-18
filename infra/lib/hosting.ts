import { CfnOutput } from 'aws-cdk-lib';
import * as amplify from 'aws-cdk-lib/aws-amplify';
import { Construct } from 'constructs';

/** Amplify Hosting for the operator dashboard (manual deploys of the Vite build; see scripts/deploy_dashboard.py). */
export class Hosting extends Construct {
  constructor(scope: Construct, id: string) {
    super(scope, id);
    const app = new amplify.CfnApp(this, 'Dashboard', { name: 'kohra-alert-dashboard' });
    new amplify.CfnBranch(this, 'Main', { appId: app.attrAppId, branchName: 'main', stage: 'PRODUCTION' });
    new CfnOutput(this, 'AmplifyAppId', { value: app.attrAppId });
  }
}
