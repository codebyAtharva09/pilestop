import * as fs from 'fs';
import * as path from 'path';
import * as iam from 'aws-cdk-lib/aws-iam';
import * as avp from 'aws-cdk-lib/aws-verifiedpermissions';
import { Construct } from 'constructs';

const POLICY_DIR = path.join(__dirname, '..', '..', 'policy');

/** Split policy/kohra.cedar into its statements (one CfnPolicy each), comments removed. */
export function splitCedar(text: string): string[] {
  const stripped = text
    .split('\n')
    .filter((l) => !l.trim().startsWith('//'))
    .join('\n');
  return stripped
    .split(/\n(?=(?:permit|forbid)\s*\()/)
    .map((s) => s.trim())
    .filter((s) => s.length > 0);
}

/**
 * Amazon Verified Permissions policy gate. The Cedar policy and schema live in policy/
 * (checked against the real Cedar engine in backend/tests/test_policy.py). Default deny.
 */
export class PolicyStore extends Construct {
  readonly store: avp.CfnPolicyStore;

  constructor(scope: Construct, id: string) {
    super(scope, id);
    const schema = fs.readFileSync(path.join(POLICY_DIR, 'kohra.cedarschema.json'), 'utf-8');
    this.store = new avp.CfnPolicyStore(this, 'Store', {
      validationSettings: { mode: 'STRICT' },
      schema: { cedarJson: schema },
      description: 'Kohra Alert: who may be alerted, and when',
    });
    splitCedar(fs.readFileSync(path.join(POLICY_DIR, 'kohra.cedar'), 'utf-8')).forEach((statement, i) => {
      new avp.CfnPolicy(this, `Policy${i}`, {
        policyStoreId: this.store.attrPolicyStoreId,
        definition: { static: { statement, description: `kohra.cedar statement ${i + 1}` } },
      });
    });
  }

  grantCheck(grantee: iam.IGrantable): void {
    iam.Grant.addToPrincipal({
      grantee,
      actions: ['verifiedpermissions:IsAuthorized'],
      resourceArns: [this.store.attrArn],
    });
  }
}
