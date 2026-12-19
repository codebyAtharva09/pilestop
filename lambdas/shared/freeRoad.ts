/**
 * Road-agnostic mode: any road, no corridor file needed.
 *
 * A stop on a road that has no corridor file is not refused. The incident belongs to its geohash cell, remembers the
 * stopped vehicle's direction of travel, and a phone is "behind" it when it is travelling the same way (within 30 deg),
 * the stop lies ahead of it along that direction (within 30 deg), and it is not off to the side (150 m). Distance is the
 * straight line, which is a little shorter than the road on a bend, so the warning comes slightly early.
 *
 * What this mode gives up compared with a corridor file: toll, fuel and rest-area exclusions (the phone still requires a
 * fast approach and a hard stop first), and exact carriageway matching. A corridor file, where one exists, is still used.
 */
import { DEFAULTS } from './config';
import { angleDiffDeg, bearingDeg, haversineM } from './geo';
import { cellAndNeighbours, encode } from './geohash';

export const FREE_PREFIX = 'free#';
export const FREE_MAX_HEADING_DELTA_DEG = DEFAULTS.maxHeadingDeltaDeg;   // same 30 deg as the corridor rule
export const FREE_MAX_LATERAL_M = 150;
/** Two stops in the same direction within this many degrees are the same pile-up. */
export const FREE_JOIN_HEADING_DEG = 45;

export const isFreeDir = (corridorDir: string) => corridorDir.startsWith(FREE_PREFIX);
export const freeDirFor = (lat: number, lon: number) => `${FREE_PREFIX}${encode(lat, lon, 5)}`;
/** The partitions a stop's own cell and its neighbours use: a pile-up that straddles a cell edge is still one incident. */
export const freeDirsAround = (lat: number, lon: number) => cellAndNeighbours(lat, lon, 5).map((c) => `${FREE_PREFIX}${c}`);

export type FreeRelation = { sameDirection: boolean; ahead: boolean; lateralM: number; distanceM: number; headingDeltaDeg: number };

/** Where an incident (lat, lon, travel heading) is relative to a phone at (lat, lon) travelling at `heading`. */
export function freeRelation(inc: { lat: number; lon: number; heading: number }, p: { lat: number; lon: number }, heading: number | null): FreeRelation {
  const distanceM = haversineM(p.lat, p.lon, inc.lat, inc.lon);
  const headingDeltaDeg = heading === null ? 180 : angleDiffDeg(heading, inc.heading);
  const toInc = distanceM < 1 ? inc.heading : bearingDeg(p.lat, p.lon, inc.lat, inc.lon);
  const off = angleDiffDeg(toInc, inc.heading);
  return {
    sameDirection: headingDeltaDeg <= FREE_MAX_HEADING_DELTA_DEG,
    ahead: distanceM >= 1 && off <= FREE_MAX_HEADING_DELTA_DEG,
    lateralM: distanceM * Math.sin((off * Math.PI) / 180),
    distanceM, headingDeltaDeg,
  };
}

/** Deterministic id for a free incident: same place (about 200 m), same direction sector, same 2-minute window. */
export function freeIncidentKey(lat: number, lon: number, heading: number, t0: number, replay: boolean): string {
  const g = DEFAULTS.confirmRadiusM / 111_320;   // about one confirm radius, in degrees
  return `free|${Math.round(lat / g)}|${Math.round(lon / g)}|${Math.floor(((heading + 22.5) % 360) / 45)}|${Math.floor(t0 / (DEFAULTS.confirmWindowS * 1000))}|${replay}`;
}
