import test from 'node:test';
import assert from 'node:assert/strict';
import { createApiClient } from '../../app/src/main/assets/web/api.js';
import { createAnswerOutbox, shouldRetryExamSave } from '../../app/src/main/assets/web/state.js';
import { cleanupQuiz, submitAnswer } from '../../app/src/main/assets/web/quiz.js';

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

function practiceContext() {
  const questions = [1, 2, 3].map(id => ({ id, type: 'SINGLE', answer: 'A' }));
  return {
    state: {
      route: 'quiz', preferences: { autoAdvanceOnCorrect: true },
      quiz: { questions, currentIndex: 0, mode: 'SEQUENCE' },
    },
    api: { submitAnswer: async () => ({ isCorrect: true }) },
    saveSnapshot() {},
  };
}

test('late correct reply cannot skip the question reached by manual navigation', async t => {
  const timers = t.mock.method(window, 'setTimeout', () => 1);
  const ctx = practiceContext();
  const quiz = ctx.state.quiz;
  const pending = submitAnswer(ctx, quiz.questions[0], 'A', { allowAutoAdvance: true });
  quiz.currentIndex = 1;
  await pending;
  assert.equal(quiz.questions[0].state.lastAttempt.isCorrect, true);
  assert.equal(timers.mock.callCount(), 0);
});

test('a previous round cannot unlock the same question being submitted in a new round', async () => {
  const ctx = practiceContext();
  const pending = submitAnswer(ctx, ctx.state.quiz.questions[0], 'A');
  ctx.state.quiz = { ...practiceContext().state.quiz, submittingIds: new Set([1]), submittingId: 1 };
  await pending;
  assert.ok(ctx.state.quiz.submittingIds.has(1));
  assert.equal(ctx.state.quiz.submittingId, 1);
});

test('full session storage does not claim offline answers are durable or lock the question', async t => {
  const ctx = practiceContext();
  ctx.answerOutbox = createAnswerOutbox('quota');
  ctx.state.connectionStatus = 'disconnected';
  const messages = [];
  ctx.toast = (message, level) => messages.push(level);
  t.mock.method(window.sessionStorage, 'setItem', () => { throw new Error('quota'); });
  const question = ctx.state.quiz.questions[0];
  await submitAnswer(ctx, question, 'A');
  assert.deepEqual(messages, ['error']);
  assert.equal(question.state?.lastAttempt, undefined);
  assert.deepEqual(await ctx.answerOutbox.flush(ctx.api.submitAnswer), []);
});

for (const [name, response] of [
  ['service unavailable', () => Response.json({ error: 'busy' }, { status: 503 })],
  ['missing auth state', () => Response.json({})],
]) {
  test('reconnect probe keeps retrying on ' + name, async t => {
    const client = createApiClient({ getSessionScope: () => 'paired' });
    t.after(() => client.stopReconnect());
    t.mock.method(globalThis, 'fetch', response);
    await assert.rejects(client.retryNow());
    assert.equal(client.getConnectionStatus(), 'reconnecting');
  });
}

test('probe failure cannot invalidate pairing through an error body', async t => {
  const expired = [];
  const client = createApiClient({
    getSessionScope: () => 'paired',
    onUnauthorized: error => expired.push(error),
  });
  t.after(() => client.stopReconnect());
  for (const authenticated of [false, true]) {
    const mock = t.mock.method(globalThis, 'fetch', async () => Response.json({ authenticated }, { status: 503 }));
    await assert.rejects(client.retryNow(), { status: 503 });
    assert.notEqual(client.getConnectionStatus(), 'connected');
    assert.deepEqual(expired, []);
    mock.mock.restore();
  }
});

test('lost online reply with full storage retries in memory with the original submission ID', async t => {
  const ctx = practiceContext();
  ctx.answerOutbox = createAnswerOutbox('full-online');
  ctx.state.connectionStatus = 'connected';
  t.mock.method(window.sessionStorage, 'setItem', () => { throw new Error('quota'); });
  let sent;
  ctx.api.submitAnswer = async payload => {
    sent = payload.submissionId;
    throw { status: 0 };
  };
  const question = ctx.state.quiz.questions[0];
  await submitAnswer(ctx, question, 'A');
  assert.ok(sent);
  assert.equal(question.state?.lastAttempt?.submissionId, sent);
  const retries = await ctx.answerOutbox.flush(async () => ({ isCorrect: true }));
  assert.deepEqual(retries.map(({ item }) => item.submissionId), [sent]);
});

test('replaying an offline answer never sends an obsolete reading position', async t => {
  const ctx = practiceContext();
  ctx.sessionScope = 'replay';
  ctx.answerOutbox = createAnswerOutbox(ctx.sessionScope);
  ctx.state.connectionStatus = 'disconnected';
  ctx.state.quiz.currentIndex = 1;
  await submitAnswer(ctx, ctx.state.quiz.questions[1], 'A');
  ctx.state.quiz.currentIndex = 2;
  const client = createApiClient();
  const requests = [];
  t.mock.method(globalThis, 'fetch', async (_, init) => {
    requests.push(JSON.parse(init.body));
    return Response.json({ isCorrect: true });
  });
  await createAnswerOutbox(ctx.sessionScope).flush(item => client.submitAnswer(item));
  assert.equal(requests.length, 1);
  assert.equal(requests[0].questionId, 2);
  assert.equal(requests[0].submissionId, ctx.state.quiz.questions[1].state.lastAttempt.submissionId);
  assert.equal('currentIndex' in requests[0], false);
});

test('online answer still saves position and advances once with durable staging', async t => {
  const ctx = practiceContext();
  t.after(cleanupQuiz);
  const timers = t.mock.method(window, 'setTimeout', () => 1);
  ctx.answerOutbox = createAnswerOutbox('normal');
  let sent;
  ctx.api.submitAnswer = async payload => {
    sent = payload;
    return { isCorrect: true };
  };
  await submitAnswer(ctx, ctx.state.quiz.questions[0], 'A', { allowAutoAdvance: true });
  assert.equal(sent.currentIndex, 0);
  assert.equal(timers.mock.callCount(), 1);
  assert.deepEqual(await createAnswerOutbox('normal').flush(ctx.api.submitAnswer), []);
});
