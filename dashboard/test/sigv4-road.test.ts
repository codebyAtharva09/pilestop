import { describe, expect, test } from 'vitest';
import { pointAt, stretch, type Collection } from '../src/road';
import { presignIotUrl } from '../src/sigv4';

describe('presignIotUrl', () => {
  // the expected signature was computed with botocore's own SigV4 signer, independently of this code
  test('matches botocore for the IoT Core WebSocket request', async () => {
    const url = await presignIotUrl(
      'a1b2c3d4e5f6g7-ats.iot.ap-south-1.amazonaws.com',
      'ap-south-1',
      { accessKeyId: 'AKIDEXAMPLE', secretKey: 'wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY', sessionToken: 'a+b/c=' },
      new Date('2026-12-18T10:30:05Z'),
    );
    expect(url).toContain('X-Amz-Signature=fec191bb7b55f856d36beec944ee2abaea6de5b51f4238f2419b6206ef4ff448');
    expect(url.endsWith('&X-Amz-Security-Token=a%2Bb%2Fc%3D')).toBe(true);
    expect(url.startsWith('wss://a1b2c3d4e5f6g7-ats.iot.ap-south-1.amazonaws.com/mqtt?')).toBe(true);
  });
});

const road: Collection = {
  type: 'FeatureCollection',
  features: [{ type: 'Feature', properties: { dir: 'N', chainageM: [0, 10, 20, 30] }, geometry: { type: 'LineString', coordinates: [[0, 0], [0, 1], [0, 2], [0, 3]] } }],
};

describe('road', () => {
  test('stretch is the part of the carriageway between two chainages', () => {
    expect(stretch(road, 'N', 10, 20)).toEqual([[0, 1], [0, 2]]);
    expect(stretch(road, 'S', 0, 30)).toEqual([]);
  });
  test('pointAt clamps to the end of the line', () => {
    expect(pointAt(road, 'N', 15)).toEqual([0, 2]);
    expect(pointAt(road, 'N', 999)).toEqual([0, 3]);
  });
});
