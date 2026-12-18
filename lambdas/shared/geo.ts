const R = 6_371_000;
const rad = (d: number) => (d * Math.PI) / 180;
const deg = (r: number) => (r * 180) / Math.PI;

export function haversineM(lat1: number, lon1: number, lat2: number, lon2: number): number {
  const dp = rad(lat2 - lat1);
  const dl = rad(lon2 - lon1);
  const a = Math.sin(dp / 2) ** 2 + Math.cos(rad(lat1)) * Math.cos(rad(lat2)) * Math.sin(dl / 2) ** 2;
  return 2 * R * Math.asin(Math.sqrt(a));
}

/** Initial bearing, degrees clockwise from north, 0..360. */
export function bearingDeg(lat1: number, lon1: number, lat2: number, lon2: number): number {
  const p1 = rad(lat1);
  const p2 = rad(lat2);
  const dl = rad(lon2 - lon1);
  const y = Math.sin(dl) * Math.cos(p2);
  const x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl);
  return (deg(Math.atan2(y, x)) + 360) % 360;
}

/** Smallest difference between two bearings, 0..180. */
export function angleDiffDeg(a: number, b: number): number {
  const d = Math.abs(a - b) % 360;
  return d > 180 ? 360 - d : d;
}

export type Snap = { distM: number; chainageM: number; bearingDeg: number; segment: number };

/**
 * Nearest point on a polyline, by local equirectangular maths around the query point (cheap, no AWS
 * call, accurate to centimetres at corridor scale). `pts` are [lat, lon]; `chainage[i]` is the
 * distance along the line at vertex i.
 */
export function snapToLine(lat: number, lon: number, pts: [number, number][], chainage: number[]): Snap {
  const kx = rad(1) * R * Math.cos(rad(lat));
  const ky = rad(1) * R;
  let best: Snap | null = null;
  for (let i = 0; i < pts.length - 1; i++) {
    const ax = (pts[i][1] - lon) * kx;
    const ay = (pts[i][0] - lat) * ky;
    const bx = (pts[i + 1][1] - lon) * kx;
    const by = (pts[i + 1][0] - lat) * ky;
    const dx = bx - ax;
    const dy = by - ay;
    const len2 = dx * dx + dy * dy;
    const t = len2 === 0 ? 0 : Math.max(0, Math.min(1, (-ax * dx - ay * dy) / len2));
    const cx = ax + t * dx;
    const cy = ay + t * dy;
    const dist = Math.hypot(cx, cy);
    if (best === null || dist < best.distM) {
      best = {
        distM: dist,
        chainageM: chainage[i] + t * (chainage[i + 1] - chainage[i]),
        bearingDeg: bearingDeg(pts[i][0], pts[i][1], pts[i + 1][0], pts[i + 1][1]),
        segment: i,
      };
    }
  }
  if (best === null) throw new Error('a line needs at least two points');
  return best;
}
