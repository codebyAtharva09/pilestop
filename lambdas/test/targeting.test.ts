import { clipIdFor, distanceBucketM, timeToHazardS } from '../shared/targeting';

describe('timeToHazardS', () => {
  test.each([
    [1000, 72, 50],
    [1000, 10, 180], // speed floor of 20 km/h
    [3000, 75, 144],
    [500, 75, 24],
  ])('%i m at %i km/h is %i s', (d, v, t) => expect(timeToHazardS(d, v)).toBe(t));

  test('rounds down to an integer', () => {
    expect(Number.isInteger(timeToHazardS(1234, 63))).toBe(true);
  });
});

describe('distanceBucketM', () => {
  test.each([
    [750, 500], [751, 1000], [1000, 1000], [1500, 1000], [1501, 2000], [2500, 2000], [2501, 3000], [3200, 3000], [100, 500],
  ])('%i m is bucket %i', (d, b) => expect(distanceBucketM(d)).toBe(b));
});

describe('clipIdFor', () => {
  test('POSSIBLE is the chime, CONFIRMED is by bucket', () => {
    expect(clipIdFor('POSSIBLE', 1000)).toBe('possible_chime');
    expect(clipIdFor('CONFIRMED', 2000)).toBe('confirmed_2000');
  });
});
