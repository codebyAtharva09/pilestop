/** Message and record shapes. Field names match shared/schemas (TRD 4.2) and the DynamoDB tables (TRD 5). */

export type Fix = { ts: number; lat: number; lon: number; speedKmh: number; headingDeg: number | null; accM?: number };

export type StopEvent = {
  eventId: string;
  deviceId: string;
  type: 'STOP' | 'SOS';
  t0: number;
  lat: number;
  lon: number;
  accM: number;
  fixAgeMs: number;
  trace: Fix[];
  rule?: 'DROP_4S' | 'HOLD_10S';
  replay: boolean;
};

export type Position = {
  deviceId: string;
  ts: number;
  lat: number;
  lon: number;
  accM: number;
  speedKmh: number;
  headingDeg: number | null;
  geohash5: string;
  corridorHint?: string | null;
  fogDrive: boolean;
  /** epoch ms when the driver last tapped "Report fog here" (the phone stops sending it after 30 min); absent if never */
  fogReportedAt?: number;
  /** where that report was made (the phone may have moved since) */
  fogReportLat?: number;
  fogReportLon?: number;
  vehicleType: string;
  recent: Fix[];
  expiresAt: number;
  replay: boolean;
};

export type Level = 'POSSIBLE' | 'CONFIRMED';
export type CorridorId = 'dme-nuh' | 'yew-mathura';
export type Dir = 'N' | 'S';

export type Incident = {
  incidentId: string;
  /** e.g. "dme-nuh#S": the corridor and the direction of travel (GSI1 partition key) */
  corridorDir: string;
  chainageM: number;
  lat: number;
  lon: number;
  /** road-agnostic incidents only (corridorDir starts with "free#"): the stopped vehicle's direction of travel, degrees */
  heading?: number;
  level: Level;
  status: 'OPEN' | 'CLOSED';
  stoppedDevices: string[];
  sos: boolean;
  t0First: number;
  t0Confirm?: number;
  executionArn?: string;
  version: number;
  replay: boolean;
  createdAt: number;
  /** epoch ms: when the backend received the event that set the current level (t1) and updated the incident (t2) */
  t1?: number;
  t2?: number;
  /** the stopped phone's GPS quality, for the Cedar F-SOURCE-GPS rule */
  sourceAccM?: number;
  sourceFixAgeMs?: number;
  /** epoch seconds, DynamoDB TTL (7 days) */
  expiresAt: number;
};

export type Decision = {
  incidentId: string;
  /** "<ts>#<deviceId>" */
  tsDevice: string;
  decision: 'ALLOW' | 'DENY';
  determiningPolicies: string[];
  context: Record<string, unknown>;
  expiresAt: number;
};

/**
 * The outbox row for one alert. `status` PENDING means the row was written but the MQTT publish has not succeeded yet, so a later
 * run retries it with the SAME alertId. SENT means the publish succeeded. A row without `status` (written before this field
 * existed) counts as SENT. `leaseUntil` stops two workers retrying the same row at once; `attempts` caps the retries.
 */
export type AlertSent = {
  incidentId: string; deviceId: string; alertId: string; level: Level; t3: number; expiresAt: number;
  status?: 'PENDING' | 'SENT'; attempts?: number; leaseUntil?: number;
};

export type Alert = {
  alertId: string;
  incidentId: string;
  level: Level;
  distanceBucketM: 500 | 1000 | 2000 | 3000;
  clipId: string;
  t0: number;
  t1: number;
  t2: number;
  t3: number;
  expiresAt: number;
  replay: boolean;
  /** distinct vehicles near the stop that reported fog in the last 30 minutes. Says nothing about why anyone stopped. */
  fogReports?: number;
  /** where the vehicles are stopped (the incident's position, rounded to about 1 m), so the phone can show a live distance that shrinks as it approaches */
  hazardLat?: number;
  hazardLon?: number;
};
