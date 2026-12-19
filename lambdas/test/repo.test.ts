import { ConditionalCheckFailedException } from '@aws-sdk/client-dynamodb';
import { DynamoDBDocumentClient, GetCommand, PutCommand, QueryCommand, UpdateCommand } from '@aws-sdk/lib-dynamodb';
import { mockClient } from 'aws-sdk-client-mock';
import { DynamoRepo } from '../shared/repo';
import type { Incident } from '../shared/types';

const ddb = mockClient(DynamoDBDocumentClient);
const tables = { positions: 'Pos', incidents: 'Inc', alertsSent: 'Alerts', decisions: 'Dec' };
const repo = () => new DynamoRepo(DynamoDBDocumentClient.from({} as never), tables);
const condition = () => new ConditionalCheckFailedException({ message: 'no', $metadata: {} });
const inc = { incidentId: 'i1', corridorDir: 'dme-nuh#N', chainageM: 6000, lat: 1, lon: 2, level: 'POSSIBLE', status: 'OPEN', stoppedDevices: ['a'], sos: false, t0First: 1, version: 2, replay: false, createdAt: 5, expiresAt: 9 } as Incident;

beforeEach(() => ddb.reset());

describe('DynamoRepo talks to the right tables with the right conditions', () => {
  test('createIncident writes only if the id is new, and says false when someone else got there first', async () => {
    ddb.on(PutCommand).resolves({});
    expect(await repo().createIncident(inc)).toBe(true);
    expect(ddb.commandCalls(PutCommand)[0].args[0].input).toMatchObject({ TableName: 'Inc', ConditionExpression: 'attribute_not_exists(incidentId)' });
    ddb.reset();
    ddb.on(PutCommand).rejects(condition());
    expect(await repo().createIncident(inc)).toBe(false);
  });

  test('any other failure is thrown, not hidden as "lost the race"', async () => {
    ddb.on(PutCommand).rejects(Object.assign(new Error('slow down'), { name: 'ThrottlingException' }));
    await expect(repo().createIncident(inc)).rejects.toThrow('slow down');
    await expect(repo().updateIncident(inc)).rejects.toThrow('slow down');
    await expect(repo().putAlertSent({ incidentId: 'i1', deviceId: 'd', alertId: 'x', level: 'CONFIRMED', t3: 1, expiresAt: 1 })).rejects.toThrow('slow down');
  });

  test('updateIncident succeeds only if the stored version is the one before', async () => {
    ddb.on(PutCommand).resolves({});
    expect(await repo().updateIncident(inc)).toBe(true);
    expect(ddb.commandCalls(PutCommand)[0].args[0].input).toMatchObject({ ConditionExpression: '#v = :prev', ExpressionAttributeValues: { ':prev': 1 } });
    ddb.reset();
    ddb.on(PutCommand).rejects(condition());
    expect(await repo().updateIncident(inc)).toBe(false);
  });

  test('reads of incidents and alerts are strongly consistent', async () => {
    ddb.on(GetCommand).resolves({ Item: inc });
    expect(await repo().getIncident('i1')).toEqual(inc);
    await repo().getAlertSent('i1', 'd');
    for (const c of ddb.commandCalls(GetCommand)) expect(c.args[0].input.ConsistentRead).toBe(true);
    expect(ddb.commandCalls(GetCommand)[1].args[0].input).toMatchObject({ TableName: 'Alerts', Key: { incidentId: 'i1', deviceId: 'd' } });
  });

  test('openIncidents asks the corridor index for OPEN incidents since a time', async () => {
    ddb.on(QueryCommand).resolves({ Items: [inc] });
    expect(await repo().openIncidents('dme-nuh#N', 1000)).toEqual([inc]);
    expect(ddb.commandCalls(QueryCommand)[0].args[0].input).toMatchObject({
      TableName: 'Inc', IndexName: 'GSI1', ExpressionAttributeValues: { ':c': 'dme-nuh#N', ':s': 1000, ':open': 'OPEN' },
    });
  });

  test('one alert per vehicle per incident: a first alert needs no row, an upgrade needs the POSSIBLE row', async () => {
    const a = { incidentId: 'i1', deviceId: 'd', alertId: 'x', level: 'CONFIRMED' as const, t3: 1, expiresAt: 1 };
    ddb.on(PutCommand).resolves({});
    await repo().putAlertSent(a);
    await repo().putAlertSent(a, 'POSSIBLE');
    const [first, upgrade] = ddb.commandCalls(PutCommand).map((c) => c.args[0].input);
    expect(first).toMatchObject({ TableName: 'Alerts', ConditionExpression: 'attribute_not_exists(deviceId)' });
    expect(upgrade).toMatchObject({ ConditionExpression: '#l = :from', ExpressionAttributeValues: { ':from': 'POSSIBLE' } });
    ddb.reset();
    ddb.on(PutCommand).rejects(condition());
    expect(await repo().putAlertSent(a)).toBe(false);
  });

  test('the retry lease is taken only for a PENDING row with this alertId, no live lease and attempts left', async () => {
    ddb.on(UpdateCommand).resolves({});
    expect(await repo().claimAlertRetry('i1', 'd', 'x', 1000, 3000, 6)).toBe(true);
    const input = ddb.commandCalls(UpdateCommand)[0].args[0].input;
    expect(input).toMatchObject({ TableName: 'Alerts', Key: { incidentId: 'i1', deviceId: 'd' }, ExpressionAttributeValues: { ':a': 'x', ':pending': 'PENDING', ':now': 1000, ':until': 4000, ':max': 6 } });
    expect(input.ConditionExpression).toContain('leaseUntil < :now');
    expect(input.ConditionExpression).toContain('attempts < :max');
    ddb.reset();
    ddb.on(UpdateCommand).rejects(condition());
    expect(await repo().claimAlertRetry('i1', 'd', 'x', 1000, 3000, 6)).toBe(false);   // another worker has it, or it was delivered
  });

  test('marking an alert sent is conditional on the alertId, and a replaced row is not an error', async () => {
    ddb.on(UpdateCommand).resolves({});
    await repo().markAlertSent('i1', 'd', 'x');
    expect(ddb.commandCalls(UpdateCommand)[0].args[0].input).toMatchObject({ ConditionExpression: 'alertId = :a', ExpressionAttributeValues: { ':sent': 'SENT', ':a': 'x' } });
    ddb.reset();
    ddb.on(UpdateCommand).rejects(condition());
    await expect(repo().markAlertSent('i1', 'd', 'x')).resolves.toBeUndefined();
    ddb.reset();
    ddb.on(UpdateCommand).rejects(Object.assign(new Error('slow down'), { name: 'ThrottlingException' }));
    await expect(repo().markAlertSent('i1', 'd', 'x')).rejects.toThrow('slow down');
  });

  test('positions are looked up per geohash cell on the cell index, and joined', async () => {
    ddb.on(QueryCommand).callsFake((input) => ({ Items: [{ deviceId: `in-${input.ExpressionAttributeValues[':g']}` }] }));
    const found = await repo().positionsInCells(['aaaaa', 'bbbbb', 'ccccc'], 777);
    expect(found.map((p) => p.deviceId)).toEqual(['in-aaaaa', 'in-bbbbb', 'in-ccccc']);
    for (const c of ddb.commandCalls(QueryCommand)) expect(c.args[0].input).toMatchObject({ TableName: 'Pos', IndexName: 'GSI1', ExpressionAttributeValues: { ':t': 777 } });
  });

  test('the latest position of a device is read by its deviceId key (the Positions table has no other key)', async () => {
    ddb.on(GetCommand).resolves({ Item: { deviceId: 'd1' } });
    await repo().latestPosition('d1');
    expect(ddb.commandCalls(GetCommand)[0].args[0].input).toMatchObject({ TableName: 'Pos', Key: { deviceId: 'd1' } });
  });

  test('decisions go to the Decisions table', async () => {
    ddb.on(PutCommand).resolves({});
    await repo().putDecision({ incidentId: 'i1', tsDevice: '1#d', decision: 'DENY', determiningPolicies: ['X'], context: {}, expiresAt: 1 });
    expect(ddb.commandCalls(PutCommand)[0].args[0].input).toMatchObject({ TableName: 'Dec' });
  });
});
