import { isExcluded, project, workingHeading } from '../shared/corridor';
import { N_LON, SERVICE_LON, S_LON, lonOffset, latAt, nPoint, sPoint, testCorridor } from './fixtures';

const c = testCorridor();

describe('project', () => {
  test('a point 3 m from the N line, heading along it, is ON in direction N', () => {
    const r = project(c, { ...nPoint(3000, 3), headingDeg: 0 });
    expect(r.status).toBe('ON');
    expect(r.dir).toBe('N');
    expect(r.distToLineM).toBeCloseTo(3, 0);
    expect(r.chainageM).toBeCloseTo(3000, -1);
  });

  test('the same point with the heading 170 degrees off is AMBIGUOUS (heading delta over 30)', () => {
    const r = project(c, { ...nPoint(3000, 3), headingDeg: 170 });
    expect(r.status).toBe('AMBIGUOUS');
    expect(r.headingDeltaDeg).toBeGreaterThan(30);
  });

  test('a point 20 m from the line is OUTSIDE', () => {
    expect(project(c, { ...nPoint(3000, -20), headingDeg: 0 }).status).toBe('OUTSIDE');
  });

  test('a point 4 m from the S line and 4 m from the service road is AMBIGUOUS', () => {
    // S at +30 m, service road at +38 m: the point at +34 m is 4 m from both
    const r = project(c, { ...sPoint(3000, 4), headingDeg: 180 });
    expect(r.status).toBe('AMBIGUOUS');
  });

  test('S direction works and chainage increases along the direction of travel (both directions)', () => {
    // 6 m on the median side of S: 14 m from the service road, so it is clear of it
    const a = project(c, { ...sPoint(2000, -6), headingDeg: 180 });
    const b = project(c, { ...sPoint(2500, -6), headingDeg: 180 });
    expect([a.status, a.dir]).toEqual(['ON', 'S']);
    expect(b.chainageM! - a.chainageM!).toBeCloseTo(500, -1);
    const n1 = project(c, { ...nPoint(2000), headingDeg: 0 });
    const n2 = project(c, { ...nPoint(2500), headingDeg: 0 });
    expect(n2.chainageM! - n1.chainageM!).toBeCloseTo(500, -1);
  });

  test('a vehicle on N facing south is not ON N (wrong way)', () => {
    expect(project(c, { ...nPoint(3000), headingDeg: 180 }).status).toBe('AMBIGUOUS');
  });

  test('far from every line is OUTSIDE, and the service road alone is AMBIGUOUS', () => {
    expect(project(c, { lat: latAt(3000), lon: N_LON + lonOffset(500), headingDeg: 0 }).status).toBe('OUTSIDE');
    expect(project(c, { lat: latAt(3000), lon: SERVICE_LON + lonOffset(8), headingDeg: 180 }).status).toBe('AMBIGUOUS');
  });

  test('Review Focus 3: headingDeg null, with recent fixes moving along N, is ON (heading from the last two fixes)', () => {
    const recent = [
      { ts: 1000, ...nPoint(2980), speedKmh: 3, headingDeg: null },
      { ts: 2000, ...nPoint(2990), speedKmh: 3, headingDeg: null },
    ];
    const r = project(c, { ...nPoint(3000), headingDeg: null, recent });
    expect(r.status).toBe('ON');
    expect(r.dir).toBe('N');
  });

  test('Review Focus 3: headingDeg null with no recent fixes is AMBIGUOUS', () => {
    expect(project(c, { ...nPoint(3000), headingDeg: null }).status).toBe('AMBIGUOUS');
    expect(project(c, { ...nPoint(3000), headingDeg: null, recent: [] }).status).toBe('AMBIGUOUS');
  });

  test('recent fixes that have not moved give no usable heading', () => {
    const p = nPoint(3000);
    const recent = [{ ts: 1, ...p, speedKmh: 0, headingDeg: null }, { ts: 2, ...p, speedKmh: 0, headingDeg: null }];
    expect(workingHeading({ ...p, headingDeg: null, recent })).toBeNull();
    expect(workingHeading({ ...p, headingDeg: 90, recent })).toBe(90);
  });

  test('a vehicle that has been standing still keeps the heading it had before it stopped', () => {
    const p = nPoint(3000);
    const recent = [
      { ts: 1000, ...nPoint(2960), speedKmh: 40, headingDeg: null },
      { ts: 2000, ...nPoint(2985), speedKmh: 20, headingDeg: null },
      { ts: 3000, ...p, speedKmh: 0, headingDeg: null },
      { ts: 4000, ...p, speedKmh: 0, headingDeg: null },
      { ts: 5000, ...p, speedKmh: 0, headingDeg: null },
    ];
    const r = project(c, { ...p, headingDeg: null, recent });
    expect(r.status).toBe('ON');
    expect(r.dir).toBe('N');
  });

  test('a standing vehicle whose earlier fixes carry a GPS heading uses it, and a wrong-way one is still refused', () => {
    const p = nPoint(3000);
    const standing = (heading: number) => [
      { ts: 1000, ...p, speedKmh: 3, headingDeg: heading },
      { ts: 2000, ...p, speedKmh: 0, headingDeg: null },
      { ts: 3000, ...p, speedKmh: 0, headingDeg: null },
    ];
    expect(project(c, { ...p, headingDeg: null, recent: standing(0) }).status).toBe('ON');
    expect(project(c, { ...p, headingDeg: null, recent: standing(180) }).status).toBe('AMBIGUOUS');
  });

  test('GPS wobble while standing still does not change the heading it had before it stopped', () => {
    const p = nPoint(3000);
    const wobble = (m: number) => ({ lat: p.lat, lon: p.lon + m / (111_195 * Math.cos((p.lat * Math.PI) / 180)) });   // sideways, across the road
    const recent = [
      { ts: 1000, ...nPoint(2970), speedKmh: 60, headingDeg: 0 },
      { ts: 2000, ...nPoint(2990), speedKmh: 8, headingDeg: 0 },
      { ts: 3000, ...wobble(-4), speedKmh: 0, headingDeg: null },
      { ts: 4000, ...wobble(3), speedKmh: 0, headingDeg: null },
      { ts: 5000, ...wobble(-3), speedKmh: 0, headingDeg: null },
    ];
    expect(project(c, { ...wobble(2), headingDeg: null, recent }).status).toBe('ON');
    expect(workingHeading({ ...p, headingDeg: null, recent })).toBe(0);
  });

  test('an S vehicle right beside the service road is AMBIGUOUS, which is the safe answer', () => {
    expect(project(c, { ...sPoint(2000), headingDeg: 180 }).status).toBe('AMBIGUOUS');
  });

  test('S and N are told apart by position even at the same chainage', () => {
    expect(project(c, { ...nPoint(4000), headingDeg: 0 }).dir).toBe('N');
    expect(project(c, { lat: latAt(6000), lon: S_LON + lonOffset(-6), headingDeg: 180 }).dir).toBe('S');
  });
});

describe('isExcluded', () => {
  test('a point inside the 150 m exclusion is excluded, one outside is not', () => {
    expect(isExcluded(c, latAt(5100), N_LON)).toBe(true);
    expect(isExcluded(c, latAt(5200), N_LON)).toBe(false);
  });
});
