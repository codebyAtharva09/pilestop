import { Corridor, corridorFromGeoJson } from '../shared/corridor';

const M_PER_DEG_LAT = 111_195;
export const BASE_LAT = 28.0;
export const BASE_LON = 77.0;
export const lonOffset = (m: number) => m / (M_PER_DEG_LAT * Math.cos((BASE_LAT * Math.PI) / 180));
export const latAt = (chainageM: number) => BASE_LAT + chainageM / M_PER_DEG_LAT;

/** A straight 10 km test corridor: N runs north at lon 77.0, S runs south 30 m east of it, a service road 8 m beyond S. */
export const N_LON = BASE_LON;
export const S_LON = BASE_LON + lonOffset(30);
export const SERVICE_LON = BASE_LON + lonOffset(38);

function line(dir: 'N' | 'S' | 'service', lon: number) {
  const n = 1000; // a vertex every 10 m
  const coords: number[][] = [];
  const chainage: number[] = [];
  for (let i = 0; i <= n; i++) {
    const ch = i * 10;
    const lat = dir === 'N' ? latAt(ch) : latAt(10_000 - ch); // S and the service road run south
    coords.push([lon, lat]);
    chainage.push(ch);
  }
  return {
    type: 'Feature',
    geometry: { type: 'LineString', coordinates: coords },
    properties: dir === 'service' ? { kind: 'service' } : { dir, chainageM: chainage },
  };
}

export function testCorridor(id = 'test'): Corridor {
  return corridorFromGeoJson(
    id,
    { features: [line('N', N_LON), line('S', S_LON), line('service', SERVICE_LON)] as never },
    { features: [{ geometry: { type: 'Point', coordinates: [N_LON, latAt(5000)] }, properties: { kind: 'toll' } }] as never },
  );
}

/** Position on the N carriageway at a chainage, `sideM` metres east of the line. */
export const nPoint = (chainageM: number, sideM = 0) => ({ lat: latAt(chainageM), lon: N_LON + lonOffset(sideM) });
/** Position on the S carriageway at a chainage (S chainage runs from the north end). */
export const sPoint = (chainageM: number, sideM = 0) => ({ lat: latAt(10_000 - chainageM), lon: S_LON + lonOffset(sideM) });
