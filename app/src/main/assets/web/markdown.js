/**
 * Zero-build safe Markdown parser and pure DOM renderer.
 *
 * Security model:
 *   - NEVER uses innerHTML or parses raw HTML tags.
 *   - All HTML-like input (<script>, <img onerror=...>, javascript: URLs) is emitted strictly as text nodes.
 *   - Linear-time scanning avoids catastrophic regex backtracking (ReDoS).
 *
 * Supported syntax:
 *   - Headings: # .. ######
 *   - Fenced code blocks: ```lang ... ``` or ~~~lang ... ~~~
 *   - Blockquotes: > ...
 *   - Unordered lists: - / * / +
 *   - Ordered lists: 1. / 1)
 *   - Horizontal rules: --- / *** / ___
 *   - Inline: `code`, **bold**, __bold__, *italic*, _italic_, line breaks
 */

/**
 * Parse inline markdown tokens into a flat/nested AST with zero HTML interpretation.
 * @param {string} source
 * @returns {Array<{ type: 'text', value: string } | { type: 'code', value: string } | { type: 'strong', children: Array<any> } | { type: 'em', children: Array<any> } | { type: 'br' }>}
 */
export function parseInline(source) {
  const input = String(source ?? '');
  const len = input.length;
  const tokens = [];
  const unclosedAfter = new Map();
  let textBuf = '';

  const flushText = () => {
    if (textBuf.length > 0) {
      tokens.push({ type: 'text', value: textBuf });
      textBuf = '';
    }
  };

  const findClosingCached = (fromIndex, delim, checkWordBoundary) => {
    const key = `${delim}:${checkWordBoundary ? 'w' : 'a'}`;
    const minUnclosed = unclosedAfter.get(key);
    if (minUnclosed !== undefined && fromIndex >= minUnclosed) {
      return -1;
    }
    const closeIdx = findClosingDelimiter(input, fromIndex, delim, checkWordBoundary);
    if (closeIdx === -1) {
      unclosedAfter.set(key, minUnclosed === undefined ? fromIndex : Math.min(minUnclosed, fromIndex));
    }
    return closeIdx;
  };

  let i = 0;
  while (i < len) {
    const ch = input[i];

    // Newline -> soft break
    if (ch === '\n') {
      flushText();
      tokens.push({ type: 'br' });
      i += 1;
      continue;
    }

    // Backslash escape for basic markdown punctuation
    if (ch === '\\' && i + 1 < len && '`*_\\'.includes(input[i + 1])) {
      textBuf += input[i + 1];
      i += 2;
      continue;
    }

    // Inline code span: `...` or ``...``
    if (ch === '`') {
      let ticks = 1;
      while (i + ticks < len && input[i + ticks] === '`') ticks += 1;
      const delim = input.slice(i, i + ticks);
      const closeIdx = input.indexOf(delim, i + ticks);
      if (closeIdx !== -1) {
        flushText();
        let codeText = input.slice(i + ticks, closeIdx);
        if (codeText.length >= 2 && codeText.startsWith(' ') && codeText.endsWith(' ') && codeText.trim().length > 0) {
          codeText = codeText.slice(1, -1);
        }
        tokens.push({ type: 'code', value: codeText });
        i = closeIdx + ticks;
        continue;
      }
      textBuf += delim;
      i += ticks;
      continue;
    }

    // Strong emphasis: **...** or __...__
    if ((ch === '*' || ch === '_') && i + 1 < len && input[i + 1] === ch) {
      const delim = ch + ch;
      const prevChar = i > 0 ? input[i - 1] : '';
      const canOpen = ch === '*' || !isWordChar(prevChar);
      if (canOpen) {
        const closeIdx = findClosingCached(i + 2, delim, ch === '_');
        if (closeIdx !== -1 && closeIdx > i + 2) {
          const inner = input.slice(i + 2, closeIdx);
          if (inner.trim().length > 0) {
            flushText();
            tokens.push({ type: 'strong', children: parseInline(inner) });
            i = closeIdx + 2;
            continue;
          }
        }
      }
      textBuf += ch;
      i += 1;
      continue;
    }

    // Emphasis: *...* or _..._
    if (ch === '*' || ch === '_') {
      const prevChar = i > 0 ? input[i - 1] : '';
      const nextChar = i + 1 < len ? input[i + 1] : '';
      const canOpen = nextChar && !/\s/.test(nextChar) && (ch === '*' || !isWordChar(prevChar));
      if (canOpen) {
        const closeIdx = findClosingCached(i + 1, ch, ch === '_');
        if (closeIdx !== -1 && closeIdx > i + 1) {
          const inner = input.slice(i + 1, closeIdx);
          if (inner.trim().length > 0 && !/\s$/.test(inner)) {
            flushText();
            tokens.push({ type: 'em', children: parseInline(inner) });
            i = closeIdx + 1;
            continue;
          }
        }
      }
      textBuf += ch;
      i += 1;
      continue;
    }

    textBuf += ch;
    i += 1;
  }

  flushText();
  return tokens;
}

function isWordChar(ch) {
  return Boolean(ch) && /[A-Za-z0-9]/.test(ch);
}

function findClosingDelimiter(input, fromIndex, delim, checkWordBoundary) {
  const len = input.length;
  const dLen = delim.length;
  let idx = fromIndex;
  while (idx <= len - dLen) {
    if (input[idx] === '\\') {
      idx += 2;
      continue;
    }
    // Skip inline code spans while searching for closing emphasis marker
    if (input[idx] === '`') {
      let ticks = 1;
      while (idx + ticks < len && input[idx + ticks] === '`') ticks += 1;
      const tickStr = input.slice(idx, idx + ticks);
      const endTick = input.indexOf(tickStr, idx + ticks);
      idx = endTick !== -1 ? endTick + ticks : idx + ticks;
      continue;
    }
    if (input.startsWith(delim, idx)) {
      if (dLen === 1 && input[idx + 1] === delim[0]) {
        // Avoid matching single '*' inside '**'
        idx += 2;
        continue;
      }
      const nextChar = idx + dLen < len ? input[idx + dLen] : '';
      if (!checkWordBoundary || !isWordChar(nextChar)) {
        return idx;
      }
    }
    idx += 1;
  }
  return -1;
}

const FENCE_RE = /^ {0,3}(`{3,}|~{3,})([^`]*)$/;
const HEADING_RE = /^ {0,3}(#{1,6})(?:\s+(.*))?$/;
const HR_RE = /^ {0,3}(?:(\*\s*){3,}|(-\s*){3,}|(_\s*){3,})$/;
const UL_RE = /^ {0,3}[-*+]\s+(.*)$/;
const OL_RE = /^ {0,3}(\d+)[.)]\s+(.*)$/;
const BQ_RE = /^ {0,3}>\s?(.*)$/;
const MAX_BLOCKQUOTE_DEPTH = 16;

function isBlockStarter(line) {
  return (
    FENCE_RE.test(line)
    || HEADING_RE.test(line)
    || HR_RE.test(line)
    || UL_RE.test(line)
    || OL_RE.test(line)
    || BQ_RE.test(line)
  );
}

/**
 * Parse a markdown string into a safe block AST (no DOM dependency).
 * @param {string} source
 * @param {number} [depth]
 * @returns {Array<Record<string, any>>}
 */
export function parseMarkdown(source, depth = 0) {
  const normalized = String(source ?? '').replace(/\r\n?/g, '\n');
  if (!normalized.trim()) return [];
  const lines = normalized.split('\n');
  const blocks = [];
  let i = 0;

  while (i < lines.length) {
    const line = lines[i];

    // Skip blank lines
    if (!line.trim()) {
      i += 1;
      continue;
    }

    // Fenced code block
    const fenceMatch = FENCE_RE.exec(line);
    if (fenceMatch) {
      const fence = fenceMatch[1];
      const fenceChar = fence[0];
      const fenceLen = fence.length;
      const closeRe = new RegExp(`^${fenceChar}{${fenceLen},}\\s*$`);
      const lang = fenceMatch[2].trim().split(/\s+/)[0] || '';
      const codeLines = [];
      i += 1;
      while (i < lines.length) {
        const closeLine = lines[i];
        const trimmed = closeLine.trimStart();
        if (closeLine.length - trimmed.length <= 3 && closeRe.test(trimmed)) {
          i += 1;
          break;
        }
        codeLines.push(closeLine);
        i += 1;
      }
      blocks.push({ type: 'code_block', lang, code: codeLines.join('\n') });
      continue;
    }

    // Heading
    const headingMatch = HEADING_RE.exec(line);
    if (headingMatch) {
      const level = headingMatch[1].length;
      const content = (headingMatch[2] || '').replace(/\s+#+\s*$/, '').trim();
      blocks.push({ type: 'heading', level, children: parseInline(content) });
      i += 1;
      continue;
    }

    // Horizontal rule
    if (HR_RE.test(line)) {
      blocks.push({ type: 'hr' });
      i += 1;
      continue;
    }

    // Blockquote
    if (BQ_RE.test(line)) {
      const quoteLines = [];
      while (i < lines.length) {
        const bqMatch = BQ_RE.exec(lines[i]);
        if (!bqMatch) break;
        quoteLines.push(bqMatch[1]);
        i += 1;
      }
      const innerBlocks = depth >= MAX_BLOCKQUOTE_DEPTH
        ? [{ type: 'paragraph', children: parseInline(quoteLines.join('\n')) }]
        : parseMarkdown(quoteLines.join('\n'), depth + 1);
      blocks.push({ type: 'blockquote', blocks: innerBlocks });
      continue;
    }

    // Unordered list
    if (UL_RE.test(line)) {
      const items = [];
      while (i < lines.length) {
        const ulMatch = UL_RE.exec(lines[i]);
        if (!ulMatch) break;
        const itemLines = [ulMatch[1]];
        i += 1;
        while (i < lines.length && lines[i].trim() && !isBlockStarter(lines[i])) {
          itemLines.push(lines[i].trim());
          i += 1;
        }
        items.push({ children: parseInline(itemLines.join('\n')) });
      }
      blocks.push({ type: 'ul', items });
      continue;
    }

    // Ordered list
    const olFirst = OL_RE.exec(line);
    if (olFirst) {
      const start = Math.max(1, Number(olFirst[1]) || 1);
      const items = [];
      while (i < lines.length) {
        const olMatch = OL_RE.exec(lines[i]);
        if (!olMatch) break;
        const itemLines = [olMatch[2]];
        i += 1;
        while (i < lines.length && lines[i].trim() && !isBlockStarter(lines[i])) {
          itemLines.push(lines[i].trim());
          i += 1;
        }
        items.push({ children: parseInline(itemLines.join('\n')) });
      }
      blocks.push({ type: 'ol', start, items });
      continue;
    }

    // Paragraph
    const paraLines = [line];
    i += 1;
    while (i < lines.length && lines[i].trim() && !isBlockStarter(lines[i])) {
      paraLines.push(lines[i]);
      i += 1;
    }
    blocks.push({ type: 'paragraph', children: parseInline(paraLines.join('\n')) });
  }

  return blocks;
}

function appendInlineNodes(parent, tokens, doc) {
  for (const token of tokens) {
    if (token.type === 'text') {
      parent.appendChild(doc.createTextNode(token.value));
    } else if (token.type === 'br') {
      parent.appendChild(doc.createElement('br'));
    } else if (token.type === 'code') {
      const codeEl = doc.createElement('code');
      codeEl.className = 'md-inline-code';
      codeEl.textContent = token.value;
      parent.appendChild(codeEl);
    } else if (token.type === 'strong') {
      const strongEl = doc.createElement('strong');
      appendInlineNodes(strongEl, token.children, doc);
      parent.appendChild(strongEl);
    } else if (token.type === 'em') {
      const emEl = doc.createElement('em');
      appendInlineNodes(emEl, token.children, doc);
      parent.appendChild(emEl);
    }
  }
}

function appendBlockNodes(parent, blocks, doc) {
  for (const block of blocks) {
    if (block.type === 'paragraph') {
      const p = doc.createElement('p');
      p.className = 'md-p';
      appendInlineNodes(p, block.children, doc);
      parent.appendChild(p);
    } else if (block.type === 'heading') {
      const level = Math.min(6, Math.max(1, block.level || 3));
      const tag = `h${Math.min(6, Math.max(3, level + 1))}`; // keep semantic scale inside cards
      const hEl = doc.createElement(tag);
      hEl.className = `md-heading md-h${level}`;
      appendInlineNodes(hEl, block.children, doc);
      parent.appendChild(hEl);
    } else if (block.type === 'code_block') {
      const pre = doc.createElement('pre');
      pre.className = 'md-code-block';
      if (block.lang) {
        const langBadge = doc.createElement('span');
        langBadge.className = 'md-code-lang';
        langBadge.textContent = block.lang;
        pre.appendChild(langBadge);
      }
      const code = doc.createElement('code');
      code.textContent = block.code;
      pre.appendChild(code);
      parent.appendChild(pre);
    } else if (block.type === 'blockquote') {
      const bq = doc.createElement('blockquote');
      bq.className = 'md-blockquote';
      appendBlockNodes(bq, block.blocks, doc);
      parent.appendChild(bq);
    } else if (block.type === 'ul') {
      const ul = doc.createElement('ul');
      ul.className = 'md-list md-ul';
      for (const item of block.items) {
        const li = doc.createElement('li');
        appendInlineNodes(li, item.children, doc);
        ul.appendChild(li);
      }
      parent.appendChild(ul);
    } else if (block.type === 'ol') {
      const ol = doc.createElement('ol');
      ol.className = 'md-list md-ol';
      if (block.start && block.start !== 1) {
        ol.start = block.start;
      }
      for (const item of block.items) {
        const li = doc.createElement('li');
        appendInlineNodes(li, item.children, doc);
        ol.appendChild(li);
      }
      parent.appendChild(ol);
    } else if (block.type === 'hr') {
      const hr = doc.createElement('hr');
      hr.className = 'md-hr';
      parent.appendChild(hr);
    }
  }
}

/**
 * Safely render Markdown text into DOM nodes using strictly createElement / createTextNode / textContent.
 * @param {string} source
 * @param {{ className?: string, doc?: Document, wrap?: boolean }} [options]
 * @returns {DocumentFragment | HTMLElement}
 */
export function renderMarkdown(source, options = {}) {
  const doc = options.doc || globalThis.document;
  const blocks = parseMarkdown(source);
  if (options.wrap !== false) {
    const container = doc.createElement('div');
    container.className = options.className ? `md-body ${options.className}` : 'md-body';
    appendBlockNodes(container, blocks, doc);
    return container;
  }
  const frag = doc.createDocumentFragment();
  appendBlockNodes(frag, blocks, doc);
  return frag;
}
