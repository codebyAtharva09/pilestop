import maplibregl from 'maplibre-gl';
import 'maplibre-gl/dist/maplibre-gl.css';
import { useEffect, useRef, useState } from 'react';
import { baseStyle, layersOf, sources, type Basemap } from './basemap';
import { stretch, type Collection } from './road';
import type { Incident } from './state';

const SEARCH_RANGE_M = 3200; // candidateRangeM in shared/config/defaults.json

export type Corridors = Record<string, { road: Collection; exclusions: Collection }>;

export function MapView({ corridors, incidents }: { corridors: Corridors; incidents: Incident[] }) {
  const el = useRef<HTMLDivElement>(null);
  const map = useRef<maplibregl.Map | null>(null);
  const markers = useRef<maplibregl.Marker[]>([]);
  const focused = useRef('');
  const [ready, setReady] = useState(false);
  const [basemap, setBasemap] = useState<Basemap>('satellite');

  useEffect(() => {
    const m = map.current;
    if (!ready || !m) return;
    for (const name of Object.keys(sources) as (keyof typeof sources)[]) {
      m.setLayoutProperty(name, 'visibility', layersOf[basemap].includes(name) ? 'visible' : 'none');
    }
  }, [basemap, ready]);

  useEffect(() => {
    const m = new maplibregl.Map({
      container: el.current!,
      style: baseStyle('satellite'),
      center: [77.0, 28.11],
      zoom: 12.5,
    });
    m.on('load', () => {
      for (const [id, c] of Object.entries(corridors)) {
        m.addSource(id, { type: 'geojson', data: c.road as any });
        m.addSource(`${id}-ex`, { type: 'geojson', data: c.exclusions as any });
        m.addLayer({ id: `${id}-road`, type: 'line', source: id, filter: ['has', 'dir'], paint: { 'line-color': '#4fc3f7', 'line-width': 4 } });
        m.addLayer({ id: `${id}-service`, type: 'line', source: id, filter: ['==', ['get', 'kind'], 'service'], paint: { 'line-color': '#8a6f2a', 'line-width': 3, 'line-dasharray': [2, 2] } });
        m.addLayer({ id: `${id}-ex`, type: 'circle', source: `${id}-ex`, paint: { 'circle-radius': 7, 'circle-color': '#9fb3be' } });
      }
      m.addSource('range', { type: 'geojson', data: { type: 'FeatureCollection', features: [] } });
      m.addLayer({ id: 'range', type: 'line', source: 'range', paint: { 'line-color': '#f2b84b', 'line-width': 10, 'line-opacity': 0.55 } });
      map.current = m;
      setReady(true);
    });
    return () => {
      map.current = null;
      setReady(false);
      m.remove();
    };
  }, [corridors]);

  useEffect(() => {
    const m = map.current;
    if (!ready || !m) return;
    markers.current.forEach((x) => x.remove());
    markers.current = [];
    const open = incidents.filter((x) => x.status === 'OPEN');
    const features: any[] = [];
    for (const i of open) {
      const [corridorId, dir] = i.corridorDir.split('#');
      const c = corridors[corridorId];
      if (c) {
        const line = stretch(c.road, dir, i.chainageM - SEARCH_RANGE_M, i.chainageM);
        if (line.length > 1) features.push({ type: 'Feature', properties: {}, geometry: { type: 'LineString', coordinates: line } });
      }
      const tag = document.createElement('div');
      tag.className = `marker ${i.level.toLowerCase()}`;
      tag.textContent = `STOP: ${i.level}`;
      markers.current.push(new maplibregl.Marker({ element: tag }).setLngLat([i.lon, i.lat]).addTo(m));
    }
    (m.getSource('range') as maplibregl.GeoJSONSource).setData({ type: 'FeatureCollection', features });
    const newest = [...open].sort((a, b) => b.ts - a.ts)[0];
    if (newest && focused.current !== newest.incidentId) {
      focused.current = newest.incidentId;
      m.easeTo({ center: [newest.lon, newest.lat], zoom: 13 });
    }
  }, [incidents, corridors, ready]);

  return (
    <div className="mapwrap">
      <div ref={el} className="map" />
      <div className="switch" role="group" aria-label="Map type">
        {(['satellite', 'street'] as Basemap[]).map((b) => (
          <button key={b} type="button" aria-pressed={basemap === b} onClick={() => setBasemap(b)}>
            {b === 'satellite' ? 'Satellite' : 'Map'}
          </button>
        ))}
      </div>
    </div>
  );
}
