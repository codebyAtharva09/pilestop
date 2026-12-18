#!/usr/bin/env node
import { App } from 'aws-cdk-lib';
import { KohraStack } from '../lib/kohra-stack';

const app = new App();
new KohraStack(app, 'KohraAlert', {
  env: { account: process.env.CDK_DEFAULT_ACCOUNT, region: process.env.CDK_DEFAULT_REGION ?? 'ap-south-1' },
  description: 'Kohra Alert: fog pile-up warning (Winter Hacks)',
});
