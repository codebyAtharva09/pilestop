import * as fs from 'fs';
import * as path from 'path';
import { AssetHashType, BundlingOutput, DockerImage, Duration, RemovalPolicy } from 'aws-cdk-lib';
import * as lambda from 'aws-cdk-lib/aws-lambda';
import * as logs from 'aws-cdk-lib/aws-logs';
import { Construct } from 'constructs';
import { Data } from './data';

const REPO = path.join(__dirname, '..', '..');

/** Bundle one TypeScript Lambda with esbuild on this machine (no Docker), plus the corridor files and thresholds. */
function bundled(entry: string): lambda.Code {
  return lambda.Code.fromAsset(REPO, {
    exclude: ['node_modules', 'infra', 'android', 'cdk.out', '.git'],
    // Each function must be its OWN asset. All four read the same folder and CDK ignores the tryBundle function
    // when it fingerprints an asset, so without these two lines every Lambda was shipped the first bundle built
    // (candidate): the workflow and the fog gate then ran the wrong code.
    assetHashType: AssetHashType.OUTPUT,
    bundling: {
      environment: { ENTRY: entry },
      image: DockerImage.fromRegistry('public.ecr.aws/docker/library/node:22'), // only used if local bundling is impossible
      outputType: BundlingOutput.NOT_ARCHIVED,
      local: {
        tryBundle(outputDir: string) {
          // eslint-disable-next-line @typescript-eslint/no-var-requires
          const { buildSync } = require('esbuild');
          buildSync({
            entryPoints: [path.join(REPO, entry)], bundle: true, platform: 'node', target: 'node22', format: 'cjs',
            outfile: path.join(outputDir, 'index.js'), external: ['@aws-sdk/*'], // the AWS SDK v3 is in the Node 22 runtime
            logLevel: 'warning',
          });
          fs.cpSync(path.join(REPO, 'data', 'corridors'), path.join(outputDir, 'corridors'), { recursive: true });
          fs.copyFileSync(path.join(REPO, 'shared', 'config', 'defaults.json'), path.join(outputDir, 'defaults.json'));
          // the Cedar policies and the open-source Cedar engine, for POLICY_ENGINE=local (cedar-local.ts)
          fs.cpSync(path.join(REPO, 'policies'), path.join(outputDir, 'policies'), { recursive: true, filter: (p) => !p.includes(`${path.sep}test`) });
          const wasm = path.join(path.dirname(require.resolve('@cedar-policy/cedar-wasm/nodejs')), 'cedar_wasm_bg.wasm');
          fs.copyFileSync(wasm, path.join(outputDir, 'cedar_wasm_bg.wasm'));
          return true;
        },
      },
    },
  });
}

/** The three Lambdas of the alert path (TRD 6.1, 6.2, 6.6) and two small read-only ones (public API, hourly archive). Each gets only the tables and APIs it uses. */
export class Functions extends Construct {
  readonly candidate: lambda.Function;
  readonly targets: lambda.Function;
  readonly fogGate: lambda.Function;
  readonly api: lambda.Function;
  readonly archive: lambda.Function;

  constructor(scope: Construct, id: string, data: Data, shared: Record<string, string>) {
    super(scope, id);
    const env = {
      ...shared,
      CORRIDOR_DIR: '/var/task/corridors',
      KOHRA_DEFAULTS: '/var/task/defaults.json',
      POLICY_DIR: '/var/task/policies',
      TABLE_POSITIONS: data.positions.tableName,
      TABLE_INCIDENTS: data.incidents.tableName,
      TABLE_ALERTS_SENT: data.alertsSent.tableName,
      TABLE_DECISIONS: data.decisions.tableName,
      TABLE_FOG_GATE: data.fogGate.tableName,
    };
    const make = (name: string, entry: string, timeoutS: number) =>
      new lambda.Function(this, name, {
        runtime: lambda.Runtime.NODEJS_22_X,
        handler: 'index.handler',
        code: bundled(entry),
        timeout: Duration.seconds(timeoutS),
        memorySize: 512,
        environment: env,
        logGroup: new logs.LogGroup(this, `${name}Logs`, { retention: logs.RetentionDays.ONE_MONTH, removalPolicy: RemovalPolicy.DESTROY }),
      });

    this.candidate = make('Candidate', 'lambdas/candidate/handler.ts', 20);
    this.targets = make('Targets', 'lambdas/targets/handler.ts', 30);
    this.fogGate = make('FogGate', 'lambdas/fog-gate/handler.ts', 30);
    this.api = make('Api', 'lambdas/api/handler.ts', 10);
    this.archive = make('Archive', 'lambdas/archive/handler.ts', 60);

    // candidate and targets read and write incidents, alerts and decisions, and read positions
    for (const fn of [this.candidate, this.targets]) {
      data.incidents.grantReadWriteData(fn);
      data.alertsSent.grantReadWriteData(fn);
      data.decisions.grantWriteData(fn);
      data.positions.grantReadData(fn);
    }
    data.fogGate.grantWriteData(this.fogGate);
    // read only: the public view and the archive can look, never change
    data.decisions.grantReadData(this.api);
    data.incidents.grantReadData(this.api);
    data.fogGate.grantReadData(this.api);
    data.decisions.grantReadData(this.archive);
  }
}
