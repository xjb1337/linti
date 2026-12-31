import test from 'node:test';
import assert from 'node:assert/strict';
import { createMemoryStorage, createStrictFakeDocument } from './helpers.mjs';

const timers = [];
let nextTimerId = 1;

function fakeSetTimeout(fn, delay) {
  const id = nextTimerId++;
  timers.push({ id, fn, delay, cleared: false });
  return id;
}

function fakeClearTimeout(id) {
  const item = timers.find((t) => t.id === id);
  if (item) item.cleared = true;
}

class FakeNode {}
globalThis.Node = FakeNode;

function makeTestDoc() {
  const base = createStrictFakeDocument();
  const wrap = (node) => {
    if (!node || typeof node !== 'object') return node;
    Object.setPrototypeOf(node, FakeNode.prototype);
    if (!('firstChild' in node)) {
      Object.defineProperty(node, 'firstChild', {
        get() { return node.children[0] ?? null; },
      });
    }
    if (!node.removeChild) {
      node.removeChild = (child) => {
        const idx = node.children.indexOf(child);
        if (idx >= 0) node.children.splice(idx, 1);
        return child;
      };
    }
    const origAppend = node.appendChild;
    node.appendChild = (child) => origAppend.call(node, wrap(child));
    return node;
  };
  return {
    ...base,
    activeElement: null,
    getElementById: () => null,
    createElement: (tag) => wrap(base.createElement(tag)),
    createElementNS: (ns, tag) => wrap(base.createElementNS(ns, tag)),
    createDocumentFragment: () => wrap(base.createDocumentFragment()),
    createTextNode: (text) => wrap(base.createTextNode(text)),
  };
}

globalThis.document = makeTestDoc();

globalThis.window = {
  localStorage: createMemoryStorage(),
  sessionStorage: createMemoryStorage(),
  location: { hash: '' },
  setTimeout: fakeSetTimeout,
  clearTimeout: fakeClearTimeout,
  addEventListener() {},
  removeEventListener() {},
};

const { createApiClient } = await import('../../app/src/main/assets/web/api.js');
const {
  renderBankBrowse,
  invalidateLibraryCache,
  isLibraryRouteBankScoped,
  resetLibraryCache,
} = await import('../../app/src/main/assets/web/library.js');
const {
  getFlashcardState,
  resetFlashcardViewCache,
} = await import('../../app/src/main/assets/web/flashcards.js');
const {
  renderPapersView,
  resetPapersViewCache,
} = await import('../../app/src/main/assets/web/papers.js');

function resetTimers() {
  timers.length = 0;
}

function makeFakeResponse(status, body) {
  return {
    ok: status >= 200 && status < 300,
    status,
    headers: { get: () => 'application/json' },
    async text() {
      return JSON.stringify(body);
    },
    async json() {
      return body;
    },
  };
}

test('createPracticeSession omits questionIds when empty or absent and preserves non-empty lists', async () => {
  const sentBodies = [];
  globalThis.fetch = async (_url, init) => {
    sentBodies.push(JSON.parse(init.body));
    return makeFakeResponse(200, { questions: [], mode: 'SEQUENCE' });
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
    return makeFakeResponse(200, { authenticated: false });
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
  // Let microtask auth probe finish.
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
    return makeFakeResponse(200, { authenticated: true });
  };

  const api = createApiClient();
  const sub = api.subscribeEvents({
    sinceRev: 10,
    now: () => nowMs,
    onStatus: (status, info) => statuses.push({ status, info }),
  });

  // First failure: probes auth (for instant revocation check), stays 'error', schedules 2s fast retry.
  instances[0].onerror();
  await new Promise((r) => setImmediate(r));

  assert.equal(authProbes, 1);
  assert.equal(statuses.at(-1).status, 'error');
  const activeTimers1 = timers.filter((t) => !t.cleared);
  assert.equal(activeTimers1.length, 1);
  assert.equal(activeTimers1[0].delay, 2_000);

  // Second failure: skips redundant auth probe within cooldown, schedules 4s fast retry.
  nowMs += 2_000;
  activeTimers1[0].fn();
  assert.equal(instances.length, 2);
  instances[1].onerror();
  await new Promise((r) => setImmediate(r));

  assert.equal(authProbes, 1);
  assert.equal(statuses.at(-1).status, 'error');
  const activeTimers2 = timers.filter((t) => !t.cleared);
  assert.equal(activeTimers2.at(-1).delay, 4_000);

  // Third consecutive failure: re-probes auth, emits degraded, schedules 60s retry.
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

  // Fourth failure inside 60s cooldown: stays degraded and must NOT re-probe auth.
  nowMs += 10_000;
  activeTimers3.at(-1).fn();
  assert.equal(instances.length, 4);
  instances[3].onerror();
  await new Promise((r) => setImmediate(r));

  assert.equal(authProbes, 2);
  assert.equal(statuses.at(-1).status, 'degraded');
  const activeTimers4 = timers.filter((t) => !t.cleared);
  assert.equal(activeTimers4.at(-1).delay, 60_000);

  // Re-opening resets cooldown and emits open.
  activeTimers4.at(-1).fn();
  const openInstance = instances.at(-1);
  openInstance.readyState = 1;
  openInstance.onopen();
  assert.equal(statuses.at(-1).status, 'open');

  // After onopen, next error probes auth fresh again with fast retry.
  openInstance.onerror();
  await new Promise((r) => setImmediate(r));
  assert.equal(authProbes, 3);
  assert.equal(statuses.at(-1).status, 'error');
  assert.equal(timers.filter((t) => !t.cleared).at(-1).delay, 2_000);

  sub.close();
});

test('invalidateLibraryCache forces re-fetch on unchanged key and queues follow-up when in-flight', async () => {
  resetLibraryCache();
  let browseCalls = 0;
  let resolveSecond = null;
  const root = document.createElement('div');
  const ctx = {
    state: {
      route: 'bank',
      activeBankId: 1,
      bankMeta: { chapters: [] },
      banks: [{ id: 1, name: 'Test' }],
    },
    api: {
      browseQuestions: () => {
        browseCalls += 1;
        if (browseCalls === 2) {
          return new Promise((resolve) => {
            resolveSecond = resolve;
          });
        }
        return Promise.resolve({
          items: [{ id: browseCalls, type: 'SINGLE', stem: `Q${browseCalls}`, options: [], answer: 'A' }],
          total: 1,
          matchedIds: [browseCalls],
        });
      },
    },
    navigate: () => {},
    toast: () => {},
  };

  assert.equal(isLibraryRouteBankScoped('bank'), true);

  renderBankBrowse(root, ctx);
  await new Promise((r) => setImmediate(r));
  assert.equal(browseCalls, 1);

  // Without invalidation, same key does not re-fetch.
  renderBankBrowse(root, ctx);
  await new Promise((r) => setImmediate(r));
  assert.equal(browseCalls, 1);

  // After invalidateLibraryCache('bank'), re-fetch runs immediately.
  invalidateLibraryCache('bank');
  renderBankBrowse(root, ctx);
  assert.equal(browseCalls, 2);

  // Invalidating while request 2 is still in-flight queues request 3.
  invalidateLibraryCache('bank');
  resolveSecond({
    items: [{ id: 2, type: 'SINGLE', stem: 'Q2', options: [], answer: 'A' }],
    total: 1,
    matchedIds: [2],
  });
  await new Promise((r) => setImmediate(r));
  await new Promise((r) => setImmediate(r));
  assert.equal(browseCalls, 3);

  resetLibraryCache();
});

test('flashcard and papers cache resets wipe data when clearData=true', async () => {
  const fc = getFlashcardState();
  fc.loaded = true;
  fc.loadedKey = '1';
  fc.items = [{ questionId: 99, stem: 'secret' }];
  fc.forgottenTailIds = [99];
  fc.reviewedCount = 4;
  fc.nextDueAt = 123456;

  resetFlashcardViewCache();
  assert.equal(getFlashcardState().loaded, false);
  assert.equal(getFlashcardState().items.length, 1);

  resetFlashcardViewCache({ clearData: true });
  assert.deepEqual(getFlashcardState().items, []);
  assert.deepEqual(getFlashcardState().forgottenTailIds, []);
  assert.equal(getFlashcardState().reviewedCount, 0);
  assert.equal(getFlashcardState().nextDueAt, null);

  // Papers cache clearData=true triggers reload and drops stale items.
  let paperCalls = 0;
  const root = document.createElement('div');
  const ctx = {
    state: { route: 'papers', activeBankId: 1, banks: [{ id: 1, name: 'B1' }] },
    api: {
      getPapers: async () => {
        paperCalls += 1;
        return { papers: [{ id: paperCalls, title: `Paper ${paperCalls}`, questionCount: 5 }] };
      },
    },
    navigate: () => {},
    toast: () => {},
  };
  renderPapersView(root, ctx);
  await new Promise((r) => setImmediate(r));
  assert.equal(paperCalls, 1);

  resetPapersViewCache({ clearData: true });
  renderPapersView(root, ctx);
  await new Promise((r) => setImmediate(r));
  assert.equal(paperCalls, 2);
});

