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
  /** Optional: send each decision to the dashboard (kohra/dash/decisions). Best effort, never blocks an alert. */
  dash?: (decision: Record<string, unknown>) => Promise<void>;
  /** Override for the targeting call made by `candidate` (tests count the calls). */
  runTargets?: (incidentId: string) => Promise<unknown>;
};

export type Clip = { level: Level; bucket: number };
