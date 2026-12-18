/** Small road maths on the corridor files (data/corridors). */
export type Feature = { type: string; properties: Record<string, unknown>; geometry: { type: string; coordinates: any } };
export type Collection = { type: string; features: Feature[] };

/** The part of one carriageway between two chainages (metres along the direction of travel). */
export function stretch(c: Collection, dir: string, fromM: number, toM: number): [number, number][] {
  const line = c.features.find((f) => f.properties.dir === dir);
  if (!line) return [];
  const chainage = line.properties.chainageM as number[];
  return (line.geometry.coordinates as [number, number][]).filter((_, i) => chainage[i] >= fromM && chainage[i] <= toM);
}

export function pointAt(c: Collection, dir: string, chainageM: number): [number, number] | undefined {
  const line = c.features.find((f) => f.properties.dir === dir);
  if (!line) return undefined;
  const chainage = line.properties.chainageM as number[];
  const i = chainage.findIndex((x) => x >= chainageM);
  return (line.geometry.coordinates as [number, number][])[i < 0 ? chainage.length - 1 : i];
}
