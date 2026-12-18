import * as fs from 'fs';
import * as path from 'path';

// Verified Permissions policy ids are generated at deploy time. In tests the id is the policy file name.
const dir = path.join(__dirname, '..', '..', 'policies');
const names = Object.fromEntries(
  fs.readdirSync(dir).filter((f) => f.endsWith('.cedar')).map((f) => {
    const id = f.replace('.cedar', '');
    return [id, id === 'permit' ? 'P-PERMIT' : id.toUpperCase()];
  }),
);
process.env.POLICY_NAMES = JSON.stringify(names);
// the functions log one JSON line per event; keep the test output clean (the logging tests turn it back on)
process.env.KOHRA_QUIET = '1';
