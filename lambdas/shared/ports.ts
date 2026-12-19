import type { Fix, Level } from './types';
import type { CedarContext, AuthResult } from './decisions';
import type { Repo } from './repo';

export type SnapResult = { lat: number; lon: number; confidencePct: number };

/** Amazon Location Routes SnapToRoads. Called only for a stop candidate and for its candidate recipients. */
export interface SnapClient {
  snap(trace: Fix[], mode: 'Car' | 'Truck', timeoutMs: number): Promise<SnapResult>;
}

export interface WorkflowStarter {
  /**
   * Start the Step Functions run for an incident. The execution name is the incident id. For a STANDARD workflow, AWS documents that a
   * repeated StartExecution with the same name and the same input returns the existing execution instead of starting another (and
   * a different input is rejected as ExecutionAlreadyExists, which is handled). That is AWS's documented behaviour; it has not been
   * confirmed against the live stack by this project.
   */
  start(incidentId: string): Promise<string | undefined>;
}

export interface IotPublisher {
  publish(topic: string, payload: object, opts?: { qos?: 0 | 1; retain?: boolean }): Promise<void>;
}

export type AuthRequest = { deviceId: string; incidentId: string; context: CedarContext };

/** Amazon Verified Permissions BatchIsAuthorized (chunks of up to 30), one result per request, in order. */
export interface Authorizer {
  batchIsAuthorized(requests: AuthRequest[], timeoutMs: number): Promise<AuthResult[]>;
}

export type Deps = {
  repo: Repo;
  snap: SnapClient;
  workflow: WorkflowStarter;
  iot: IotPublisher;
  authorizer: Authorizer;
  now: () => number;
  newId: () => string;
  /**
   * Emergency switch (env SNAP_MODE). 'required' (default): every stop and every candidate is snapped with
   * SnapToRoads and any failure refuses. 'off': use only our own corridor projection (still 12 m / 30 degrees,
   * still refuses AMBIGUOUS) with match confidence 100; every decision made this way records snap: 'off'.
   * Use it only if SnapToRoads is unavailable in the account, and say so in the video and README.
   */
  snapMode?: 'required' | 'off';
  /**
   * A stop or SOS is accepted only from a phone with a fresh position (under a minute old, same mode) within 300 m of it.
   * This stops a single forged message from an identity that never reported anything. It does not stop a determined
   * attacker who also forges positions: that needs device attestation or signed-in accounts (README, known limits).
   */
  requireRecentPosition?: boolean;
  /** Override for the targeting call made by `candidate` (tests count the calls). */
  runTargets?: (incidentId: string) => Promise<unknown>;
};

export type Clip = { level: Level; bucket: number };
