import test from 'node:test';
import assert from 'node:assert/strict';
import { createMemoryStorage } from './helpers.mjs';

class FakeNode {}

function makeFakeDom() {
  const doc = {
    body: null,
    documentElement: null,
    activeElement: null,
    listeners: new Map(),
  };

  function makeNode(tag, nodeType = 1) {
    const node = {
      tagName: String(tag).toUpperCase(),
      nodeType,
      parentNode: null,
      children: [],
      attributes: {},
      dataset: {},
      style: {},
      className: '',
      _text: '',
      value: '',
      checked: false,
      disabled: false,
      selected: false,
      hidden: false,
      open: false,
      scrollTop: 0,
      clientHeight: 560,
      _listeners: new Map(),
      appendChild(child) {
        if (child.parentNode) child.parentNode.removeChild(child);
        this.children.push(child);
        child.parentNode = this;
        return child;
      },
      insertBefore(child, ref) {
        if (child.parentNode) child.parentNode.removeChild(child);
        const idx = ref ? this.children.indexOf(ref) : -1;
        if (idx >= 0) this.children.splice(idx, 0, child);
        else this.children.push(child);
        child.parentNode = this;
        return child;
      },
      removeChild(child) {
        const idx = this.children.indexOf(child);
        if (idx >= 0) this.children.splice(idx, 1);
        child.parentNode = null;
        return child;
      },
      setAttribute(k, v) {
        this.attributes[k] = String(v);
        if (k === 'class') this.className = String(v);
        if (k === 'id') this.id = String(v);
      },
      getAttribute(k) {
        if (k === 'class') return this.className || null;
        return Object.prototype.hasOwnProperty.call(this.attributes, k) ? this.attributes[k] : null;
      },
      removeAttribute(k) {
        delete this.attributes[k];
      },
      getAttributeNames() {
        return Object.keys(this.attributes);
      },
      addEventListener(name, fn) {
        if (!this._listeners.has(name)) this._listeners.set(name, []);
        this._listeners.get(name).push(fn);
      },
      removeEventListener(name, fn) {
        const list = this._listeners.get(name);
        if (!list) return;
        const idx = list.indexOf(fn);
        if (idx >= 0) list.splice(idx, 1);
      },
      dispatch(name, event = {}) {
        const list = (this._listeners.get(name) || []).slice();
        for (const fn of list) fn({ target: this, preventDefault() {}, stopPropagation() {}, ...event });
      },
      focus() { doc.activeElement = this; },
      blur() { if (doc.activeElement === this) doc.activeElement = null; },
      click() {
        this.dispatch('click');
        if (typeof this.onclick === 'function') this.onclick();
      },
      contains(child) {
        if (child === this) return true;
        return this.children.some((c) => c.contains(child));
      },
      querySelectorAll(selector) {
        const wantClass = selector.startsWith('.') ? selector.slice(1) : null;
        const out = [];
        const walk = (n) => {
          for (const child of n.children) {
            if (wantClass && String(child.className || '').split(/\s+/).includes(wantClass)) out.push(child);
            walk(child);
          }
        };
        walk(this);
        return out;
      },
      querySelector(selector) {
        return this.querySelectorAll(selector)[0] || null;
      },
    };
    Object.setPrototypeOf(node, FakeNode.prototype);
    Object.defineProperty(node, 'firstChild', {
      get() { return this.children[0] || null; },
    });
    Object.defineProperty(node, 'childNodes', {
      get() { return this.children; },
    });
    Object.defineProperty(node, 'classList', {
      get() {
        const self = this;
        return {
          contains(name) { return String(self.className || '').split(/\s+/).includes(name); },
          add(name) {
            const parts = new Set(String(self.className || '').split(/\s+/).filter(Boolean));
            parts.add(name);
            self.className = Array.from(parts).join(' ');
          },
          remove(name) {
            const parts = String(self.className || '').split(/\s+/).filter((c) => c && c !== name);
            self.className = parts.join(' ');
          },
          toggle(name, force) {
            const has = this.contains(name);
            const next = force === undefined ? !has : Boolean(force);
            if (next) this.add(name); else this.remove(name);
            return next;
          },
        };
      },
    });
    Object.defineProperty(node, 'textContent', {
      get() {
        if (this.children.length === 0) return this._text;
        return this.children.map((c) => c.textContent).join('');
      },
      set(v) {
        this._text = String(v ?? '');
        this.children = [];
      },
    });
    Object.defineProperty(node, 'innerHTML', {
      get() { throw new Error('Forbidden innerHTML read'); },
      set() { throw new Error('Forbidden innerHTML write'); },
    });
    Object.defineProperty(node, 'outerHTML', {
      set() { throw new Error('Forbidden outerHTML write'); },
    });
    return node;
  }

  doc.createElement = (tag) => makeNode(tag, 1);
  doc.createElementNS = (_ns, tag) => makeNode(tag, 1);
  doc.createDocumentFragment = () => makeNode('#FRAGMENT', 11);
  doc.createTextNode = (text) => {
    const node = makeNode('#TEXT', 3);
    node._text = String(text ?? '');
    return node;
  };
  doc.addEventListener = (name, fn) => {
    if (!doc.listeners.has(name)) doc.listeners.set(name, []);
    doc.listeners.get(name).push(fn);
  };
  doc.removeEventListener = (name, fn) => {
    const list = doc.listeners.get(name);
    if (!list) return;
    const idx = list.indexOf(fn);
    if (idx >= 0) list.splice(idx, 1);
  };
  doc.dispatch = (name, event = {}) => {
    const list = (doc.listeners.get(name) || []).slice();
    let propagationStopped = false;
    const evt = {
      target: event.target || doc.body,
      preventDefault() {},
      stopPropagation() { propagationStopped = true; },
      ...event,
    };
    for (const fn of list) fn(evt);
    return { event: evt, propagationStopped };
  };
  doc.getElementById = (id) => {
    let found = null;
    const walk = (n) => {
      if (found) return;
      if (n.getAttribute && n.getAttribute('id') === id) { found = n; return; }
      for (const child of n.children || []) walk(child);
    };
    walk(doc.body);
    return found;
  };
  doc.querySelectorAll = (selector) => doc.body.querySelectorAll(selector);
  doc.querySelector = (selector) => doc.body.querySelector(selector);

  doc.body = makeNode('body', 1);
  doc.documentElement = makeNode('html', 1);
  doc.documentElement.appendChild(doc.body);
  return doc;
}

globalThis.Node = FakeNode;
globalThis.document = makeFakeDom();
const scheduledTimers = [];
globalThis.window = {
  localStorage: createMemoryStorage(),
  sessionStorage: createMemoryStorage(),
  location: { hash: '' },
  innerWidth: 1440,
  scrollY: 0,
  scrollTo() {},
  setTimeout: (fn, delay) => {
    const id = scheduledTimers.length + 1;
    scheduledTimers.push({ id, fn, delay, cleared: false });
    return id;
  },
  clearTimeout: (id) => {
    const item = scheduledTimers.find((t) => t.id === id);
    if (item) item.cleared = true;
  },
  requestAnimationFrame: (fn) => { fn(); return 1; },
  cancelAnimationFrame() {},
  addEventListener() {},
  removeEventListener() {},
  confirm: () => true,
};

const {
  h,
  icon,
  ROUTES,
  parseHashRoute,
} = await import('../../app/src/main/assets/web/state.js');
const { patchRoot, patchChildren } = await import('../../app/src/main/assets/web/dom-patch.js');
const { fuzzyScore, filterCommands, createCommandPalette } = await import('../../app/src/main/assets/web/command-palette.js');
const { createApiClient } = await import('../../app/src/main/assets/web/api.js');
const {
  renderBankBrowse,
  resetLibraryCache,
} = await import('../../app/src/main/assets/web/library.js');
const {
  renderImportStudio,
  stopImportStudioPolling,
  resetImportStudioCache,
} = await import('../../app/src/main/assets/web/import-studio.js');

/* ── DOM patch / A6 local patch ───────────────────────────────── */

test('patchRoot preserves input identity, focus, value and refreshes listeners in place', () => {
  const root = document.createElement('div');
  document.body.appendChild(root);
  let firstClicks = 0;
  let secondClicks = 0;

  const treeA = h(
    'div',
    { className: 'card is-a' },
    h('input', { id: 'search', className: 'input', value: 'hello' }),
    h('button', { className: 'btn', onClick: () => { firstClicks += 1; } }, '保存'),
  );
  patchRoot(root, treeA);
  const inputA = root.querySelector('.input');
  inputA.focus();
  assert.equal(document.activeElement, inputA);
  assert.equal(inputA.value, 'hello');

  const treeB = h(
    'div',
    { className: 'card is-b' },
    h('input', { id: 'search', className: 'input is-changed', value: 'hello' }),
    h('button', { className: 'btn btn-primary', onClick: () => { secondClicks += 1; } }, '保存'),
  );
  patchRoot(root, treeB);
  const inputB = root.querySelector('.input');
  assert.equal(inputB, inputA, 'input node identity must be reused');
  assert.equal(document.activeElement, inputA, 'focus must stay on the input');
  assert.equal(inputA.value, 'hello');
  assert.equal(root.querySelector('.card').className, 'card is-b');
  assert.ok(inputB.className.includes('is-changed'));

  const button = root.querySelector('.btn');
  button.click();
  assert.equal(firstClicks, 0, 'old listener must be removed');
  assert.equal(secondClicks, 1, 'new listener must be attached');
});

test('patchChildren reconciles keyed rows without duplicating existing nodes', () => {
  const root = document.createElement('div');
  const rowA = h('div', { dataset: { patchKey: 'a' }, className: 'row' }, 'A');
  const rowB = h('div', { dataset: { patchKey: 'b' }, className: 'row' }, 'B');
  patchChildren(root, [rowA, rowB]);
  assert.equal(root.children.length, 2);

  const nextA = h('div', { dataset: { patchKey: 'a' }, className: 'row is-updated' }, 'A2');
  const nextB = h('div', { dataset: { patchKey: 'b' }, className: 'row' }, 'B2');
  const nextC = h('div', { dataset: { patchKey: 'c' }, className: 'row' }, 'C');
  patchChildren(root, [nextB, nextA, nextC]);
  assert.equal(root.children.length, 3);
  assert.equal(root.children[0], rowB);
  assert.equal(root.children[1], rowA);
  assert.equal(root.children[0].textContent, 'B2');
  assert.equal(root.children[1].textContent, 'A2');
  assert.ok(root.children[1].className.includes('is-updated'));
});

/* ── Command palette (A6) ─────────────────────────────────────── */

test('fuzzyScore prefers exact/prefix/direct matches and filterCommands ranks them', () => {
  assert.ok(fuzzyScore('错题', '错题本') > fuzzyScore('错题', '错因整理'));
  assert.equal(fuzzyScore('zzzz', '错题本'), -1);
  assert.ok(fuzzyScore('import', '电脑导题 · 校对工作台') === -1);
  assert.ok(fuzzyScore('cm', 'command palette') > 0, 'subsequence match');

  const commands = [
    { id: 'a', title: '题库与搜题', group: '导航', keywords: ['bank'] },
    { id: 'b', title: '错题本', group: '导航', keywords: ['wrong'] },
    { id: 'c', title: '电脑导题', group: '导航', keywords: ['import', 'import-studio'] },
  ];
  assert.deepEqual(filterCommands(commands, '').map((c) => c.id), ['a', 'b', 'c']);
  assert.equal(filterCommands(commands, '错题')[0].id, 'b');
  assert.equal(filterCommands(commands, 'import')[0].id, 'c');
  assert.equal(filterCommands(commands, 'zzzz').length, 0);
});

test('command palette opens with Ctrl+K, filters in real time and runs with Enter/Esc', () => {
  const executed = [];
  const paletteRoot = document.createElement('div');
  document.body.appendChild(paletteRoot);
  const commands = [
    { id: 'wrong', group: '导航', title: '错题本', subtitle: '重练错题', icon: 'alert', run: () => executed.push('wrong') },
    { id: 'bank', group: '导航', title: '题库与搜题', subtitle: '搜题', icon: 'search', run: () => executed.push('bank') },
  ];
  const palette = createCommandPalette({ getCommands: () => commands, root: paletteRoot });
  document.dispatch('keydown', { key: 'k', ctrlKey: true, metaKey: false, altKey: false, target: document.body });
  assert.equal(palette.isOpen(), true);

  const input = paletteRoot.querySelector('.w2-cmd-input');
  assert.ok(input, 'palette input rendered');
  input.value = '错题';
  input.dispatch('input');
  const items = paletteRoot.querySelectorAll('.w2-cmd-item');
  assert.equal(items.length, 1);
  assert.ok(items[0].textContent.includes('错题本'));

  document.dispatch('keydown', { key: 'Enter', target: input });
  assert.deepEqual(executed, ['wrong']);
  assert.equal(palette.isOpen(), false);

  palette.open();
  document.dispatch('keydown', { key: 'Escape', target: paletteRoot.querySelector('.w2-cmd-input') });
  assert.equal(palette.isOpen(), false);
});

/* ── Windowed bank list (A6) ──────────────────────────────────── */

test('bank browse removes 20-item pagination, loads thousands in chunks and renders a windowed list', async () => {
  resetLibraryCache();
  const root = document.createElement('div');
  document.body.appendChild(root);
  const all = Array.from({ length: 260 }, (_, i) => ({
    id: i + 1,
    bankId: 1,
    sourceNumber: String(i + 1),
    type: i % 3 === 0 ? 'MULTI' : 'SINGLE',
    displayType: i % 3 === 0 ? 'MULTI' : 'SINGLE',
    stem: `第 ${i + 1} 题的题干内容`,
    options: [{ label: 'A', text: '甲' }, { label: 'B', text: '乙' }],
    answer: 'A',
    explanation: '解析',
    chapterName: '第一章',
    isFavorite: false,
    isMastered: false,
    isWrongPending: false,
    needsReview: false,
    recentHistory: [],
  }));
  const calls = [];
  const ctx = {
    state: {
      route: 'bank',
      activeBankId: 1,
      bankMeta: { chapters: [] },
      banks: [{ id: 1, name: 'Test' }],
    },
    api: {
      browseQuestions: async (params) => {
        calls.push(params);
        const page = Number(params.page) || 1;
        const pageSize = Number(params.pageSize) || 20;
        const start = (page - 1) * pageSize;
        return {
          items: all.slice(start, start + pageSize),
          total: all.length,
          matchedIds: all.map((it) => it.id),
        };
      },
    },
    navigate() {},
    toast() {},
  };

  renderBankBrowse(root, ctx);
  for (let i = 0; i < 6; i += 1) {
    await new Promise((resolve) => setImmediate(resolve));
  }
  assert.ok(calls.length >= 2, 'must fetch multiple pages instead of 20-item pagination');
  assert.ok(calls.every((p) => p.pageSize > 20), 'chunk size must be larger than legacy page size');
  assert.equal(root.querySelectorAll('.lib-pagination').length, 0, 'pagination controls removed');
  const scroll = root.querySelector('.w2-bank-scroll');
  assert.ok(scroll, 'windowed scroll container rendered');
  const rows = root.querySelectorAll('.w2-bank-row');
  assert.ok(rows.length > 0 && rows.length < 60, 'only visible window rows are rendered');
  assert.ok(rows.length < all.length);
  resetLibraryCache();
});

/* ── Import Studio API client & route (A7 Web) ────────────────── */

test('import routes are registered and dispatch through hash parsing', () => {
  assert.ok(ROUTES.includes('import'));
  assert.equal(parseHashRoute('#/import').route, 'import');
});

test('api client sends import upload raw body with auth headers and baseRevision on draft writes', async () => {
  const calls = [];
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async (path, init) => {
    calls.push({ path, init });
    return {
      ok: true,
      status: 200,
      headers: { get: () => 'application/json' },
      json: async () => ({ ok: true }),
    };
  };
  try {
    const client = createApiClient({ getSessionScope: () => 'scope-1' });
    const file = { name: '试卷.pdf', type: 'application/pdf', size: 4 };
    await client.uploadImportFile(file, 'AI');
    const upload = calls.at(-1);
    assert.equal(upload.path, '/api/import/upload');
    assert.equal(upload.init.method, 'POST');
    assert.equal(upload.init.body, file);
    assert.equal(upload.init.headers['X-Linti-Client'], '1');
    assert.equal(upload.init.headers['X-Linti-File-Name'], encodeURIComponent('试卷.pdf'));
    assert.equal(upload.init.headers['X-Linti-Import-Method'], 'AI');
    assert.equal(upload.init.headers['Content-Type'], 'application/pdf');

    await client.updateImportDraft(7, 2, { stem: '新题干', baseRevision: 42 });
    const edit = calls.at(-1);
    assert.equal(edit.path, '/api/import/sessions/7/drafts/2');
    assert.equal(edit.init.method, 'PUT');
    const editBody = JSON.parse(edit.init.body);
    assert.equal(editBody.baseRevision, 42);
    assert.equal(editBody.stem, '新题干');

    await client.confirmImportSession(7, { baseRevision: 43, newBankName: '题库', indices: [0, 1] });
    const confirm = calls.at(-1);
    assert.equal(confirm.path, '/api/import/sessions/7/confirm');
    const confirmBody = JSON.parse(confirm.init.body);
    assert.equal(confirmBody.baseRevision, 43);
    assert.deepEqual(confirmBody.indices, [0, 1]);

    await client.skipImportDuplicates(7, { baseRevision: 44 });
    const skip = calls.at(-1);
    assert.equal(skip.path, '/api/import/sessions/7/skip-duplicates');
    assert.equal(JSON.parse(skip.init.body).baseRevision, 44);

    await client.saveQuestionEdit(9, { stem: '已入库修改', type: 'SINGLE', answer: 'A' });
    const saveQ = calls.at(-1);
    assert.equal(saveQ.path, '/api/questions/9/edit');
    assert.equal(saveQ.init.method, 'PUT');
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('import studio renders without forbidden DOM APIs and supports empty state', async () => {
  resetImportStudioCache();
  const root = document.createElement('div');
  document.body.appendChild(root);
  const api = {
    getImportOverview: async () => ({
      tasks: [{
        taskId: 9,
        fileName: '试卷.pdf',
        progressText: '正在检查 PDF 页面与文字层…',
        method: 'LOCAL',
        kind: 'pdf',
        status: 'RUNNING',
        queuePosition: 0,
        error: null,
        createdAt: 1,
      }],
      activeCount: 1,
      sessions: [],
      banks: [],
      recentQuestions: [],
    }),
    getImportSessions: async () => ({ sessions: [] }),
    getImportTasks: async () => ({ tasks: [], activeCount: 0 }),
  };
  const ctx = {
    state: { route: 'import', view: 'app', activeBankId: null, banks: [] },
    api,
    toast() {},
    rerender() { renderImportStudio(root, ctx); },
  };
  renderImportStudio(root, ctx);
  await new Promise((resolve) => setImmediate(resolve));
  await new Promise((resolve) => setImmediate(resolve));
  assert.ok(root.querySelector('.w2-import-page'), 'import studio page rendered');
  assert.ok(root.querySelector('.w2-dropzone'), 'drag-and-drop upload zone rendered');
  assert.ok(root.querySelector('.w2-import-taskbar'), 'multi-task progress bar rendered');
  // stop timers so node --test exits cleanly
  resetImportStudioCache();
  stopImportStudioPolling();
});

test('import studio module source passes forbidden DOM API static scan', async () => {
  const fs = await import('node:fs');
  const path = await import('node:path');
  const file = path.resolve('app/src/main/assets/web/import-studio.js');
  const src = fs.readFileSync(file, 'utf8');
  assert.ok(!/\b(innerHTML|outerHTML|insertAdjacentHTML|document\.write|eval|new\s+Function)\b/.test(src));
});
