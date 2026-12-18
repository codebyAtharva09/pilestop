import { DEFAULTS } from './config';

/** Seconds a vehicle needs to cover `distanceM`, with a speed floor (slow vehicles still count). Rounded down. */
export function timeToHazardS(distanceM: number, speedKmh: number): number {
  const v = Math.max(speedKmh, DEFAULTS.speedFloorKmh) / 3.6;
  return Math.floor(distanceM / v);
}

export type Bucket = 500 | 1000 | 2000 | 3000;

/** 500 m up to 750 m, 1000 m up to 1500 m, 2000 m up to 2500 m, 3000 m beyond. */
export function distanceBucketM(distanceM: number): Bucket {
  if (distanceM <= 750) return 500;
  if (distanceM <= 1500) return 1000;
  if (distanceM <= 2500) return 2000;
  return 3000;
}

export function clipIdFor(level: 'POSSIBLE' | 'CONFIRMED', bucket: Bucket): string {
  return level === 'POSSIBLE' ? 'possible_chime' : `confirmed_${bucket}`;
}
