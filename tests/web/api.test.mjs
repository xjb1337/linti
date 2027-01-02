import test from 'node:test';
import assert from 'node:assert/strict';
import { createFakeJsonResponse, installWebTestGlobals } from './helpers.mjs';

const { doc, timers, resetTimers } = installWebTestGlobals({ useFakeTimers: true });

const { createApiClient } = await import('../../app/src/main/assets/web/api.js');
const { closeOverlayModals } = await import('../../app/src/main/assets/web/layout.js');

test('closeOverlayModals invokes __lintiClose on overlay children', () => {
  let closed = false;
  const child = { __lintiClose: () => { closed = true; } };
  closeOverlayModals({ children: [child] });
  assert.equal(closed, true);
});

test('createPracticeSession omits questionIds when empty or absent and preserves non-empty lists', async () => {
  const sentBodies = [];
  globalThis.fetch = async (_url, init) => {
    sentBodies.push(JSON.parse(init.body));
    return createFakeJsonResponse(200, { questions: [], mode: 'SEQUENCE' });
  };

  const api = createApiClient();
  await api.createPracticeSession({ bankId: 1, mode: 'SEQUENCE', questionIds: [] });
  await api.createPracticeSession({ bankId: 1, mode: 'RANDOM' });
  await api.createPracticeSession({ paperId: 42 });
  await api.createPracticeSession({ questionIds: [10, 20], shuffleOptions: true });

  assert.equal('questionIds' in sentBodies[0], false);
  assert.equal('questionIds' in sentBodies[1], false);
  assert.equal('questionIds' in sentBodies[2], false);
  assert.deepEqual(sentBodies[3].questionIds, [10, 20]);
  assert.equal(sentBodies[3].shuffleOptions, true);
});

test('discardExamDraft passes baseRevision query param and all non-auth write requests carry X-Linti-Session-Scope', async () => {
  const calls = [];
  globalThis.fetch = async (url, init) => {
    calls.push({
      url,
      method: init.method || 'GET',
      scope: init.headers?.['X-Linti-Session-Scope'] ?? null,
    });
    return createFakeJsonResponse(200, { ok: true, isCorrect: true, authenticated: true });
  };

  const api = createApiClient({ getSessionScope: () => 'scope-abc-123' });

  await api.discardExamDraft('draft-9', 7);
  await api.saveNote(1, 'hello');
  await api.toggleFavorite(1);
  await api.reviewFlashcard(1, 'GOOD');
  await api.pair('123456');
  await api.logout();
  await api.getSummary();

  const discardCall = calls.find((c) => c.method === 'DELETE');
  assert.equal(discardCall.url, '/api/exam/drafts/draft-9?baseRevision=7');
  assert.equal(discardCall.scope, 'scope-abc-123');

  const writeCalls = calls.filter(
    (c) => c.method !== 'GET' && c.url !== '/api/auth/pair' && c.url !== '/api/auth/logout',
  );
  assert.ok(writeCalls.length >= 4);
  for (const call of writeCalls) {
    assert.equal(call.scope, 'scope-abc-123', `missing session scope on ${call.method} ${call.url}`);
  }

  assert.equal(calls.find((c) => c.url === '/api/auth/pair').scope, null);
  assert.equal(calls.find((c) => c.url === '/api/auth/logout').scope, null);
  assert.equal(calls.find((c) => c.method === 'GET').scope, null);

  await api.discardExamDraft('draft-10');
  assert.equal(calls.at(-1).url, '/api/exam/drafts/draft-10');
});

test('subscribeEvents revokes on first failure when auth is invalid', async () => {
  resetTimers();
  let authProbes = 0;
  let unauthorizedCount = 0;
  const instances = [];

  class FakeEventSource {
    constructor(url) {
      this.url = url;
      this.listeners = {};
      this.closed = false;
      instances.push(this);
    }
    addEventListener(name, fn) {
      this.listeners[name] = fn;
    }
    close() {
      this.closed = true;
    }
  }
  globalThis.EventSource = FakeEventSource;
  globalThis.fetch = async (url) => {
    assert.equal(url, '/api/auth/status');
    authProbes += 1;
    return createFakeJsonResponse(200, { authenticated: false });
  };

  const api = createApiClient({
    onUnauthorized: () => {
      unauthorizedCount += 1;
    },
  });

  const statuses = [];
  api.subscribeEvents({
    sinceRev: 5,
    onStatus: (s) => statuses.push(s),
  });

  assert.equal(instances.length, 1);
  instances[0].onerror();
  await new Promise((r) => setImmediate(r));

  assert.equal(authProbes, 1);
  assert.equal(unauthorizedCount, 1);
  assert.equal(statuses[0], 'error');
  assert.equal(timers.filter((t) => !t.cleared).length, 0);
});

test('subscribeEvents backs off quickly before emitting degraded status and avoids probe loops when auth is valid', async () => {
  resetTimers();
  let nowMs = 1_000_000;
  let authProbes = 0;
  const instances = [];
  const statuses = [];

  class FakeEventSource {
    constructor(url) {
      this.url = url;
      this.closed = false;
      this.readyState = 0;
      instances.push(this);
    }
    addEventListener() {}
    close() {
      this.closed = true;
      this.readyState = 2;
    }
  }
  globalThis.EventSource = FakeEventSource;
  globalThis.fetch = async (url) => {
    assert.equal(url, '/api/auth/status');
    authProbes += 1;
    return createFakeJsonResponse(200, { authenticated: true });
  };

  const api = createApiClient();
  const sub = api.subscribeEvents({
    sinceRev: 10,
    now: () => nowMs,
    onStatus: (status, info) => statuses.push({ status, info }),
  });

  instances[0].onerror();
  await new Promise((r) => setImmediate(r));

  assert.equal(authProbes, 1);
  assert.equal(statuses.at(-1).status, 'error');
  const activeTimers1 = timers.filter((t) => !t.cleared);
  assert.equal(activeTimers1.length, 1);
  assert.equal(activeTimers1[0].delay, 2_000);

  nowMs += 2_000;
  activeTimers1[0].fn();
  assert.equal(instances.length, 2);
  instances[1].onerror();
  await new Promise((r) => setImmediate(r));

  assert.equal(authProbes, 1);
  assert.equal(statuses.at(-1).status, 'error');
  const activeTimers2 = timers.filter((t) => !t.cleared);
  assert.equal(activeTimers2.at(-1).delay, 4_000);

  nowMs += 4_000;
  activeTimers2.at(-1).fn();
  assert.equal(instances.length, 3);
  instances[2].onerror();
  await new Promise((r) => setImmediate(r));

  assert.equal(authProbes, 2);
  assert.equal(statuses.at(-1).status, 'degraded');
  assert.match(statuses.at(-1).info.message, /连接数已满|受限/);
  const activeTimers3 = timers.filter((t) => !t.cleared);
  assert.equal(activeTimers3.at(-1).delay, 60_000);

  nowMs += 10_000;
  activeTimers3.at(-1).fn();
  assert.equal(instances.length, 4);
  instances[3].onerror();
  await new Promise((r) => setImmediate(r));

  assert.equal(authProbes, 2);
  assert.equal(statuses.at(-1).status, 'degraded');
  const activeTimers4 = timers.filter((t) => !t.cleared);
  assert.equal(activeTimers4.at(-1).delay, 60_000);

  activeTimers4.at(-1).fn();
  const openInstance = instances.at(-1);
  openInstance.readyState = 1;
  openInstance.onopen();
  assert.equal(statuses.at(-1).status, 'open');

  openInstance.onerror();
  await new Promise((r) => setImmediate(r));
  assert.equal(authProbes, 3);
  assert.equal(statuses.at(-1).status, 'error');
  assert.equal(timers.filter((t) => !t.cleared).at(-1).delay, 2_000);

  sub.close();
});

test('subscribeEvents resets backoff immediately on visibilitychange back to visible and cleans up listener', async () => {
  resetTimers();
  const instances = [];

  class FakeEventSource {
    constructor(url) {
      this.url = url;
      this.readyState = 0;
      instances.push(this);
    }
    addEventListener() {}
    close() {
      this.readyState = 2;
    }
  }
  globalThis.EventSource = FakeEventSource;
  globalThis.fetch = async () => createFakeJsonResponse(200, { authenticated: true });

  const beforeListeners = doc.listenerCount('visibilitychange');
  const api = createApiClient();
  const sub = api.subscribeEvents({ sinceRev: 1 });
  assert.equal(doc.listenerCount('visibilitychange'), beforeListeners + 1);
  assert.equal(instances.length, 1);

  for (let i = 0; i < 3; i += 1) {
    instances.at(-1).onerror();
    await new Promise((r) => setImmediate(r));
    if (i < 2) {
      const t = timers.filter((item) => !item.cleared).at(-1);
      t.cleared = true;
      t.fn();
    }
  }
  assert.equal(timers.filter((t) => !t.cleared).at(-1).delay, 60_000);

  doc.visibilityState = 'visible';
  doc.dispatchEvent('visibilitychange');
  assert.equal(instances.length, 4);
  assert.equal(timers.filter((t) => !t.cleared).length, 0);

  sub.close();
  assert.equal(doc.listenerCount('visibilitychange'), beforeListeners);
});
