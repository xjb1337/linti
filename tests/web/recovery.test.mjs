import test from 'node:test';
import assert from 'node:assert/strict';
import { createApiClient } from '../../app/src/main/assets/web/api.js';
import { createAnswerOutbox, shouldRetryExamSave } from '../../app/src/main/assets/web/state.js';

const store = new Map();
globalThis.window = {
  setTimeout, clearTimeout,
  sessionStorage: {
    getItem: key => store.get(key),
    setItem: (key, value) => store.set(key, value),
    removeItem: key => store.delete(key),
  },
};
const entry = id => ({ submissionId: id, questionId: 1, answer: 'A', practiceSessionId: 'round' });

test('queued answers survive reload, only for the paired session, and keep their original IDs', async () => {
  const outbox = createAnswerOutbox('a');
  outbox.add(entry('one'));
  outbox.add(entry('one'));
  const send = async item => {
    assert.equal(item.sessionScope, 'a');
    assert.equal(item.submissionId, 'one');
    assert.equal(item.practiceSessionId, 'round');
    return { isCorrect: true };
  };
  assert.equal((await createAnswerOutbox('b').flush(send)).length, 0);
  assert.equal((await createAnswerOutbox('a').flush(send)).length, 1);
  assert.equal((await createAnswerOutbox('a').flush(send)).length, 0);
});

test('one active drain, no lost concurrent enqueue, transient failures survive', async () => {
  const box = createAnswerOutbox('c');
  box.add(entry('old'));
  const sent = [];
  const send = async item => {
    sent.push(item.submissionId);
    if (item.submissionId === 'old') box.add(entry('new'));
    else throw { status: 503 };
    return { isCorrect: true };
  };
  await Promise.all([box.flush(send), box.flush(send)]);
  assert.deepEqual(sent, ['old', 'new']);
  for (const status of [0, 401, 429]) {
    assert.equal((await box.flush(async () => { throw { status }; })).length, 0);
  }
  assert.equal((await box.flush(async () => ({ isCorrect: false }))).length, 1);
});

test('exam reconnect only retries a dirty unblocked draft', () => {
  const draft = { examDraftId: '1', examDirty: true };
  assert.equal(shouldRetryExamSave(draft, false, false), true);
  assert.equal(shouldRetryExamSave(draft, true, false), false);
  assert.equal(shouldRetryExamSave(draft, false, true), false);
  assert.equal(shouldRetryExamSave({ ...draft, examConflict: {} }, false, false), false);
  assert.equal(shouldRetryExamSave({ ...draft, examDirty: false }, false, false), false);
});

test('interrupted practice response remains retryable even after receiving HTTP headers', async t => {
  const client = createApiClient();
  t.after(() => client.stopReconnect());
  t.mock.method(globalThis, 'fetch', async (_, init) => {
    assert.equal(JSON.parse(init.body).sessionScope, 'a');
    return new Response('{', { headers: { 'Content-Type': 'application/json' } });
  });
  await assert.rejects(client.submitAnswer({ ...entry('retry'), sessionScope: 'a' }), { code: 'NETWORK_ERROR' });
  assert.equal(client.getConnectionStatus(), 'reconnecting');
});

test('invalid entries do not block recovery and closing a session stops pending replay', async () => {
  const box = createAnswerOutbox('closed');
  assert.equal(box.add({ ...entry('wrong'), sessionScope: 'wrong' }), false);
  box.add(entry('missing'));
  box.add(entry('valid'));
  const rejected = [];
  const result = await box.flush(async item => {
    if (item.submissionId === 'missing') throw { status: 404 };
    box.close();
    return { isCorrect: true };
  }, item => rejected.push(item.submissionId));
  assert.deepEqual(rejected, ['missing']);
  assert.deepEqual(result, []);
  assert.equal(box.add(entry('late')), false);
});

test('re-pairing in another tab must not emit restored before rejecting stale session', async t => {
  const states = [];
  const client = createApiClient({
    onConnectionChange: status => states.push(status),
    onUnauthorized: () => states.push('expired'),
    getSessionScope: () => 'old',
  });
  t.after(() => client.stopReconnect());
  t.mock.method(globalThis, 'fetch', async () => Response.json({ authenticated: true, sessionScope: 'new' }));
  await assert.rejects(client.getAuthStatus(), { code: 'SESSION_CHANGED' });
  assert.deepEqual(states, ['expired']);
});

test('staging persists before POST and excludes inflight answers from recovery until settlement', async () => {
  const box = createAnswerOutbox('pair');
  const answer = entry('pending');
  assert.ok(box.stage(answer));
  const afterReload = createAnswerOutbox('pair');
  const send = async () => ({ isCorrect: true });
  assert.deepEqual(await box.flush(send), []);
  assert.equal((await afterReload.flush(send)).length, 1);
  box.finish(answer.submissionId, false);
  assert.equal((await box.flush(send)).length, 1);
  box.stage(entry('ack'));
  box.finish('ack', true);
  assert.deepEqual(await createAnswerOutbox('pair').flush(send), []);
});

test('exam PUT and submission retain the active pairing scope and base revision', async t => {
  const client = createApiClient({ getSessionScope: () => 'scope' });
  const writes = [];
  t.mock.method(globalThis, 'fetch', async (_, init) => {
    writes.push([init.headers['X-Linti-Session-Scope'], JSON.parse(init.body).baseRevision]);
    return Response.json({ revision: 4 });
  });
  await client.saveExamDraft(1, { baseRevision: 3 });
  await client.submitExam(1, { baseRevision: 3 });
  assert.deepEqual(writes, [['scope', 3], ['scope', 3]]);
});
