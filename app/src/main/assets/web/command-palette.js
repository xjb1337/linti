/**
 * Raycast-style global command palette (Ctrl / Meta + K).
 *
 * - Real-time fuzzy search across title / subtitle / group / keywords
 * - ArrowUp / ArrowDown to move, Enter to run, Esc to close
 * - Mounted in its own body-level root so overlay re-renders never dismiss it
 * - Strictly safe DOM construction via h()/icon(); no HTML string APIs
 */

import { h, icon } from './state.js';
import { patchChildren } from './dom-patch.js';

export function fuzzyScore(query, text) {
  const q = String(query || '').trim().toLowerCase();
  const target = String(text || '').toLowerCase();
  if (!q) return 0;
  if (!target) return -1;
  if (target === q) return 1000;
  if (target.startsWith(q)) return 900 - Math.min(60, target.length);
  const direct = target.indexOf(q);
  if (direct >= 0) return 700 - Math.min(120, direct * 2) - Math.min(40, target.length);
  let qi = 0;
  let score = 0;
  let streak = 0;
  let last = -2;
  for (let ti = 0; ti < target.length && qi < q.length; ti += 1) {
    if (target[ti] !== q[qi]) continue;
    streak = ti === last + 1 ? streak + 1 : 0;
    const prev = ti > 0 ? target[ti - 1] : '';
    const boundaryBonus = ti === 0 || /[\s/·,，:：\-_]/.test(prev) ? 14 : 0;
    score += 10 + streak * 6 + boundaryBonus;
    last = ti;
    qi += 1;
  }
  return qi === q.length ? score : -1;
}

export function filterCommands(commands, query) {
  const list = Array.isArray(commands) ? commands : [];
  const q = String(query || '').trim();
  if (!q) return list.slice();
  const scored = [];
  list.forEach((command, index) => {
    const fields = [command.title, command.subtitle, command.group, ...(command.keywords || [])];
    let best = -1;
    for (const field of fields) {
      const score = fuzzyScore(q, field);
      if (score > best) best = score;
    }
    if (best >= 0) scored.push({ command, score: best, index });
  });
  scored.sort((a, b) => (b.score - a.score) || (a.index - b.index));
  return scored.map((item) => item.command);
}

function createKeycap(label) {
  return h('kbd', { className: 'keycap w2-keycap' }, label);
}

/**
 * @param {{
 *   getCommands: () => Array<any>,
 *   root?: HTMLElement | null,
 * }} options
 */
export function createCommandPalette({ getCommands, root = null }) {
  let openState = false;
  let query = '';
  let activeIndex = 0;
  let filtered = [];
  let paletteRoot = root;

  const inputEl = h('input', {
    className: 'w2-cmd-input',
    type: 'search',
    placeholder: '输入命令、题库、错题本、模考、主题…',
    'aria-label': '搜索命令',
    autocomplete: 'off',
    spellcheck: 'false',
  });
  const resultsEl = h('div', {
    className: 'w2-cmd-results',
    role: 'listbox',
    'aria-label': '命令列表',
  });
  const emptyEl = h('div', { className: 'w2-cmd-empty' }, '没有匹配的命令');
  const backdropEl = h(
    'div',
    {
      className: 'w2-cmd-backdrop',
      hidden: true,
      onClick: (event) => {
        if (event.target === backdropEl) close();
      },
    },
    h(
      'div',
      {
        className: 'w2-cmd-panel',
        role: 'dialog',
        'aria-modal': 'true',
        'aria-label': '命令面板',
      },
      h(
        'div',
        { className: 'w2-cmd-search-row' },
        icon('search', { size: 17, className: 'w2-cmd-search-icon' }),
        inputEl,
        createKeycap('Esc'),
      ),
      resultsEl,
      emptyEl,
      h(
        'div',
        { className: 'w2-cmd-footer' },
        h('span', null, '↑ ↓ 选择 · Enter 执行 · Esc 关闭 · Ctrl / ⌘ + K 随时唤起'),
        h('span', { className: 'w2-cmd-brand' }, '临题 · 命令面板'),
      ),
    ),
  );

  function ensureMounted() {
    if (!paletteRoot) {
      paletteRoot = document.createElement('div');
      paletteRoot.id = 'command-palette-root';
      const mountTarget = document.body || document.documentElement || document;
      if (mountTarget && typeof mountTarget.appendChild === 'function') {
        mountTarget.appendChild(paletteRoot);
      }
    }
    if (!paletteRoot.contains(backdropEl)) {
      paletteRoot.appendChild(backdropEl);
    }
  }

  function updateActiveVisual() {
    const nodes = resultsEl.querySelectorAll ? Array.from(resultsEl.querySelectorAll('.w2-cmd-item')) : [];
    nodes.forEach((node, index) => {
      if (node.classList) {
        node.classList.toggle('is-active', index === activeIndex);
      } else if (node.className !== undefined) {
        node.className = `w2-cmd-item${index === activeIndex ? ' is-active' : ''}`;
      }
      node.setAttribute('aria-selected', String(index === activeIndex));
      if (index === activeIndex && typeof node.scrollIntoView === 'function') {
        node.scrollIntoView({ block: 'nearest' });
      }
    });
    if (nodes.length > 0) {
      inputEl.setAttribute('aria-activedescendant', nodes[activeIndex]?.id || '');
    }
  }

  function renderResults() {
    const commands = typeof getCommands === 'function' ? getCommands() : [];
    filtered = filterCommands(commands, query);
    if (activeIndex >= filtered.length) activeIndex = Math.max(0, filtered.length - 1);
    const nodes = filtered.map((command, index) =>
      h(
        'button',
        {
          type: 'button',
          id: `w2-cmd-item-${index}`,
          className: `w2-cmd-item${index === activeIndex ? ' is-active' : ''}`,
          role: 'option',
          'aria-selected': String(index === activeIndex),
          dataset: { patchKey: `cmd-${command.id}` },
          onClick: () => execute(command),
        },
        h('span', { className: 'w2-cmd-item-icon', 'aria-hidden': 'true' }, icon(command.icon || 'arrowRight', { size: 16 })),
        h(
          'span',
          { className: 'w2-cmd-item-text' },
          h('span', { className: 'w2-cmd-item-title' }, command.title),
          command.subtitle ? h('span', { className: 'w2-cmd-item-sub' }, command.subtitle) : null,
        ),
        command.group ? h('span', { className: 'w2-cmd-item-group' }, command.group) : null,
        command.shortcut ? createKeycap(command.shortcut) : null,
      ),
    );
    patchChildren(resultsEl, nodes);
    emptyEl.hidden = filtered.length > 0;
    updateActiveVisual();
  }

  function execute(command) {
    if (!command || typeof command.run !== 'function') return;
    close();
    try {
      command.run();
    } catch {
      // Command handlers surface their own errors via toast.
    }
  }

  function open() {
    ensureMounted();
    openState = true;
    query = '';
    activeIndex = 0;
    inputEl.value = '';
    backdropEl.hidden = false;
    renderResults();
    window.requestAnimationFrame?.(() => inputEl.focus());
  }

  function close() {
    if (!openState) return;
    openState = false;
    backdropEl.hidden = true;
    if (document.activeElement === inputEl) inputEl.blur();
  }

  function toggle() {
    if (openState) close();
    else open();
  }

  inputEl.addEventListener('input', () => {
    query = inputEl.value;
    activeIndex = 0;
    renderResults();
  });

  function onKeyDown(event) {
    if (!openState) return;
    if (event.key === 'Escape') {
      event.preventDefault();
      event.stopPropagation();
      close();
      return;
    }
    if (event.key === 'ArrowDown') {
      event.preventDefault();
      event.stopPropagation();
      if (filtered.length > 0) {
        activeIndex = (activeIndex + 1) % filtered.length;
        updateActiveVisual();
      }
      return;
    }
    if (event.key === 'ArrowUp') {
      event.preventDefault();
      event.stopPropagation();
      if (filtered.length > 0) {
        activeIndex = (activeIndex - 1 + filtered.length) % filtered.length;
        updateActiveVisual();
      }
      return;
    }
    if (event.key === 'Enter' && !event.isComposing) {
      event.preventDefault();
      event.stopPropagation();
      execute(filtered[activeIndex]);
      return;
    }
    if (event.key === 'Tab') {
      event.preventDefault();
      event.stopPropagation();
      return;
    }
    if (event.ctrlKey || event.metaKey || event.altKey) {
      event.stopPropagation();
    }
  }

  if (typeof document !== 'undefined' && typeof document.addEventListener === 'function') {
    document.addEventListener('keydown', (event) => {
      if (event.isComposing) return;
      const key = String(event.key || '').toLowerCase();
      if ((event.ctrlKey || event.metaKey) && !event.altKey && key === 'k') {
        event.preventDefault();
        event.stopPropagation();
        toggle();
        return;
      }
      onKeyDown(event);
    }, true);
  }

  ensureMounted();

  return {
    open,
    close,
    toggle,
    isOpen: () => openState,
    refresh: renderResults,
  };
}
