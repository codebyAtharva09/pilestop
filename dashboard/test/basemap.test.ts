import { describe, expect, test } from 'vitest';
import { baseStyle, sources } from '../src/basemap';

describe('base maps', () => {
  const visible = (b: 'satellite' | 'street') => baseStyle(b).layers.filter((l) => l.layout.visibility === 'visible').map((l) => l.id);

  test('satellite shows imagery with road and place names; street shows the English street map only', () => {
    expect(visible('satellite')).toEqual(['imagery', 'roads', 'places']);
    expect(visible('street')).toEqual(['streets']);
  });

  test('no tile URL carries an API key or token, so there is nothing to bill', () => {
    for (const s of Object.values(sources)) for (const url of s.tiles) expect(url).not.toMatch(/[?&](key|token|access_token|apikey)=/i);
  });

  test('both views are credited', () => {
    expect(sources.imagery.attribution).toContain('Esri');
    expect(sources.streets.attribution).toContain('Esri');
  });
});
