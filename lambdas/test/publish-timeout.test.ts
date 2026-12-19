import { createServer } from 'node:http';
import type { AddressInfo } from 'node:net';
import { IoTDataPlaneClient } from '@aws-sdk/client-iot-data-plane';
import { IOT_HTTP, IotPublish } from '../shared/aws';

/** A publish that never gets an answer must fail, so the alert stays PENDING and is retried, instead of hanging. */
test('a hung publish is aborted after the request timeout', async () => {
  const server = createServer(() => { /* never answers */ });
  await new Promise<void>((done) => server.listen(0, '127.0.0.1', done));
  const client = new IoTDataPlaneClient({
    region: 'ap-south-1', endpoint: `http://127.0.0.1:${(server.address() as AddressInfo).port}`,
    credentials: { accessKeyId: 'test', secretAccessKey: 'test' }, maxAttempts: 1, requestHandler: IOT_HTTP,
  });
  const started = Date.now();
  await expect(new IotPublish(client).publish('kohra/alert/x', { a: 1 })).rejects.toThrow(/timeout/i);
  expect(Date.now() - started).toBeLessThan(4_000);
  server.closeAllConnections();
  server.close();
}, 8_000);
