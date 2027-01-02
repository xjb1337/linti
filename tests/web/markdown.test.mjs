import test from 'node:test';
import assert from 'node:assert/strict';
import { createStrictFakeDocument } from './helpers.mjs';

const { parseMarkdown, parseInline, renderMarkdown } = await import('../../app/src/main/assets/web/markdown.js');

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

test('parseMarkdown handles unclosed emphasis markers quickly and caps blockquote depth', () => {
  const start = Date.now();
  const unclosed = parseInline('**a '.repeat(2000) + '*b '.repeat(2000));
  assert.ok(unclosed.length > 0);
  assert.ok(Date.now() - start < 500, 'parseInline should finish in linear time');

  const deeplyNested = `${'> '.repeat(60)}hello`;
  const blocks = parseMarkdown(deeplyNested);
  assert.equal(blocks.length, 1);
  assert.equal(blocks[0].type, 'blockquote');
  let depth = 0;
  let cur = blocks[0];
  while (cur && cur.type === 'blockquote') {
    depth += 1;
    cur = cur.blocks?.[0];
  }
  assert.ok(depth <= 17, `Expected bounded blockquote depth, got ${depth}`);
});
