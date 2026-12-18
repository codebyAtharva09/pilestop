const B32 = '0123456789bcdefghjkmnpqrstuvwxyz';

/** Geohash; precision 5 is a cell of about 4.9 km x 4.9 km (the Positions GSI1 key). */
export function encode(lat: number, lon: number, precision = 5): string {
  let latLo = -90, latHi = 90, lonLo = -180, lonHi = 180;
  let out = '', bits = 0, ch = 0, even = true;
  while (out.length < precision) {
    if (even) {
      const mid = (lonLo + lonHi) / 2;
      if (lon >= mid) { ch = (ch << 1) | 1; lonLo = mid; } else { ch <<= 1; lonHi = mid; }
    } else {
      const mid = (latLo + latHi) / 2;
      if (lat >= mid) { ch = (ch << 1) | 1; latLo = mid; } else { ch <<= 1; latHi = mid; }
    }
    even = !even;
    if (++bits === 5) { out += B32[ch]; bits = 0; ch = 0; }
  }
  return out;
}

export function bbox(cell: string): { latMin: number; latMax: number; lonMin: number; lonMax: number } {
  let latLo = -90, latHi = 90, lonLo = -180, lonHi = 180, even = true;
  for (const c of cell) {
    const v = B32.indexOf(c);
    for (let shift = 4; shift >= 0; shift--) {
      const bit = (v >> shift) & 1;
      if (even) { const mid = (lonLo + lonHi) / 2; if (bit) lonLo = mid; else lonHi = mid; }
      else { const mid = (latLo + latHi) / 2; if (bit) latLo = mid; else latHi = mid; }
      even = !even;
    }
  }
  return { latMin: latLo, latMax: latHi, lonMin: lonLo, lonMax: lonHi };
}

/** The cell and its 8 neighbours: covers 3 km in any direction with 4.9 km cells (TRD 3). */
export function cellAndNeighbours(lat: number, lon: number, precision = 5): string[] {
  const cell = encode(lat, lon, precision);
  const b = bbox(cell);
  const dLat = b.latMax - b.latMin, dLon = b.lonMax - b.lonMin;
  const cLat = (b.latMin + b.latMax) / 2, cLon = (b.lonMin + b.lonMax) / 2;
  const out = new Set<string>([cell]);
  for (const i of [-1, 0, 1]) for (const j of [-1, 0, 1]) {
    if (i === 0 && j === 0) continue;
    const la = Math.max(-89.999999, Math.min(89.999999, cLat + i * dLat));
    const lo = ((cLon + j * dLon + 180 + 360) % 360) - 180;
    out.add(encode(la, lo, precision));
  }
  return [...out];
}
