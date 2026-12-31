import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createMemoryStorage, createStrictFakeDocument } from './helpers.mjs';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const WEB_DIR = path.resolve(__dirname, '../../app/src/main/assets/web');

function readWebFile(name) {
  return fs.readFileSync(path.join(WEB_DIR, name), 'utf8');
}

function makeResponse(status, body) {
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

class FakeNode {}
globalThis.Node = FakeNode;

function createDocWithEvents() {
  const base = createStrictFakeDocument();
  const listeners = new Map();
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
    if (!node.remove) {
      node.remove = () => {};
    }
    const origAppend = node.appendChild;
    node.appendChild = (child) => origAppend.call(node, wrap(child));
    return node;
  };
  return {
    ...base,
    visibilityState: 'visible',
    activeElement: null,
    getElementById: () => null,
    createElement: (tag) => wrap(base.createElement(tag)),
    createElementNS: (ns, tag) => wrap(base.createElementNS(ns, tag)),
    createDocumentFragment: () => wrap(base.createDocumentFragment()),
    createTextNode: (text) => wrap(base.createTextNode(text)),
    addEventListener(name, fn) {
      if (!listeners.has(name)) listeners.set(name, new Set());
      listeners.get(name).add(fn);
    },
    removeEventListener(name, fn) {
      listeners.get(name)?.delete(fn);
    },
    dispatchEvent(name) {
      for (const fn of Array.from(listeners.get(name) || [])) fn();
    },
    listenerCount(name) {
      return listeners.get(name)?.size || 0;
    },
  };
}

const timers = [];
let nextTimerId = 1;
const doc = createDocWithEvents();
globalThis.document = doc;
globalThis.window = {
  localStorage: createMemoryStorage(),
  sessionStorage: createMemoryStorage(),
  location: { hash: '' },
  setTimeout(fn, delay) {
    const id = nextTimerId++;
    timers.push({ id, fn, delay, cleared: false });
    return id;
  },
  clearTimeout(id) {
    const item = timers.find((t) => t.id === id);
    if (item) item.cleared = true;
  },
  addEventListener() {},
  removeEventListener() {},
};

const { createApiClient } = await import('../../app/src/main/assets/web/api.js');
const {
  getFlashcardState,
  resetFlashcardViewCache,
  markFlashcardLocalReview,
  shouldSuppressFlashcardSyncEvent,
} = await import('../../app/src/main/assets/web/flashcards.js');
const { closeOverlayModals } = await import('../../app/src/main/assets/web/layout.js');

test('app.js companion callbacks use getCurrentQuestion and never reference currentQuizQuestion', () => {
  const src = readWebFile('app.js');
  assert.equal(src.includes('currentQuizQuestion'), false, 'undefined currentQuizQuestion must not exist');
  assert.match(src, /onNoteSaved:[\s\S]{0,600}getCurrentQuestion\(\)/);
  assert.match(src, /onAiCached:[\s\S]{0,400}getCurrentQuestion\(\)/);
});

test('app.js preserves masteryThreshold: null instead of coercing to 2', () => {
  const src = readWebFile('app.js');
  assert.equal(src.includes('Number(prefs.masteryThreshold) || 2'), false);
  assert.match(src, /prefs\.masteryThreshold === null/);
});

test('app.js renderOverlays cleans modals via closeOverlayModals and exam.js attaches __lintiClose', () => {
  const appSrc = readWebFile('app.js');
  const examSrc = readWebFile('exam.js');
  assert.match(appSrc, /function renderOverlays\(\)\s*\{\s*if \(!overlayRoot\) return;\s*closeOverlayModals\(overlayRoot\);/);
  assert.match(examSrc, /backdrop\.__lintiClose = close;/);
  assert.match(examSrc, /api\.discardExamDraft\(draft\.draftId,\s*draft\.revision\)/);
  assert.match(examSrc, /err\?\.status === 409/);

  let closed = false;
  const child = { __lintiClose: () => { closed = true; } };
  closeOverlayModals({ children: [child] });
  assert.equal(closed, true);
});

test('flashcard SSE self-echo suppression preserves loadedKey and expires cleanly', () => {
  resetFlashcardViewCache({ clearData: true });
  assert.equal(shouldSuppressFlashcardSyncEvent(1000), false);

  markFlashcardLocalReview(1000);
  assert.equal(shouldSuppressFlashcardSyncEvent(2500), true);
  assert.equal(shouldSuppressFlashcardSyncEvent(5000), false);

  const fc = getFlashcardState();
  fc.loaded = true;
  fc.loadedKey = '42';
  fc.reviewedSession = 5;
  fc.forgottenTailIds = [9];

  // Background SSE reload keeps loadedKey and session state.
  resetFlashcardViewCache();
  assert.equal(getFlashcardState().loaded, false);
  assert.equal(getFlashcardState().loadedKey, '42');
  assert.equal(getFlashcardState().reviewedSession, 5);
  assert.deepEqual(getFlashcardState().forgottenTailIds, [9]);

  // Explicit scope change clears loadedKey.
  resetFlashcardViewCache({ resetScope: true });
  assert.equal(getFlashcardState().loadedKey, null);

  // Logout clearData resets suppression and state.
  resetFlashcardViewCache({ clearData: true });
  assert.equal(shouldSuppressFlashcardSyncEvent(1500), false);
});

test('discardExamDraft passes baseRevision query param and all non-auth write requests carry X-Linti-Session-Scope', async () => {
  const calls = [];
  globalThis.fetch = async (url, init) => {
    calls.push({
      url,
      method: init.method || 'GET',
      scope: init.headers?.['X-Linti-Session-Scope'] ?? null,
    });
    return makeResponse(200, { ok: true, isCorrect: true, authenticated: true });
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

  const pairCall = calls.find((c) => c.url === '/api/auth/pair');
  const logoutCall = calls.find((c) => c.url === '/api/auth/logout');
  const getCall = calls.find((c) => c.method === 'GET');
  assert.equal(pairCall.scope, null);
  assert.equal(logoutCall.scope, null);
  assert.equal(getCall.scope, null);

  // Without baseRevision, query param is omitted cleanly.
  await api.discardExamDraft('draft-10');
  assert.equal(calls.at(-1).url, '/api/exam/drafts/draft-10');
});

test('subscribeEvents resets backoff immediately on visibilitychange back to visible and cleans up listener', async () => {
  timers.length = 0;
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
  globalThis.fetch = async () => makeResponse(200, { authenticated: true });

  const beforeListeners = doc.listenerCount('visibilitychange');
  const api = createApiClient();
  const sub = api.subscribeEvents({ sinceRev: 1 });
  assert.equal(doc.listenerCount('visibilitychange'), beforeListeners + 1);
  assert.equal(instances.length, 1);

  // Trigger 3 consecutive errors to reach degraded 60s backoff.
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

  // Returning to foreground immediately cancels slow backoff and reconnects.
  doc.visibilityState = 'visible';
  doc.dispatchEvent('visibilitychange');
  assert.equal(instances.length, 4);
  assert.equal(timers.filter((t) => !t.cleared).length, 0);

  // Closing removes the visibilitychange listener cleanly.
  sub.close();
  assert.equal(doc.listenerCount('visibilitychange'), beforeListeners);
});
