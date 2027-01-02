/**
 * Shared test stubs for zero-build Node web unit tests (`node --test tests/web/*.test.mjs`).
 */

export function createMemoryStorage() {
  const map = new Map();
  return {
    getItem: (k) => (map.has(String(k)) ? map.get(String(k)) : null),
    setItem: (k, v) => map.set(String(k), String(v)),
    removeItem: (k) => map.delete(String(k)),
    clear: () => map.clear(),
    key: (idx) => Array.from(map.keys())[idx] ?? null,
    get length() { return map.size; },
  };
}

export function createStrictFakeDocument() {
  function makeNode(tag) {
    const node = {
      tagName: String(tag).toUpperCase(),
      className: '',
      children: [],
      attributes: {},
      start: 1,
      style: {},
      dataset: {},
      _text: '',
      appendChild(child) {
        this.children.push(child);
        return child;
      },
      setAttribute(k, v) {
        this.attributes[k] = String(v);
      },
      getAttribute(k) {
        return Object.prototype.hasOwnProperty.call(this.attributes, k) ? this.attributes[k] : null;
      },
      addEventListener() {},
      removeEventListener() {},
      querySelector() { return null; },
      querySelectorAll() { return []; },
    };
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
      get() {
        throw new Error('Forbidden innerHTML read');
      },
      set() {
        throw new Error('Forbidden innerHTML write');
      },
    });
    Object.defineProperty(node, 'outerHTML', {
      set() {
        throw new Error('Forbidden outerHTML write');
      },
    });
    return node;
  }

  return {
    createElement: (tag) => makeNode(tag),
    createElementNS: (_ns, tag) => makeNode(tag),
    createDocumentFragment: () => makeNode('#FRAGMENT'),
    createTextNode: (text) => ({
      tagName: '#TEXT',
      nodeType: 3,
      textContent: String(text ?? ''),
      children: [],
    }),
  };
}

export function createFakeJsonResponse(status, body) {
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

export function installWebTestGlobals({ useFakeTimers = false } = {}) {
  class FakeNode {}
  globalThis.Node = FakeNode;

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

  const doc = {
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

  const timers = [];
  let nextTimerId = 1;
  const fakeSetTimeout = (fn, delay) => {
    const id = nextTimerId++;
    timers.push({ id, fn, delay, cleared: false });
    return id;
  };
  const fakeClearTimeout = (id) => {
    const item = timers.find((t) => t.id === id);
    if (item) item.cleared = true;
  };

  globalThis.document = doc;
  globalThis.window = {
    localStorage: createMemoryStorage(),
    sessionStorage: createMemoryStorage(),
    location: { hash: '' },
    setTimeout: useFakeTimers ? fakeSetTimeout : setTimeout,
    clearTimeout: useFakeTimers ? fakeClearTimeout : clearTimeout,
    addEventListener() {},
    removeEventListener() {},
  };

  return {
    doc,
    timers,
    resetTimers() {
      timers.length = 0;
    },
  };
}
