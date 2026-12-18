import { IoTDataPlaneClient, PublishCommand } from '@aws-sdk/client-iot-data-plane';
import { ExecutionAlreadyExists, SFNClient, StartExecutionCommand } from '@aws-sdk/client-sfn';
import { mockClient } from 'aws-sdk-client-mock';
import { IotPublish, SfnStarter, withTimeout } from '../shared/aws';

describe('withTimeout: a hung dependency must never delay or approve an alert', () => {
  test('a fast call returns its value', async () => {
    expect(await withTimeout(Promise.resolve(42), 1000, 'x')).toBe(42);
  });

  test('a slow call is abandoned with a clear message', async () => {
    const never = new Promise<number>(() => undefined);
    await expect(withTimeout(never, 20, 'SnapToRoads')).rejects.toThrow('SnapToRoads timed out after 20 ms');
  });

  test('a failing call keeps its own error', async () => {
    await expect(withTimeout(Promise.reject(new Error('boom')), 1000, 'x')).rejects.toThrow('boom');
  });
});

describe('SfnStarter', () => {
  const sfn = mockClient(SFNClient);
  beforeEach(() => sfn.reset());
  const starter = () => new SfnStarter(new SFNClient({}), 'arn:machine');

  test('starts one execution named after the incident, so the same incident can never run twice', async () => {
    sfn.on(StartExecutionCommand).resolves({ executionArn: 'arn:exec:i1' });
    expect(await starter().start('i1')).toBe('arn:exec:i1');
    expect(sfn.commandCalls(StartExecutionCommand)[0].args[0].input).toMatchObject({ stateMachineArn: 'arn:machine', name: 'i1', input: JSON.stringify({ incidentId: 'i1' }) });
  });

  test('an execution that already exists is not an error', async () => {
    sfn.on(StartExecutionCommand).rejects(new ExecutionAlreadyExists({ message: 'exists', $metadata: {} }));
    expect(await starter().start('i1')).toBeUndefined();
  });

  test('any other failure is thrown', async () => {
    sfn.on(StartExecutionCommand).rejects(new Error('denied'));
    await expect(starter().start('i1')).rejects.toThrow('denied');
  });
});

describe('IotPublish', () => {
  const iot = mockClient(IoTDataPlaneClient);
  beforeEach(() => iot.reset());

  test('publishes JSON at QoS 1, not retained, unless told otherwise', async () => {
    iot.on(PublishCommand).resolves({});
    await new IotPublish(new IoTDataPlaneClient({})).publish('kohra/alert/d1', { level: 'CONFIRMED' });
    const input = iot.commandCalls(PublishCommand)[0].args[0].input;
    expect(input).toMatchObject({ topic: 'kohra/alert/d1', qos: 1, retain: false });
    expect(JSON.parse(Buffer.from(input.payload as Uint8Array).toString('utf-8'))).toEqual({ level: 'CONFIRMED' });
  });

  test('the fog message is retained so a phone that connects later still gets it', async () => {
    iot.on(PublishCommand).resolves({});
    await new IotPublish(new IoTDataPlaneClient({})).publish('kohra/fog/dme-nuh', { armed: false }, { qos: 1, retain: true });
    expect(iot.commandCalls(PublishCommand)[0].args[0].input).toMatchObject({ retain: true });
  });
});
