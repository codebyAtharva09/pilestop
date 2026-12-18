import * as fs from 'fs';
import * as path from 'path';

/** Thresholds from shared/config/defaults.json (the single source of truth, TRD 7.3 and Global Constraints). */
export type Defaults = {
  preSpeedKmh: number; preHoldS: number; dropToKmh: number; dropWithinS: number; holdFromKmh: number; holdToKmh: number;
  holdS: number; maxAccM: number; maxFixAgeS: number; consecutiveGoodFixes: number; exclusionRadiusM: number;
  cooldownS: number; confirmRadiusM: number; confirmWindowS: number; possibleTthS: number; confirmedTthS: number;
  speedFloorKmh: number; candidateRangeM: number; carriagewayMaxDistM: number; maxHeadingDeltaDeg: number;
  minMatchConfidencePct: number; possibleTimeoutS: number; maxIncidentS: number; closeSpeedKmh: number;
  alertTtlS: number; avpTimeoutMs: number; positionTtlS: number;
};

const CANDIDATES = [
  process.env.KOHRA_DEFAULTS,
  path.join(__dirname, '..', '..', 'shared', 'config', 'defaults.json'),
  path.join(__dirname, 'defaults.json'), // copied next to the bundle by the CDK build
].filter((p): p is string => !!p);

export function loadDefaults(): Defaults {
  for (const p of CANDIDATES) if (fs.existsSync(p)) return JSON.parse(fs.readFileSync(p, 'utf-8')) as Defaults;
  throw new Error('defaults.json not found');
}

export const DEFAULTS: Defaults = loadDefaults();

/** Incident and decision logs live 7 days (TRD 5); positions 5 minutes (DEFAULTS.positionTtlS). */
export const INCIDENT_TTL_S = 7 * 24 * 3600;
