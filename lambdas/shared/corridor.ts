import * as fs from 'fs';
import * as path from 'path';
import { DEFAULTS } from './config';
import { angleDiffDeg, bearingDeg, haversineM, snapToLine } from './geo';
import type { CorridorId, Dir, Fix } from './types';

export type Line = { pts: [number, number][]; chainageM: number[] };
export type ExclusionPoint = { kind: 'toll' | 'fuel' | 'rest'; lat: number; lon: number };

/** One supported stretch: one line per direction of travel (one-way carriageways), plus service roads. */
export type Corridor = { id: string; N: Line; S: Line; service: Line[]; exclusions: ExclusionPoint[] };

export type Projection = {
  status: 'ON' | 'AMBIGUOUS' | 'OUTSIDE';
  dir?: Dir;
  chainageM?: number;
  distToLineM?: number;
  headingDeltaDeg?: number;
};

export type ProjectInput = { lat: number; lon: number; headingDeg: number | null; recent?: Fix[] };

type Feature = { geometry: { type: string; coordinates: number[][] | number[] }; properties: Record<string, unknown> };

const CORRIDOR_DIR = process.env.CORRIDOR_DIR ?? path.join(__dirname, '..', '..', 'data', 'corridors');
export const CORRIDOR_IDS: CorridorId[] = ['dme-nuh', 'yew-mathura'];

function toLine(f: Feature): Line {
  const coords = f.geometry.coordinates as number[][];
  const pts = coords.map(([lon, lat]) => [lat, lon] as [number, number]);
  let chainageM = f.properties.chainageM as number[] | undefined;
  if (!chainageM) {
    chainageM = [0];
    for (let i = 1; i < pts.length; i++) chainageM.push(chainageM[i - 1] + haversineM(pts[i - 1][0], pts[i - 1][1], pts[i][0], pts[i][1]));
  }
  return { pts, chainageM };
}

/** Build a corridor from parsed GeoJSON (used by loadCorridor and by tests). */
export function corridorFromGeoJson(id: string, corridor: { features: Feature[] }, exclusions?: { features: Feature[] }): Corridor {
  const dirs: Partial<Record<Dir, Line>> = {};
  const service: Line[] = [];
  for (const f of corridor.features) {
    if (f.geometry.type !== 'LineString') continue;
    if (f.properties.kind === 'service') service.push(toLine(f));
    else if (f.properties.dir === 'N' || f.properties.dir === 'S') dirs[f.properties.dir as Dir] = toLine(f);
  }
  if (!dirs.N || !dirs.S) throw new Error(`corridor ${id} needs exactly one N and one S line`);
  const ex: ExclusionPoint[] = (exclusions?.features ?? [])
    .filter((f) => f.geometry.type === 'Point')
    .map((f) => {
      const [lon, lat] = f.geometry.coordinates as number[];
      return { kind: (f.properties.kind as ExclusionPoint['kind']) ?? 'toll', lat, lon };
    });
  return { id, N: dirs.N, S: dirs.S, service, exclusions: ex };
}

const cache = new Map<string, Corridor>();

/** Test hook: use a prepared corridor instead of reading the GeoJSON files. */
export function registerCorridor(id: string, c: Corridor): void {
  cache.set(id, c);
}

/** Load data/corridors/{id}.geojson and {id}.exclusions.geojson (bundled with the Lambda as an asset). */
export function loadCorridor(id: string): Corridor {
  const hit = cache.get(id);
  if (hit) return hit;
  const read = (name: string) => JSON.parse(fs.readFileSync(path.join(CORRIDOR_DIR, name), 'utf-8'));
  const exPath = path.join(CORRIDOR_DIR, `${id}.exclusions.geojson`);
  const c = corridorFromGeoJson(id, read(`${id}.geojson`), fs.existsSync(exPath) ? read(`${id}.exclusions.geojson`) : undefined);
  cache.set(id, c);
  return c;
}

/**
 * Heading to use for a point, best evidence first:
 *  1. the GPS heading of the point itself;
 *  2. the newest GPS heading in the recent trace. A vehicle that has stopped (an SOS comes from one) has no GPS
 *     heading under 5 km/h, but the fixes just before it stopped do. GPS wobble while standing still must not be
 *     read as movement, so this comes before any position-based guess;
 *  3. the bearing between the newest two recent positions that are at least 2 m apart (slow movement, no GPS heading).
 * With none of these there is no usable heading.
 */
export function workingHeading(p: ProjectInput): number | null {
  if (p.headingDeg !== null && p.headingDeg !== undefined) return p.headingDeg;
  const r = [...(p.recent ?? [])].sort((a, b) => a.ts - b.ts);
  if (r.length === 0) return null;
  const gps = [...r].reverse().find((f) => f.headingDeg !== null && f.headingDeg !== undefined);
  if (gps) return gps.headingDeg as number;
  const pts = [...r, { lat: p.lat, lon: p.lon }];
  for (let i = pts.length - 1; i >= 1; i--) {
    if (haversineM(pts[i - 1].lat, pts[i - 1].lon, pts[i].lat, pts[i].lon) >= 2) return bearingDeg(pts[i - 1].lat, pts[i - 1].lon, pts[i].lat, pts[i].lon);
  }
  return null;
}

/**
 * Classify a point against a corridor (TRD 6.4):
 *  - ON         within carriagewayMaxDistM (12 m) of exactly one direction's line, heading within 30 deg of it
 *  - AMBIGUOUS  within 12 m of a service road, or of both lines, or heading unusable or against the line
 *  - OUTSIDE    more than 12 m from every line
 * Chainage increases in the direction of travel for both directions.
 */
export function project(c: Corridor, p: ProjectInput): Projection {
  const max = DEFAULTS.carriagewayMaxDistM;
  const near = (['N', 'S'] as Dir[])
    .map((dir) => ({ dir, snap: snapToLine(p.lat, p.lon, c[dir].pts, c[dir].chainageM) }))
    .filter((x) => x.snap.distM <= max);
  const onService = c.service.some((l) => snapToLine(p.lat, p.lon, l.pts, l.chainageM).distM <= max);
  if (near.length === 0) return { status: onService ? 'AMBIGUOUS' : 'OUTSIDE' };

  near.sort((a, b) => a.snap.distM - b.snap.distM);
  const best = near[0];
  const base = { dir: best.dir, chainageM: best.snap.chainageM, distToLineM: best.snap.distM };
  const heading = workingHeading(p);
  if (heading === null) return { status: 'AMBIGUOUS', ...base };

  const delta = angleDiffDeg(heading, best.snap.bearingDeg);
  if (onService || near.length > 1 || delta > DEFAULTS.maxHeadingDeltaDeg) return { status: 'AMBIGUOUS', ...base, headingDeltaDeg: delta };
  return { status: 'ON', ...base, headingDeltaDeg: delta };
}

export function isExcluded(c: Corridor, lat: number, lon: number): boolean {
  return c.exclusions.some((e) => haversineM(lat, lon, e.lat, e.lon) <= DEFAULTS.exclusionRadiusM);
}

/** Try every supported corridor: ON beats AMBIGUOUS beats OUTSIDE. */
export function projectAny(p: ProjectInput, ids: string[] = CORRIDOR_IDS): { corridorId?: string; projection: Projection } {
  let amb: { corridorId: string; projection: Projection } | undefined;
  for (const id of ids) {
    let c: Corridor;
    try {
      c = loadCorridor(id);
    } catch {
      continue; // a corridor file that is not there simply does not match
    }
    const pr = project(c, p);
    if (pr.status === 'ON') return { corridorId: id, projection: pr };
    if (pr.status === 'AMBIGUOUS' && !amb) amb = { corridorId: id, projection: pr };
  }
  return amb ?? { projection: { status: 'OUTSIDE' } };
}
