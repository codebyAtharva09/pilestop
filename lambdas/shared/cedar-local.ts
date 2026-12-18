import * as fs from 'fs';
import * as path from 'path';
import type { AuthResult } from './decisions';
import type { Authorizer, AuthRequest } from './ports';

/**
 * The same Cedar policies, evaluated with the open-source Cedar engine (cedar-wasm) inside the Lambda.
 *
 * Why this exists: Amazon Verified Permissions needs a service subscription that a new Free-plan account does not
 * have ("The AWS Access Key Id needs a subscription for the service"). Cedar itself is an AWS open-source project
 * (it is on the Winter Hacks list of AWS tools), so the decision logic, the policy files and the fail-closed
 * behaviour stay exactly the same; only the place they run changes. Deploy with `-c policyEngine=local`.
 *
 * Fails closed: if the policies or the schema cannot be loaded or do not validate strictly, every call throws and
 * the caller records F-UNAVAILABLE. Policy ids are returned as their F-... names.
 */
// eslint-disable-next-line @typescript-eslint/no-var-requires
const cedar = require('@cedar-policy/cedar-wasm/nodejs');

const DEFAULT_DIR = process.env.POLICY_DIR ?? path.join(__dirname, '..', '..', 'policies');
export const policyName = (file: string): string => (file === 'permit' ? 'P-PERMIT' : file.toUpperCase());

type Loaded = { policies: Record<string, string>; schema: unknown };

export class LocalCedarAuthorizer implements Authorizer {
  private loaded?: Loaded;

  constructor(private dir: string = DEFAULT_DIR) {}

  private load(): Loaded {
    if (this.loaded) return this.loaded;
    const files = fs.readdirSync(this.dir).filter((f) => f.endsWith('.cedar')).sort();
    if (files.length === 0) throw new Error(`no Cedar policies in ${this.dir}`);
    const policies = Object.fromEntries(files.map((f) => [policyName(f.replace('.cedar', '')), fs.readFileSync(path.join(this.dir, f), 'utf-8')]));
    const schema = JSON.parse(fs.readFileSync(path.join(this.dir, 'schema.cedarschema.json'), 'utf-8'));
    const v = cedar.validate({ validationSettings: { mode: 'strict' }, schema, policies: { staticPolicies: policies } });
    if (v.type !== 'success' || (v.validationErrors ?? []).length > 0) throw new Error('Cedar policies do not validate against the schema');
    this.loaded = { policies, schema };
    return this.loaded;
  }

  async batchIsAuthorized(requests: AuthRequest[]): Promise<AuthResult[]> {
    const { policies, schema } = this.load();
    return requests.map((r) => {
      const out = cedar.isAuthorized({
        principal: { type: 'Kohra::Device', id: r.deviceId },
        action: { type: 'Kohra::Action', id: 'SendAlert' },
        resource: { type: 'Kohra::Incident', id: r.incidentId },
        context: r.context, policies: { staticPolicies: policies }, entities: [], schema,
      });
      if (out.type !== 'success' || out.response.diagnostics.errors.length > 0) throw new Error('Cedar evaluation failed');
      return { decision: String(out.response.decision).toUpperCase(), determiningPolicies: out.response.diagnostics.reason.map((policyId: string) => ({ policyId })) };
    });
  }
}
