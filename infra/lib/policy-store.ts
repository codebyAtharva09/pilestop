import * as fs from 'fs';
import * as path from 'path';
import { Fn } from 'aws-cdk-lib';
import * as iam from 'aws-cdk-lib/aws-iam';
import * as avp from 'aws-cdk-lib/aws-verifiedpermissions';
import { Construct } from 'constructs';

const DIR = path.join(__dirname, '..', '..', 'policies');

/** policies/f-duplicate.cedar -> "F-DUPLICATE"; policies/permit.cedar -> "P-PERMIT" */
export const policyName = (file: string): string => (file === 'permit' ? 'P-PERMIT' : file.toUpperCase());

/**
 * Amazon Verified Permissions: the refusal gate (TRD 6.5). One static policy per file in policies/: the permit
 * plus seven forbids, so the policy that caused a DENY names the reason. Default deny; validated strictly against
 * the schema. The policy ids are generated at deploy time, so the stack passes the id -> F-... map to the Lambdas.
 */
export class PolicyStore extends Construct {
  readonly store: avp.CfnPolicyStore;
  /** a JSON string built at deploy time: {"<policyId>":"P-PERMIT", "<policyId>":"F-DUPLICATE", ...} */
  readonly policyNames: string;
  readonly policyCount: number;

  constructor(scope: Construct, id: string) {
    super(scope, id);
    this.store = new avp.CfnPolicyStore(this, 'Store', {
      validationSettings: { mode: 'STRICT' },
      schema: { cedarJson: fs.readFileSync(path.join(DIR, 'schema.cedarschema.json'), 'utf-8') },
      description: 'Kohra Alert: may this phone be alerted about this incident?',
    });
    const files = fs.readdirSync(DIR).filter((f) => f.endsWith('.cedar')).map((f) => f.replace('.cedar', '')).sort();
    const pieces: string[] = [];
    files.forEach((file, i) => {
      const statement = fs.readFileSync(path.join(DIR, `${file}.cedar`), 'utf-8')
        .split('\n').filter((l) => !l.trim().startsWith('//')).join('\n').trim();
      const policy = new avp.CfnPolicy(this, `Policy-${file}`, {
        policyStoreId: this.store.attrPolicyStoreId,
        definition: { static: { statement, description: policyName(file) } },
      });
      pieces.push(i === 0 ? '{"' : ',"', policy.attrPolicyId, `":"${policyName(file)}"`);
    });
    pieces.push('}');
    this.policyCount = files.length;
    this.policyNames = Fn.join('', pieces);
  }

  grantCheck(grantee: iam.IGrantable): void {
    iam.Grant.addToPrincipal({ grantee, actions: ['verifiedpermissions:IsAuthorized', 'verifiedpermissions:BatchIsAuthorized'], resourceArns: [this.store.attrArn] });
  }
}
