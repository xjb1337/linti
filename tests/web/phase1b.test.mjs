import test from 'node:test';
import assert from 'node:assert/strict';

function createMemoryStorage() {
  const map = new Map();
  return {
    getItem: (k) => (map.has(String(k)) ? map.get(String(k)) : null),
    setItem: (k, v) => map.set(String(k), String(v)),
    removeItem: (k) => map.delete(String(k)),
    clear: () => map.clear(),
  };
}

globalThis.window = {
  localStorage: createMemoryStorage(),
  sessionStorage: createMemoryStorage(),
  location: { hash: '' },
  setTimeout,
  clearTimeout,
};

const { parseMarkdown, parseInline, renderMarkdown } = await import('../../app/src/main/assets/web/markdown.js');
const {
  normalizePoint,
  denormalizePoint,
  computeStrokeWidth,
  createScratchpadStore,
} = await import('../../app/src/main/assets/web/scratchpad.js');
const { parseHashRoute, ROUTES } = await import('../../app/src/main/assets/web/state.js');
const { SHORTCUT_GROUPS, EXAM_SHORTCUT_GROUPS } = await import('../../app/src/main/assets/web/shortcuts.js');

function createStrictFakeDocument() {
  function makeNode(tag) {
    const node = {
      tagName: String(tag).toUpperCase(),
      className: '',
      children: [],
      attributes: {},
      start: 1,
      _text: '',
      appendChild(child) {
        this.children.push(child);
        return child;
      },
      setAttribute(k, v) {
        this.attributes[k] = String(v);
      },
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
    createDocumentFragment: () => makeNode('#FRAGMENT'),
    createTextNode: (text) => ({
      tagName: '#TEXT',
      textContent: String(text ?? ''),
      children: [],
    }),
  };
}

function collectTags(node, out = []) {
  if (node.tagName && !node.tagName.startsWith('#')) {
    out.push(node.tagName.toLowerCase());
  }
  for (const child of node.children || []) {
    collectTags(child, out);
  }
  return out;
}

test('parseMarkdown covers headings, bold, italic, inline code, fenced code, lists, blockquote, hr', () => {
  const md = [
    '# 标题一',
    '',
    '普通段落包含 **粗体**、*斜体*、以及 `const x = **not bold**;` 和 foo_bar_baz。',
    '第二行',
    '',
    '```js',
    'const s = "<script>alert(1)</script>";',
    '```',
    '',
    '> 引用内容',
    '',
    '- 无序一',
    '- 无序二',
    '',
    '2. 有序二',
    '3. 有序三',
    '',
    '---',
  ].join('\n');

  const ast = parseMarkdown(md);
  assert.equal(ast[0].type, 'heading');
  assert.equal(ast[0].level, 1);

  assert.equal(ast[1].type, 'paragraph');
  assert.ok(ast[1].children.some((n) => n.type === 'strong'));
  assert.ok(ast[1].children.some((n) => n.type === 'em'));
  assert.ok(ast[1].children.some((n) => n.type === 'code' && n.value === 'const x = **not bold**;'));
  assert.ok(ast[1].children.some((n) => n.type === 'text' && n.value.includes('foo_bar_baz')));
  assert.ok(ast[1].children.some((n) => n.type === 'br'));

  assert.equal(ast[2].type, 'code_block');
  assert.equal(ast[2].lang, 'js');
  assert.equal(ast[2].code, 'const s = "<script>alert(1)</script>";');

  assert.equal(ast[3].type, 'blockquote');
  assert.equal(ast[3].blocks[0].type, 'paragraph');

  assert.equal(ast[4].type, 'ul');
  assert.equal(ast[4].items.length, 2);

  assert.equal(ast[5].type, 'ol');
  assert.equal(ast[5].start, 2);
  assert.equal(ast[5].items.length, 2);

  assert.equal(ast[6].type, 'hr');
});

test('renderMarkdown strictly blocks XSS payloads and never writes innerHTML', () => {
  const doc = createStrictFakeDocument();
  const payload = [
    '<script>alert(1)</script>',
    '<img src=x onerror=alert(2)>',
    '<svg onload=alert(3)>',
    '[click](javascript:alert(4))',
    '**<img src=x onerror="xss">**',
    '`<script>inline()</script>`',
  ].join('\n\n');

  const root = renderMarkdown(payload, { doc });
  const tags = collectTags(root);

  for (const forbidden of ['script', 'img', 'svg', 'iframe', 'a', 'object', 'embed']) {
    assert.equal(tags.includes(forbidden), false, `must not emit <${forbidden}>`);
  }
  assert.ok(root.textContent.includes('<script>alert(1)</script>'));
  assert.ok(root.textContent.includes('<img src=x onerror=alert(2)>'));
  assert.ok(root.textContent.includes('javascript:alert(4)'));

  const inlineTokens = parseInline('**<img src=x onerror=1>**');
  assert.equal(inlineTokens[0].type, 'strong');
  assert.equal(inlineTokens[0].children[0].type, 'text');
  assert.equal(inlineTokens[0].children[0].value, '<img src=x onerror=1>');
});

test('scratchpad normalize/denormalize preserves relative coordinates across resize and clamps bounds', () => {
  const norm = normalizePoint(250, 150, 1000, 600, 0.8);
  assert.equal(norm.x, 0.25);
  assert.equal(norm.y, 0.25);
  assert.equal(norm.p, 0.8);

  const rotated = denormalizePoint(norm, 768, 1024);
  assert.equal(rotated.x, 192);
  assert.equal(rotated.y, 256);
  assert.equal(rotated.p, 0.8);

  const clamped = normalizePoint(-50, 9999, 500, 500, 99);
  assert.equal(clamped.x, 0);
  assert.equal(clamped.y, 1);
  assert.equal(clamped.p, 1.5);

  const lightPen = computeStrokeWidth(4, 0.2, 'pen');
  const heavyPen = computeStrokeWidth(4, 1.0, 'pen');
  const eraser = computeStrokeWidth(4, 0.2, 'eraser');
  assert.ok(heavyPen > lightPen);
  assert.ok(eraser > heavyPen);
});

test('scratchpad store isolates strokes per questionId and supports undo/clear', () => {
  const store = createScratchpadStore();
  assert.equal(store.hasStrokes(101), false);

  store.addStroke(101, { tool: 'pen', color: '#2563EB', width: 3, points: [{ x: 0.1, y: 0.1, p: 0.5 }] });
  store.addStroke(101, { tool: 'pen', color: '#DC2626', width: 3, points: [{ x: 0.2, y: 0.2, p: 0.7 }] });
  store.addStroke(202, { tool: 'pen', color: 'auto', width: 2, points: [{ x: 0.5, y: 0.5, p: 0.5 }] });

  assert.equal(store.getStrokes(101).length, 2);
  assert.equal(store.getStrokes(202).length, 1);
  assert.equal(store.hasStrokes(101), true);

  const undone = store.undo(101);
  assert.equal(undone.removed.color, '#DC2626');
  assert.equal(store.getStrokes(101).length, 1);
  assert.equal(store.getStrokes(202).length, 1);

  assert.equal(store.clear(101), 1);
  assert.equal(store.hasStrokes(101), false);
  assert.equal(store.hasStrokes(202), true);

  store.clearAll();
  assert.equal(store.hasStrokes(202), false);
});

test('stats route and Phase 1B keyboard shortcuts are registered', () => {
  assert.ok(ROUTES.includes('stats'));
  assert.deepEqual(parseHashRoute('#/stats').route, 'stats');

  const practiceKeys = SHORTCUT_GROUPS.flatMap((g) => g.items.flatMap((i) => i.keys));
  const examKeys = EXAM_SHORTCUT_GROUPS.flatMap((g) => g.items.flatMap((i) => i.keys));
  assert.ok(practiceKeys.includes('M'));
  assert.ok(practiceKeys.includes('Shift + ← / →'));
  assert.ok(examKeys.includes('M'));
  assert.ok(examKeys.includes('Shift + ← / →'));
});
