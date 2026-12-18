import type { Level } from './types';

/** The Cedar context (TRD 6.5). Cedar has no floats, so every number is an integer. */
export type CedarContext = {
  level: Level;
  timeToHazardS: number;
  upstreamDistanceM: number;
  sourceAccuracyM: number;
  sourceFixAgeS: number;
  recipientAccuracyM: number;
  recipientFixAgeS: number;
  matchConfidencePct: number;
  headingDeltaDeg: number;
  sameCarriageway: boolean;
  upstream: boolean;
  ambiguous: boolean;
  insideCorridor: boolean;
  fogDriveOn: boolean;
  alreadyAlerted: boolean;
};

export type ContextInput = {
  level: Level;
  timeToHazardS: number;
  upstreamDistanceM: number;
  sourceAccM: number;
  sourceFixAgeMs: number;
  recipientAccM: number;
  recipientFixAgeMs: number;
  matchConfidencePct: number;
  headingDeltaDeg: number;
  sameCarriageway: boolean;
  upstream: boolean;
  ambiguous: boolean;
  insideCorridor: boolean;
  fogDriveOn: boolean;
  alreadyAlerted: boolean;
};

const int = (x: number) => Math.round(x);

export function buildContext(i: ContextInput): CedarContext {
  return {
    level: i.level,
    timeToHazardS: int(i.timeToHazardS),
    upstreamDistanceM: int(i.upstreamDistanceM),
    sourceAccuracyM: int(i.sourceAccM),
    sourceFixAgeS: int(i.sourceFixAgeMs / 1000),
    recipientAccuracyM: int(i.recipientAccM),
    recipientFixAgeS: int(i.recipientFixAgeMs / 1000),
    matchConfidencePct: int(i.matchConfidencePct),
    headingDeltaDeg: int(i.headingDeltaDeg),
    sameCarriageway: i.sameCarriageway,
    upstream: i.upstream,
    ambiguous: i.ambiguous,
    insideCorridor: i.insideCorridor,
    fogDriveOn: i.fogDriveOn,
    alreadyAlerted: i.alreadyAlerted,
  };
}

/** Verified Permissions policy ids are generated at deploy time; the CDK passes id -> F-... name in POLICY_NAMES. */
export const POLICY_NAMES: Record<string, string> = JSON.parse(process.env.POLICY_NAMES ?? '{}');

/** The part of a BatchIsAuthorized result we use. */
export type AuthResult = { decision?: string; determiningPolicies?: { policyId?: string }[] };

/**
 * Reduce an authorization result to ALLOW or DENY plus the policy names that decided it.
 * Anything that is not an explicit ALLOW is DENY (fail closed). An ALLOW is decided by P-PERMIT.
 */
export function decide(result: AuthResult, names: Record<string, string> = POLICY_NAMES): { decision: 'ALLOW' | 'DENY'; reasons: string[] } {
  const reasons = (result.determiningPolicies ?? []).map((p) => names[p.policyId ?? ''] ?? p.policyId ?? 'UNKNOWN');
  return { decision: String(result.decision).toUpperCase() === 'ALLOW' ? 'ALLOW' : 'DENY', reasons };
}

/** Reason recorded when snapping, projection or Verified Permissions fails or times out. */
export const F_UNAVAILABLE = 'F-UNAVAILABLE';
