import { bbox, cellAndNeighbours, encode } from '../shared/geohash';

describe('geohash', () => {
  test('known values', () => {
    expect(encode(57.64911, 10.40744, 11)).toBe('u4pruydqqvj');
    expect(encode(42.6, -5.6, 5)).toBe('ezs42');
    expect(encode(28.1012, 77.0034, 5)).toBe('tsyzb'); // same as the Kotlin app and shared/fixtures/position.json
  });

  test('a precision-5 cell is about 4.9 km tall', () => {
    const b = bbox('tsyzb');
    expect((b.latMax - b.latMin) * 111_195).toBeGreaterThan(4_500);
    expect((b.latMax - b.latMin) * 111_195).toBeLessThan(5_300);
  });

  test('the cell and its 8 neighbours are 9 distinct cells that cover 3 km in every direction', () => {
    const cells = cellAndNeighbours(28.1012, 77.0034);
    expect(new Set(cells).size).toBe(9);
    for (const [dLat, dLon] of [[0.027, 0], [-0.027, 0], [0, 0.03], [0, -0.03]]) {
      expect(cells).toContain(encode(28.1012 + dLat, 77.0034 + dLon));
    }
  });
});
