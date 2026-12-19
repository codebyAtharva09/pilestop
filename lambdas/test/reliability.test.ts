import { processStop } from '../candidate/handler';
import { runTargets } from '../targets/handler';
import { T0, makeDeps, phone, stopEvent } from './fakes';

const CH = 3000;

type Dep = ReturnType<typeof makeDeps>['deps'];
const failingIot = (state: { failures: number; calls: number }, published: unknown[]) => ({
  async publish(topic: string, payload: object) {
    state.calls++;
    if (state.failures > 0) { state.failures--; throw new Error('MQTT publish failed'); }
    published.push({ topic, payload });
  },
});

describe('the first warning does not depend on Step Functions', () => {
  test('normal creation: the incident exists, targeting ran once, then the workflow was started once', async () => {
    const order: string[] = [];
    const ctx = makeDeps({
      runTargets: async () => { order.push('targets'); },
    });
    ctx.deps.workflow = { async start(id) { order.push('workflow'); ctx.started.push(id); return `arn:${id}`; } };
    const r = await processStop(ctx.deps, stopEvent('a', CH, T0));
    expect(r).toMatchObject({ status: 'incident', created: true, workflowStarted: true });
    expect(order).toEqual(['targets', 'workflow']);                       // warning first, workflow second
    expect(ctx.started).toHaveLength(1);
    const inc = ctx.repo.incidents.get((r as { incidentId: string }).incidentId)!;
    expect(inc.executionArn).toBe(`arn:${inc.incidentId}`);
  });

  test('immediate targeting really warns a phone behind, with the workflow still unstarted', async () => {
    const ctx = makeDeps();
    ctx.deps.workflow = { async start() { throw new Error('StepFunctions unavailable'); } };
    // a confirmed incident so that the phone behind is allowed to hear it
    ctx.repo.putPosition(phone('b', CH, 1000, ctx.deps.now()));
    await processStop(ctx.deps, stopEvent('a', CH, T0, { type: 'SOS', rule: undefined }));
    expect(ctx.published.map((p) => p.topic)).toEqual(['kohra/alert/b']);
  });

  test('Step Functions fails to start: the first targeting still ran, the result says so, nothing is thrown', async () => {
    const targets: string[] = [];
    const ctx = makeDeps({ runTargets: async (id) => { targets.push(id); } });
    ctx.deps.workflow = { async start() { throw new Error('ThrottlingException'); } };
    const r = await processStop(ctx.deps, stopEvent('a', CH, T0));
    expect(r).toMatchObject({ status: 'incident', created: true, workflowStarted: false });
    expect(targets).toHaveLength(1);
    const inc = ctx.repo.incidents.get((r as { incidentId: string }).incidentId)!;
    expect(inc.status).toBe('OPEN');
    expect(inc.executionArn).toBeUndefined();                              // recoverable: no execution recorded
  });

  test('duplicate delivery of the same stop after a failed start: the workflow is started, once, and no second incident appears', async () => {
    let fail = true;
    const attempts: string[] = [];
    const ctx = makeDeps({ runTargets: async () => undefined });
    ctx.deps.workflow = { async start(id) { attempts.push(id); if (fail) throw new Error('boom'); return `arn:${id}`; } };
    const ev = stopEvent('a', CH, T0);
    const first = await processStop(ctx.deps, ev);
    expect(first).toMatchObject({ workflowStarted: false });
    fail = false;
    ctx.deps.clock.advance(3_000);                                          // Lambda's async retry delivers the same stop again
    const second = await processStop(ctx.deps, ev);
    expect(second).toMatchObject({ status: 'incident', created: false, workflowStarted: true });
    expect(ctx.repo.incidents.size).toBe(1);
    const inc = [...ctx.repo.incidents.values()][0];
    expect(inc.executionArn).toBe(`arn:${inc.incidentId}`);
    // once the execution id is stored a further duplicate does not call Step Functions again
    const calls = attempts.length;
    ctx.deps.clock.advance(1_000);
    await processStop(ctx.deps, ev);
    expect(attempts.length).toBe(calls);
  });

  test('concurrent creation (a rival wins the conditional write): one incident, never two execution names', async () => {
    const ctx = makeDeps({ runTargets: async () => undefined });
    const ev = stopEvent('b', CH + 20, T0);
    const { incidentIdFor } = await import('../candidate/handler');
    const id = incidentIdFor('dme-nuh#N', CH + 20, T0);
    ctx.repo.raceOnCreate = {
      incidentId: id, corridorDir: 'dme-nuh#N', chainageM: CH + 20, lat: 0, lon: 0, level: 'POSSIBLE', status: 'OPEN', stoppedDevices: ['a'],
      sos: false, t0First: T0, version: 1, replay: false, createdAt: T0, expiresAt: 1,
    };
    await processStop(ctx.deps, ev);
    expect(ctx.repo.incidents.size).toBe(1);
    expect(new Set(ctx.started)).toEqual(new Set(ctx.started.length ? [id] : []));
  });

  test('a targeting error is still surfaced (so Lambda retries) but only after the workflow was attempted', async () => {
    const ctx = makeDeps({ runTargets: async () => { throw new Error('DynamoDB throttled'); } });
    await expect(processStop(ctx.deps, stopEvent('a', CH, T0))).rejects.toThrow('DynamoDB throttled');
    expect(ctx.started).toHaveLength(1);
  });
});

describe('alert publishing is failure-safe (pending, then sent)', () => {
  async function confirmedWithPhone(over: Partial<Dep> = {}) {
    const ctx = makeDeps({ runTargets: async () => undefined, ...over });
    const first = (await processStop(ctx.deps, stopEvent('stopper', CH, T0))) as { incidentId: string };
    await processStop(ctx.deps, stopEvent('stopper', CH, T0 + 1000, { type: 'SOS', rule: undefined }));
    ctx.repo.putPosition(phone('b', CH, 1000, ctx.deps.now()));
    return { ...ctx, id: first.incidentId };
  }

  test('success: the row is PENDING while publishing and SENT afterwards', async () => {
    const ctx = await confirmedWithPhone();
    const r = await runTargets(ctx.deps, ctx.id);
    expect(r).toEqual({ status: 'OPEN', sent: 1, denied: 0 });
    expect(ctx.published).toHaveLength(1);
    expect(ctx.repo.alerts.get(`${ctx.id}#b`)).toMatchObject({ status: 'SENT' });
    expect(ctx.repo.alerts.get(`${ctx.id}#b`)!.leaseUntil).toBeUndefined();
  });

  test('the first publish fails: the alert is NOT suppressed; a later run retries with the SAME alertId and the phone hears it once', async () => {
    const state = { failures: 1, calls: 0 };
    const sink: { topic: string; payload: Record<string, unknown> }[] = [];
    const ctx = await confirmedWithPhone({ iot: failingIot(state, sink) });
    const r1 = await runTargets(ctx.deps, ctx.id);
    expect(r1).toMatchObject({ sent: 0, failed: 1 });
    const row = ctx.repo.alerts.get(`${ctx.id}#b`)!;
    expect(row.status).toBe('PENDING');
    const firstId = row.alertId;

    ctx.deps.clock.advance(5_000);                                          // the workflow's next 5 s run; the lease has expired
    ctx.repo.putPosition(phone('b', CH, 1000, ctx.deps.now()));
    const r2 = await runTargets(ctx.deps, ctx.id);
    expect(r2).toMatchObject({ sent: 1 });
    expect(sink).toHaveLength(1);
    expect(sink[0].payload.alertId).toBe(firstId);                          // stable alertId across the retry
    expect(ctx.repo.alerts.get(`${ctx.id}#b`)).toMatchObject({ status: 'SENT', alertId: firstId });

    ctx.deps.clock.advance(5_000);
    ctx.repo.putPosition(phone('b', CH, 1000, ctx.deps.now()));
    expect(await runTargets(ctx.deps, ctx.id)).toMatchObject({ sent: 0 });  // delivered: nothing more is published
    expect(sink).toHaveLength(1);
  });

  test('a duplicate invocation right after a failure does not publish while the lease is held', async () => {
    const state = { failures: 1, calls: 0 };
    const sink: unknown[] = [];
    const ctx = await confirmedWithPhone({ iot: failingIot(state, sink) });
    await runTargets(ctx.deps, ctx.id);                                     // fails, row PENDING with a 3 s lease
    ctx.deps.clock.advance(1_000);
    ctx.repo.putPosition(phone('b', CH, 1000, ctx.deps.now()));
    expect(await runTargets(ctx.deps, ctx.id)).toMatchObject({ sent: 0 });  // lease still live
    expect(sink).toHaveLength(0);
  });

  test('concurrent targeting invocations: only one of them publishes', async () => {
    const sink: unknown[] = [];
    const state = { failures: 1, calls: 0 };
    const ctx = await confirmedWithPhone({ iot: failingIot(state, sink) });
    await runTargets(ctx.deps, ctx.id);                                     // leaves a PENDING row
    ctx.deps.clock.advance(5_000);
    ctx.repo.putPosition(phone('b', CH, 1000, ctx.deps.now()));
    const [x, y, z] = await Promise.all([runTargets(ctx.deps, ctx.id), runTargets(ctx.deps, ctx.id), runTargets(ctx.deps, ctx.id)]);
    expect(x.sent + y.sent + z.sent).toBe(1);
    expect(sink).toHaveLength(1);
  });

  test('retries stop after the attempt cap, so a dead endpoint does not publish forever', async () => {
    const state = { failures: 1000, calls: 0 };
    const ctx = await confirmedWithPhone({ iot: failingIot(state, []) });
    for (let i = 0; i < 12; i++) {
      await runTargets(ctx.deps, ctx.id);
      ctx.deps.clock.advance(4_000);
      ctx.repo.putPosition(phone('b', CH, 1000, ctx.deps.now()));
      if (ctx.deps.now() - T0 > 100_000) break;
    }
    expect(state.calls).toBeLessThanOrEqual(6);
    expect(state.calls).toBe(6);                                            // one try plus five retries, then it stops
    // exhaustion is visible: a DENY decision with its own reason, and the row says how many tries were made
    const lost = ctx.repo.decisions.filter((d) => d.determiningPolicies.includes('DELIVERY-FAILED'));
    expect(lost).toHaveLength(1);
    expect(lost[0]).toMatchObject({ decision: 'DENY', context: { attempts: 6 } });
    expect(ctx.repo.alerts.get(`${ctx.id}#b`)).toMatchObject({ status: 'PENDING', attempts: 6 });
  });

  test('an old retry cannot take the lease on a row that an upgrade has replaced, and its late "sent" mark changes nothing', async () => {
    const ctx = makeDeps({ runTargets: async () => undefined });
    const { incidentId } = (await processStop(ctx.deps, stopEvent('stopper', CH, T0))) as { incidentId: string };
    const oldRow = { incidentId, deviceId: 'near', alertId: 'old-possible', level: 'POSSIBLE' as const, t3: T0, expiresAt: 1, status: 'PENDING' as const, attempts: 1 };
    await ctx.repo.putAlertSent(oldRow);
    // the upgrade replaces the row with a CONFIRMED one under a new alertId
    await ctx.repo.putAlertSent({ ...oldRow, alertId: 'new-confirmed', level: 'CONFIRMED' }, 'POSSIBLE');
    expect(await ctx.repo.claimAlertRetry(incidentId, 'near', 'old-possible', T0 + 10_000, 3_000, 6)).toBe(false);
    await ctx.repo.markAlertSent(incidentId, 'near', 'old-possible');
    expect(ctx.repo.alerts.get(`${incidentId}#near`)).toMatchObject({ alertId: 'new-confirmed', level: 'CONFIRMED', status: 'PENDING' });
  });

  test('a POSSIBLE alert is upgraded to CONFIRMED with a new alertId, also when the POSSIBLE one was never delivered', async () => {
    const state = { failures: 1, calls: 0 };
    const sink: { topic: string; payload: Record<string, unknown> }[] = [];
    const ctx = makeDeps({ runTargets: async () => undefined, iot: failingIot(state, sink) });
    const { incidentId } = (await processStop(ctx.deps, stopEvent('stopper', CH, T0))) as { incidentId: string };
    ctx.repo.putPosition(phone('near', CH, 700, ctx.deps.now()));
    await runTargets(ctx.deps, incidentId);                                 // POSSIBLE chime fails to publish: row PENDING
    const possibleId = ctx.repo.alerts.get(`${incidentId}#near`)!.alertId;
    await processStop(ctx.deps, stopEvent('stopper', CH, T0 + 1000, { type: 'SOS', rule: undefined }));
    ctx.repo.putPosition(phone('near', CH, 700, ctx.deps.now()));
    const r = await runTargets(ctx.deps, incidentId);
    expect(r).toMatchObject({ sent: 1 });
    expect(sink).toHaveLength(1);
    expect(sink[0].payload).toMatchObject({ level: 'CONFIRMED' });
    expect(sink[0].payload.alertId).not.toBe(possibleId);
    expect(ctx.repo.alerts.get(`${incidentId}#near`)).toMatchObject({ level: 'CONFIRMED', status: 'SENT' });
  });

  test('POSSIBLE delivered, then CONFIRMED: the one allowed second alert still goes out, and only once', async () => {
    const ctx = makeDeps({ runTargets: async () => undefined });
    const { incidentId } = (await processStop(ctx.deps, stopEvent('stopper', CH, T0))) as { incidentId: string };
    ctx.repo.putPosition(phone('near', CH, 700, ctx.deps.now()));
    expect(await runTargets(ctx.deps, incidentId)).toMatchObject({ sent: 1 });
    await processStop(ctx.deps, stopEvent('stopper', CH, T0 + 1000, { type: 'SOS', rule: undefined }));
    ctx.deps.clock.advance(1_000);
    ctx.repo.putPosition(phone('near', CH, 700, ctx.deps.now()));
    expect(await runTargets(ctx.deps, incidentId)).toMatchObject({ sent: 1 });
    expect(await runTargets(ctx.deps, incidentId)).toMatchObject({ sent: 0 });
    expect(ctx.published.map((p) => (p.payload as { level: string }).level)).toEqual(['POSSIBLE', 'CONFIRMED']);
  });
});
