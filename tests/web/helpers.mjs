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
