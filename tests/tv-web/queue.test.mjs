import {test} from 'node:test';
import assert from 'node:assert/strict';
import {CommandQueue, RequestError} from '../../app/src/main/assets/tv-web/queue.js';

const client = {clientToken: 'c'.repeat(32), sessionId: 'test', generation: 1, nextSeq: 1};
const state = {active: true, sessionId: 'test', generation: 1, lastSeq: 1, lastStatus: 'COMMITTED'};
const options = transport => ({transport, wait: async () => {}});
test('concurrent insert/delete/action serialize with increasing seq', async () => {
  let inFlight = 0; const bodies = [];
  const q = new CommandQueue(client, options(async (_, token, body) => {
    assert.equal(++inFlight, 1); assert.equal(token, client.clientToken); bodies.push(body);
    await new Promise(r => setImmediate(r)); inFlight--;
    return {seq: body.seq, status: 'COMMITTED'};
  }));
  await Promise.all([q.submit('insert', '你好 A😀'), q.submit('backspace'), q.submit('editor_action')]);
  assert.deepEqual(bodies.map(b => b.seq), [1, 2, 3]);
  assert.equal(bodies[1].text, undefined);
});
test('lost ACK retries identical command exactly once', async () => {
  const bodies = [];
  const q = new CommandQueue(client, options(async (_, token, body) => {
    bodies.push(body); if (bodies.length === 1) throw new TypeError('offline');
    return {seq: 1, status: 'DUPLICATE'};
  }));
  await q.submit('insert', '你好');
  assert.deepEqual(bodies[0], bodies[1]); assert.equal(q.seq, 2);
});
test('two lost ACKs reconcile actual commit via state without third write', async () => {
  const paths = [];
  const q = new CommandQueue(client, options(async path => {
    paths.push(path); if (path === '/api/state') return state;
    throw new RequestError(503);
  }));
  await q.submit('insert', 'hello');
  assert.deepEqual(paths, ['/api/command', '/api/command', '/api/state']); assert.equal(q.seq, 2);
});
for (const delta of [{lastStatus: 'UNCERTAIN'}, {lastStatus: null}, {generation: 2}, {lastSeq: 0}, {active: false}]) {
  test(`unconfirmed state ends queue and blocks queued writes: ${JSON.stringify(delta)}`, async () => {
    let writes = 0;
    const q = new CommandQueue(client, options(async path => {
      if (path === '/api/state') return {...state, ...delta};
      writes++; throw new TypeError('lost ACK');
    }));
    const first = q.submit('insert', 'a'), second = q.submit('insert', 'b');
    const results = await Promise.allSettled([first, second]);
    assert.ok(results.every(r => r.status === 'rejected')); assert.equal(writes, 2); assert.equal(q.closed, true);
  });
}
for (const code of [400, 413, 429]) test(`HTTP ${code} is not retried and does not consume seq`, async () => {
  let calls = 0;
  const q = new CommandQueue(client, options(async (_, token, body) => {
    if (++calls === 1) throw new RequestError(code);
    assert.equal(body.seq, 1); return {seq: 1, status: 'COMMITTED'};
  }));
  await assert.rejects(q.submit('insert', 'a')); assert.equal(calls, 1); assert.equal(q.closed, false);
  await q.submit('insert', 'b'); assert.equal(q.seq, 2);
});
test('401/409 and malformed ACK close queue without retry', async () => {
  for (const result of [401, 409, {seq: 2, status: 'COMMITTED'}, {seq: 1, status: 'UNCERTAIN'}]) {
    let calls = 0;
    const q = new CommandQueue(client, options(async () => {
      calls++; if (typeof result === 'number') throw new RequestError(result); return result;
    }));
    await assert.rejects(q.submit('backspace')); assert.equal(calls, 1); assert.equal(q.closed, true);
  }
});
test('write pacing includes retries and queued actions', async () => {
  let time = 0; const timestamps = [];
  const q = new CommandQueue(client, {now: () => time, wait: async ms => {time += ms;}, transport: async (_, token, body) => {
    timestamps.push(time); if (timestamps.length === 1) throw new TypeError('lost');
    return {seq: body.seq, status: 'COMMITTED'};
  }});
  await Promise.all([q.submit('backspace'), q.submit('backspace')]);
  assert.deepEqual(timestamps, [0, 150, 300]);
});
test('close during pending ACK prevents acknowledgement clearing caller draft', async () => {
  let resolve;
  const q = new CommandQueue(client, options(() => new Promise(r => {resolve = r;})));
  const pending = q.submit('insert', 'a');
  await new Promise(r => setImmediate(r)); q.close(); resolve({seq: 1, status: 'COMMITTED'});
  await assert.rejects(pending); assert.equal(q.seq, 1);
});
