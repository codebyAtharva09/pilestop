/**
 * Base maps that cost nothing: no API key, no account, no card.
 *   satellite  Esri World Imagery, with Esri's road and place-name overlays on top (like a "hybrid" view)
 *   street     Esri World Street Map (English labels)
 * Both require the credit line shown on the map. Esri's imagery is for viewing with attribution; check Esri's
 * terms before any commercial use. Google Maps is not used: it needs a billing account with a card.
 */
export type Basemap = 'satellite' | 'street';

const ESRI = 'https://server.arcgisonline.com/ArcGIS/rest/services';
export const SATELLITE_CREDIT = 'Imagery © Esri, Maxar, Earthstar Geographics';
export const STREET_CREDIT = 'Streets © Esri, HERE, Garmin, OpenStreetMap contributors';

/** Esri tile URLs are {z}/{y}/{x}. */
export const sources = {
  imagery: { tiles: [`${ESRI}/World_Imagery/MapServer/tile/{z}/{y}/{x}`], attribution: SATELLITE_CREDIT },
  roads: { tiles: [`${ESRI}/Reference/World_Transportation/MapServer/tile/{z}/{y}/{x}`], attribution: '' },
  places: { tiles: [`${ESRI}/Reference/World_Boundaries_and_Places/MapServer/tile/{z}/{y}/{x}`], attribution: '' },
  streets: { tiles: [`${ESRI}/World_Street_Map/MapServer/tile/{z}/{y}/{x}`], attribution: STREET_CREDIT },
} as const;

export const layersOf: Record<Basemap, (keyof typeof sources)[]> = { satellite: ['imagery', 'roads', 'places'], street: ['streets'] };

export function baseStyle(active: Basemap) {
  const names = Object.keys(sources) as (keyof typeof sources)[];
  return {
    version: 8 as const,
    sources: Object.fromEntries(
      names.map((n) => [n, { type: 'raster' as const, tiles: [...sources[n].tiles], tileSize: 256, maxzoom: 18, attribution: sources[n].attribution }]),
    ),
    layers: names.map((n) => ({
      id: n,
      type: 'raster' as const,
      source: n,
      layout: { visibility: layersOf[active].includes(n) ? ('visible' as const) : ('none' as const) },
    })),
  };
}
