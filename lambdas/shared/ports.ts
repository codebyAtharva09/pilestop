import type { Fix, Level } from './types';
import type { CedarContext, AuthResult } from './decisions';
import type { Repo } from './repo';

export type SnapResult = { lat: number; lon: number; confidencePct: number };

/** Amazon Location Routes SnapToRoads. Called only for a stop candidate and for its candidate recipients. */
export interface SnapClient {
  snap(trace: Fix[], mode: 'Car' | 'Truck', timeoutMs: number): Promise<SnapResult>;
}

export interface WorkflowStarter {
  /** Start the Step Functions run for an incident; the execution name is the incident id so it cannot start twice. */
  start(incidentId: string): Promise<string | undefined>;
}

export interface EventPublisher {
  /** EventBridge bus "kohra". */
  put(detailType: string, detail: Record<string, unknown>): Promise<void>;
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
  events: EventPublisher;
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
  /** Optional: send each decision to the dashboard (kohra/dash/decisions). Best effort, never blocks an alert. */
  dash?: (decision: Record<string, unknown>) => Promise<void>;
  /** Override for the targeting call made by `candidate` (tests count the calls). */
  runTargets?: (incidentId: string) => Promise<unknown>;
};

export type Clip = { level: Level; bucket: number };
