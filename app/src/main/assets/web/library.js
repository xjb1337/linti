/**
 * V2 Library views:
 * - Bank Browse & Global Search (`#/bank`): renderBankBrowse(root, ctx)
 * - Wrong Question Book (`#/wrong`): renderWrongBook(root, ctx)
 * - Collections, Notes & Mastered (`#/collections`): renderCollections(root, ctx)
 *
 * Strictly zero innerHTML; uses h() and renderHighlightedText().
 */

import { resolveSafeImageUrl } from './api.js';
import { patchChildren, patchRoot } from './dom-patch.js';
import {
  QUESTION_DISPLAY_TYPES,
  TYPE_LABELS,
  TYPE_SHORT_LABELS,
  MISTAKE_REASONS as SHARED_MISTAKE_REASONS,
  formatAnswerDisplay,
  getQuestionDisplayType,
  renderHighlightedText,
  h,
  icon,
  clearChildren,
} from './state.js';

function renderTypeBadge(item) {
  const displayType = getQuestionDisplayType(item);
  const isXPair = displayType === 'X_PAIR';
  return h(
    'span',
    { className: `lib-badge is-type${isXPair ? ' type-badge-xpair' : ''}` },
    TYPE_SHORT_LABELS[displayType] || displayType,
  );
}

const SEARCH_DEBOUNCE_MS = 300;
const DEFAULT_PAGE_SIZE = 20;
const BROWSE_CHUNK_SIZE = 200;
const MAX_BROWSE_ITEMS = 5000;
const BROWSE_ROW_HEIGHT = 88;
const BROWSE_OVERSCAN = 6;
const MAX_SESSION_IDS = 500;

const BROWSE_FILTERS = [
  { id: 'all', label: '全部' },
  { id: 'unanswered', label: '未做' },
  { id: 'wrong', label: '错题' },
  { id: 'favorite', label: '收藏' },
  { id: 'needs_review', label: '待复核' },
  { id: 'mastered', label: '已斩' },
];

const MISTAKE_REASONS = SHARED_MISTAKE_REASONS.map(({ value, label }) => ({ id: value, label }));

const WRONG_REASON_FILTERS = [
  { id: '', label: '全部' },
  ...MISTAKE_REASONS,
  { id: 'UNMARKED', label: '未标记' },
];

const COLLECTION_TABS = [
  { id: 'favorite', label: '我的收藏', ic: 'star' },
  { id: 'note', label: '我的笔记', ic: 'note' },
  { id: 'mastered', label: '已斩题', ic: 'scissors' },
];

// Persistent view state across tab/filter switches within the same browser session.
const browseState = {
  scope: 'current', // 'current' | 'all'
  q: '',
  filter: 'all',
  type: '',
  chapterId: '',
  nextPage: 1,
  fullyLoaded: false,
  loadingMore: false,
  selectedId: null,
  scrollTop: 0,
  loading: false,
  pendingRefresh: false,
  error: '',
  items: [],
  total: 0,
  matchedIds: [],
  expandedIds: new Set(),
  noteDrafts: new Map(),
  savingNoteIds: new Set(),
  lastBankId: null,
  loadedKey: '',
  reqSeq: 0,
  debounceTimer: null,
};

let browseScrollRafId = null;
let browseResetScrollNextPaint = false;

const wrongState = {
  scope: 'current', // 'current' | 'all'
  sort: 'recent', // 'recent' | 'frequency'
  reason: '',
  type: '',
  q: '',
  loading: false,
  pendingRefresh: false,
  error: '',
  items: [],
  total: 0,
  matchedIds: [],
  expandedIds: new Set(),
  selectedIds: new Set(),
  lastBankId: null,
  loadedKey: '',
  reqSeq: 0,
  debounceTimer: null,
};

const collectionsState = {
  tab: 'favorite', // 'favorite' | 'note' | 'mastered'
  scope: 'current', // 'current' | 'all'
  q: '',
  page: 1,
  pageSize: DEFAULT_PAGE_SIZE,
  loading: false,
  pendingRefresh: false,
  error: '',
  items: [],
  total: 0,
  matchedIds: [],
  expandedIds: new Set(),
  selectedMasteredIds: new Set(),
  noteDrafts: new Map(),
  savingNoteIds: new Set(),
  lastBankId: null,
  loadedKey: '',
  reqSeq: 0,
  debounceTimer: null,
};

function safeRenderHighlighted(text, highlights, keyword) {
  if (typeof renderHighlightedText === 'function') {
    return renderHighlightedText(text || '', highlights || [], keyword || '');
  }
  return document.createTextNode(String(text ?? ''));
}

function formatShortTime(ts) {
  const num = Number(ts);
  if (!num || !Number.isFinite(num)) return '';
  try {
    const d = new Date(num);
    const now = new Date();
    const sameYear = d.getFullYear() === now.getFullYear();
    const mm = String(d.getMonth() + 1).padStart(2, '0');
    const dd = String(d.getDate()).padStart(2, '0');
    const hh = String(d.getHours()).padStart(2, '0');
    const min = String(d.getMinutes()).padStart(2, '0');
    return sameYear ? `${mm}-${dd} ${hh}:${min}` : `${d.getFullYear()}-${mm}-${dd}`;
  } catch {
    return '';
  }
}

function buildWindowedIds(ids, focusId) {
  const list = Array.isArray(ids) ? ids.filter((id) => Number.isFinite(Number(id))).map(Number) : [];
  if (list.length === 0) return focusId ? { questionIds: [focusId], startIndex: 0 } : { questionIds: [], startIndex: 0 };
  if (focusId === null || focusId === undefined) {
    return { questionIds: list.slice(0, MAX_SESSION_IDS), startIndex: 0 };
  }
  const idx = list.indexOf(Number(focusId));
  if (idx < 0) {
    return { questionIds: [Number(focusId), ...list.slice(0, MAX_SESSION_IDS - 1)], startIndex: 0 };
  }
  if (list.length <= MAX_SESSION_IDS) {
    return { questionIds: list, startIndex: idx };
  }
  const half = Math.floor(MAX_SESSION_IDS / 2);
  let start = Math.max(0, idx - half);
  let end = start + MAX_SESSION_IDS;
  if (end > list.length) {
    end = list.length;
    start = Math.max(0, end - MAX_SESSION_IDS);
  }
  return { questionIds: list.slice(start, end), startIndex: idx - start };
}

function renderRecentDots(history) {
  if (!Array.isArray(history) || history.length === 0) return null;
  const recent = history.slice(-5);
  return h(
    'span',
    { className: 'lib-history-dots', title: `近 ${recent.length} 次作答轨迹（绿对红错）` },
    ...recent.map((ok) =>
      h('span', {
        className: `history-dot ${ok ? 'is-correct' : 'is-wrong'}`,
        'aria-hidden': 'true',
      }),
    ),
  );
}

function renderOptionList(item, keyword) {
  const opts = Array.isArray(item.options) && item.options.length > 0
    ? item.options
    : (Array.isArray(item.group?.sharedOptions) ? item.group.sharedOptions : []);
  if (opts.length === 0) return null;
  const ansUpper = String(item.answer || '').trim().toUpperCase();
  const isMultiLike = item.type === 'MULTI' || getQuestionDisplayType(item) === 'X_PAIR';
  const isCorrectLabel = (label) => {
    if (!label) return false;
    const upper = String(label).trim().toUpperCase();
    if (isMultiLike) {
      return ansUpper.includes(upper);
    }
    return ansUpper === upper;
  };
  return h(
    'ul',
    { className: 'lib-option-list' },
    ...opts.map((opt, idx) => {
      const label = typeof opt === 'object' && opt !== null
        ? (opt.label || String.fromCharCode(65 + idx))
        : String.fromCharCode(65 + idx);
      const text = typeof opt === 'object' && opt !== null ? (opt.text || '') : String(opt ?? '');
      const correct = isCorrectLabel(label);
      return h(
        'li',
        { className: `lib-option-item${correct ? ' is-correct' : ''}` },
        h('span', { className: 'lib-option-key' }, label),
        h('span', { className: 'lib-option-text' }, safeRenderHighlighted(text, [], keyword)),
      );
    }),
  );
}

function renderImagesRow(images, onOpenLightbox) {
  if (!Array.isArray(images) || images.length === 0) return null;
  const nodes = [];
  for (const img of images) {
    const fileName = typeof img === 'string' ? img : img?.fileName;
    const rawUrl = typeof img === 'object' && img !== null ? img.url : null;
    const url = resolveSafeImageUrl(fileName, rawUrl);
    if (!url) continue;
    nodes.push(
      h(
        'button',
        {
          type: 'button',
          className: 'lib-image-thumb-btn',
          'aria-label': '放大查看题图',
          onClick: () => onOpenLightbox && onOpenLightbox({ url, fileName: fileName || '' }),
        },
        h('img', { src: url, alt: '题目配图', className: 'lib-image-thumb', loading: 'lazy' }),
      ),
    );
  }
  if (nodes.length === 0) return null;
  return h('div', { className: 'lib-image-row' }, ...nodes);
}

function renderInlineNoteEditor(item, store, ctx, rerender, onSaved) {
  const qid = item.id;
  const draft = store.noteDrafts.has(qid) ? store.noteDrafts.get(qid) : String(item.note || '');
  const saving = store.savingNoteIds.has(qid);
  const dirty = draft !== String(item.note || '');

  const textarea = h('textarea', {
    className: 'lib-note-textarea',
    rows: '3',
    placeholder: '记下本题思路、易错点或记忆口诀…',
    value: draft,
    disabled: saving,
    onInput: (e) => {
      store.noteDrafts.set(qid, e.target.value);
      const saveBtn = e.target.parentNode?.querySelector('.lib-note-save-btn');
      if (saveBtn) {
        const nowDirty = e.target.value !== String(item.note || '');
        saveBtn.disabled = !nowDirty || saving;
      }
    },
    onKeydown: (e) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 's') {
        e.preventDefault();
        doSave();
      }
    },
  });

  async function doSave() {
    if (store.savingNoteIds.has(qid)) return;
    const nextContent = store.noteDrafts.has(qid) ? store.noteDrafts.get(qid) : String(item.note || '');
    store.savingNoteIds.add(qid);
    rerender();
    try {
      await ctx.api.saveNote(qid, nextContent);
      item.note = nextContent;
      store.noteDrafts.set(qid, nextContent);
      ctx.toast(nextContent.trim() ? '笔记已保存' : '笔记已清空', 'success');
      if (typeof onSaved === 'function') onSaved(nextContent);
    } catch (err) {
      if (err.status !== 401) {
        ctx.toast(err.message || '保存笔记失败', 'error');
      }
    } finally {
      store.savingNoteIds.delete(qid);
      rerender();
    }
  }

  return h(
    'div',
    { className: 'lib-note-editor' },
    h('div', { className: 'lib-note-editor-head' }, h('span', { className: 'lib-detail-label' }, '我的笔记')),
    textarea,
    h(
      'div',
      { className: 'lib-note-editor-actions' },
      h('span', { className: 'lib-note-hint' }, 'Ctrl / ⌘ + S 保存'),
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-primary btn-sm lib-note-save-btn',
          disabled: !dirty || saving,
          onClick: doSave,
        },
        saving ? '保存中…' : '保存笔记',
      ),
    ),
  );
}

function renderDetailBody(item, keyword, store, ctx, rerender, onNoteSaved) {
  const answerText = formatAnswerDisplay(item, item.answer);
  const sharedText = item.group?.sharedStem || item.group?.material || '';
  const groupBlock = sharedText
    ? h(
        'div',
        { className: 'lib-material-box' },
        h(
          'div',
          { className: 'lib-detail-label' },
          item.group?.title || (getQuestionDisplayType(item) === 'X_PAIR' ? 'X型配对 · 共用备选答案' : '共用材料'),
        ),
        h('div', { className: 'lib-material-text' }, sharedText),
      )
    : null;

  return h(
    'div',
    { className: 'lib-detail-panel' },
    groupBlock,
    renderImagesRow(item.images, ctx.openLightbox),
    renderOptionList(item, keyword),
    h(
      'div',
      { className: 'lib-answer-box' },
      h('span', { className: 'lib-answer-label' }, '参考答案'),
      h('span', { className: 'lib-answer-value' }, answerText || '—'),
      item.hasAiExplanation
        ? h('span', { className: 'lib-badge is-ai' }, '含 AI 解析')
        : null,
    ),
    item.explanation
      ? h(
          'div',
          { className: 'lib-exp-box' },
          h('div', { className: 'lib-detail-label' }, '解析'),
          h('div', { className: 'lib-exp-text' }, safeRenderHighlighted(item.explanation, [], keyword)),
        )
      : null,
    renderInlineNoteEditor(item, store, ctx, rerender, onNoteSaved),
  );
}

function renderPagination(page, pageSize, total, onPage) {
  const totalPages = Math.max(1, Math.ceil((Number(total) || 0) / Math.max(1, pageSize)));
  if (totalPages <= 1) return null;
  return h(
    'div',
    { className: 'lib-pagination' },
    h(
      'button',
      {
        type: 'button',
        className: 'btn btn-secondary btn-sm',
        disabled: page <= 1,
        onClick: () => onPage(page - 1),
      },
      icon('back', { size: 14 }),
      '上一页',
    ),
    h('span', { className: 'lib-page-info' }, `第 ${page} / ${totalPages} 页 · 共 ${total} 题`),
    h(
      'button',
      {
        type: 'button',
        className: 'btn btn-secondary btn-sm',
        disabled: page >= totalPages,
        onClick: () => onPage(page + 1),
      },
      '下一页',
      icon('next', { size: 14 }),
    ),
  );
}

function renderScopeToggle(scope, hasActiveBank, onChange) {
  return h(
    'div',
    { className: 'segmented-control lib-scope-toggle', role: 'group', 'aria-label': '题库范围' },
    h(
      'button',
      {
        type: 'button',
        className: `segmented-btn${scope === 'current' ? ' is-active' : ''}`,
        disabled: !hasActiveBank,
        onClick: () => onChange('current'),
      },
      '当前题库',
    ),
    h(
      'button',
      {
        type: 'button',
        className: `segmented-btn${scope === 'all' ? ' is-active' : ''}`,
        onClick: () => onChange('all'),
      },
      '全部题库',
    ),
  );
}

function startSessionFromIds(ctx, ids, options = {}) {
  const { questionIds, startIndex } = buildWindowedIds(ids, options.focusId ?? null);
  if (questionIds.length === 0) {
    ctx.toast('暂无可练习的筛选结果', 'info');
    return;
  }
  const activeBankId = options.bankId ?? ctx.state.activeBankId ?? null;
  if (ids.length > MAX_SESSION_IDS) {
    ctx.toast(`筛选共 ${ids.length} 题，已截取当前区间 ${questionIds.length} 题开练`, 'info');
  }
  ctx.startCustomSession({
    bankId: activeBankId,
    mode: options.mode || 'TOPIC',
    questionIds,
    startIndex,
    practiceMode: options.practiceMode || 'answer',
    shuffleOptions: Boolean(options.shuffleOptions),
    label: options.label || '',
  });
}

/* ──────────────────────────────────────────────────────────────
 * 1. 题库与搜题 (`#/bank`)
 * ────────────────────────────────────────────────────────────── */

function getBrowseKey(state) {
  const bankId = browseState.scope === 'current' ? (state.activeBankId ?? '') : 'all';
  return [
    bankId,
    browseState.q.trim(),
    browseState.filter,
    browseState.type,
    browseState.chapterId,
  ].join('|');
}

function buildBrowseParams() {
  const params = {
    filter: browseState.filter,
    pageSize: BROWSE_CHUNK_SIZE,
  };
  if (browseState.scope === 'current' && activeBankIdForBrowse !== null) {
    params.bankId = activeBankIdForBrowse;
  }
  if (browseState.q.trim()) params.q = browseState.q.trim();
  if (browseState.type) params.type = browseState.type;
  if (browseState.chapterId !== '') params.chapterId = browseState.chapterId;
  return params;
}

let activeBankIdForBrowse = null;

async function fetchBrowse(ctx, root) {
  const seq = ++browseState.reqSeq;
  browseState.loading = true;
  browseState.loadingMore = false;
  browseState.error = '';
  browseState.fullyLoaded = false;
  browseState.nextPage = 1;
  browseResetScrollNextPaint = true;
  activeBankIdForBrowse = ctx.state.activeBankId;
  const key = getBrowseKey(ctx.state);
  browseState.loadedKey = key;
  paintBankBrowse(root, ctx);

  try {
    const params = buildBrowseParams();
    params.page = 1;
    const res = await ctx.api.browseQuestions(params);
    if (seq !== browseState.reqSeq) return;
    browseState.items = Array.isArray(res?.items) ? res.items.slice(0, MAX_BROWSE_ITEMS) : [];
    browseState.total = Number(res?.total) || browseState.items.length;
    browseState.matchedIds = Array.isArray(res?.matchedIds)
      ? res.matchedIds
      : browseState.items.map((it) => it.id);
    browseState.nextPage = 2;
    browseState.fullyLoaded = browseState.items.length >= browseState.total ||
      browseState.items.length < BROWSE_CHUNK_SIZE;
    if (browseState.selectedId !== null && !browseState.items.some((it) => it.id === browseState.selectedId)) {
      browseState.selectedId = null;
    }
  } catch (err) {
    if (seq !== browseState.reqSeq) return;
    if (err.status !== 401) {
      browseState.error = err.message || '加载题库列表失败';
    }
    browseState.fullyLoaded = true;
  } finally {
    if (seq === browseState.reqSeq) {
      browseState.loading = false;
      if (browseState.pendingRefresh && ctx.state.route === 'bank') {
        browseState.pendingRefresh = false;
        fetchBrowse(ctx, root);
        return;
      }
      if (ctx.state.route === 'bank') {
        paintBankBrowse(root, ctx);
      }
      if (!browseState.fullyLoaded) {
        loadMoreBrowse(ctx, root, seq);
      }
    }
  }
}

async function loadMoreBrowse(ctx, root, seq) {
  if (seq !== browseState.reqSeq || browseState.fullyLoaded || browseState.loadingMore) return;
  browseState.loadingMore = true;
  if (ctx.state.route === 'bank') paintBankBrowse(root, ctx);
  let stop = false;
  try {
    const params = buildBrowseParams();
    params.page = browseState.nextPage;
    const res = await ctx.api.browseQuestions(params);
    if (seq !== browseState.reqSeq) return;
    const more = Array.isArray(res?.items) ? res.items : [];
    if (more.length === 0) {
      browseState.fullyLoaded = true;
      stop = true;
    } else {
      const seen = new Set(browseState.items.map((it) => it.id));
      for (const item of more) {
        if (browseState.items.length >= MAX_BROWSE_ITEMS) {
          browseState.fullyLoaded = true;
          break;
        }
        if (!seen.has(item.id)) {
          browseState.items.push(item);
          seen.add(item.id);
        }
      }
      browseState.nextPage += 1;
      if (browseState.items.length >= browseState.total || more.length < BROWSE_CHUNK_SIZE) {
        browseState.fullyLoaded = true;
      }
    }
  } catch (err) {
    if (seq !== browseState.reqSeq) return;
    if (err.status !== 401) {
      browseState.error = err.message || '加载更多题目失败';
    }
    browseState.fullyLoaded = true;
    stop = true;
  } finally {
    if (seq === browseState.reqSeq) {
      browseState.loadingMore = false;
      if (ctx.state.route === 'bank') paintBankBrowse(root, ctx);
      if (!stop && !browseState.fullyLoaded) {
        loadMoreBrowse(ctx, root, seq);
      }
    }
  }
}

function paintBankBrowseLegacy(root, ctx) {
  const activeEl = document.activeElement;
  const restoreSearchFocus = activeEl && activeEl.id === 'bank-search-input';
  const selStart = restoreSearchFocus ? activeEl.selectionStart : null;
  const selEnd = restoreSearchFocus ? activeEl.selectionEnd : null;

  clearChildren(root);
  const { state } = ctx;
  const hasBank = state.activeBankId !== null;
  const chapters = browseState.scope === 'current' && Array.isArray(state.bankMeta?.chapters)
    ? state.bankMeta.chapters
    : [];

  const searchInput = h('input', {
    id: 'bank-search-input',
    type: 'search',
    className: 'lib-search-input',
    placeholder: '搜索题干、选项、解析或知识点（支持空格多关键词）…',
    value: browseState.q,
    'aria-label': '搜索题目',
    onInput: (e) => {
      browseState.q = e.target.value;
      browseState.page = 1;
      if (browseState.debounceTimer) window.clearTimeout(browseState.debounceTimer);
      browseState.debounceTimer = window.setTimeout(() => {
        fetchBrowse(ctx, root);
      }, SEARCH_DEBOUNCE_MS);
    },
    onKeydown: (e) => {
      if (e.key === 'Enter' && !e.isComposing) {
        if (browseState.debounceTimer) window.clearTimeout(browseState.debounceTimer);
        browseState.page = 1;
        fetchBrowse(ctx, root);
      }
    },
  });

  const rerender = () => paintBankBrowse(root, ctx);

  const header = h(
    'header',
    { className: 'lib-page-header' },
    h(
      'div',
      { className: 'lib-header-title-wrap' },
      h('h1', { className: 'lib-page-title' }, '题库与搜题'),
      h('span', { className: 'lib-count-badge' }, `共 ${browseState.total} 题`),
    ),
    h(
      'div',
      { className: 'lib-header-actions' },
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-secondary btn-sm',
          onClick: () => ctx.navigate?.('papers'),
        },
        icon('fileText', { size: 15 }),
        '真题套卷',
      ),
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-secondary btn-sm',
          disabled: browseState.matchedIds.length === 0,
          onClick: () => startSessionFromIds(ctx, browseState.matchedIds, {
            practiceMode: 'recite',
            label: '筛选背题浏览',
          }),
        },
        icon('eye', { size: 15 }),
        '背题浏览',
      ),
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-primary btn-sm',
          disabled: browseState.matchedIds.length === 0,
          onClick: () => startSessionFromIds(ctx, browseState.matchedIds, {
            practiceMode: 'answer',
            label: '筛选结果练习',
          }),
        },
        icon('play', { size: 14, filled: true }),
        '筛选结果一键开练',
      ),
    ),
  );

  const typeSelect = h(
    'select',
    {
      className: 'lib-select',
      'aria-label': '按题型筛选',
      onChange: (e) => {
        browseState.type = e.target.value;
        browseState.page = 1;
        fetchBrowse(ctx, root);
      },
    },
    h('option', { value: '', selected: browseState.type === '' }, '全部题型'),
    ...QUESTION_DISPLAY_TYPES.map((t) =>
      h('option', { value: t, selected: browseState.type === t }, TYPE_LABELS[t] || t),
    ),
  );

  const chapterSelect = chapters.length > 0
    ? h(
        'select',
        {
          className: 'lib-select',
          'aria-label': '按章节筛选',
          onChange: (e) => {
            browseState.chapterId = e.target.value;
            browseState.page = 1;
            fetchBrowse(ctx, root);
          },
        },
        h('option', { value: '', selected: browseState.chapterId === '' }, '全部章节'),
        ...chapters.map((ch) =>
          h(
            'option',
            { value: String(ch.id), selected: browseState.chapterId === String(ch.id) },
            `${ch.name} (${ch.count ?? 0})`,
          ),
        ),
      )
    : null;

  const toolbar = h(
    'section',
    { className: 'lib-toolbar-card' },
    h(
      'div',
      { className: 'lib-search-row' },
      renderScopeToggle(browseState.scope, hasBank, (nextScope) => {
        if (browseState.scope === nextScope) return;
        browseState.scope = nextScope;
        browseState.chapterId = '';
        browseState.page = 1;
        fetchBrowse(ctx, root);
      }),
      h(
        'div',
        { className: 'lib-search-box' },
        icon('search', { size: 16, className: 'lib-search-icon' }),
        searchInput,
        browseState.q
          ? h(
              'button',
              {
                type: 'button',
                className: 'lib-search-clear',
                'aria-label': '清空搜索',
                onClick: () => {
                  browseState.q = '';
                  browseState.page = 1;
                  if (browseState.debounceTimer) window.clearTimeout(browseState.debounceTimer);
                  fetchBrowse(ctx, root);
                },
              },
              icon('close', { size: 14 }),
            )
          : null,
      ),
    ),
    h(
      'div',
      { className: 'lib-filter-row' },
      h(
        'div',
        { className: 'chip-group lib-filter-chips' },
        ...BROWSE_FILTERS.map((f) =>
          h(
            'button',
            {
              type: 'button',
              className: `filter-chip${browseState.filter === f.id ? ' is-active' : ''}`,
              onClick: () => {
                if (browseState.filter === f.id) return;
                browseState.filter = f.id;
                browseState.page = 1;
                fetchBrowse(ctx, root);
              },
            },
            f.label,
          ),
        ),
        h(
          'button',
          {
            type: 'button',
            className: `filter-chip${browseState.type === 'X_PAIR' ? ' is-active' : ''}`,
            'aria-pressed': String(browseState.type === 'X_PAIR'),
            onClick: () => {
              browseState.type = browseState.type === 'X_PAIR' ? '' : 'X_PAIR';
              browseState.page = 1;
              fetchBrowse(ctx, root);
            },
          },
          'X型配对',
        ),
      ),
      h('div', { className: 'lib-select-group' }, typeSelect, chapterSelect),
    ),
  );

  const listWrap = h('div', { className: 'lib-list' });

  if (browseState.loading && browseState.items.length === 0) {
    listWrap.appendChild(
      h('div', { className: 'empty-card' }, h('div', { className: 'boot-spinner', 'aria-hidden': 'true' })),
    );
  } else if (browseState.error) {
    listWrap.appendChild(
      h(
        'div',
        { className: 'empty-card' },
        h('div', { className: 'empty-title' }, browseState.error),
        h(
          'button',
          { type: 'button', className: 'btn btn-primary btn-sm', onClick: () => fetchBrowse(ctx, root) },
          '重试',
        ),
      ),
    );
  } else if (browseState.items.length === 0) {
    listWrap.appendChild(
      h(
        'div',
        { className: 'empty-card' },
        icon('search', { size: 28, className: 'empty-icon' }),
        h('div', { className: 'empty-title' }, '没有符合条件的题目'),
        h('div', { className: 'empty-sub' }, '试试清空关键词或切换筛选状态'),
      ),
    );
  } else {
    const keyword = browseState.q.trim();
    for (const item of browseState.items) {
      const expanded = browseState.expandedIds.has(item.id);
      const card = h(
        'article',
        { className: `lib-item-card${expanded ? ' is-expanded' : ''}${browseState.loading ? ' is-dim' : ''}` },
        h(
          'div',
          { className: 'lib-item-meta' },
          h(
            'div',
            { className: 'lib-meta-left' },
            item.sourceNumber !== undefined && item.sourceNumber !== null && item.sourceNumber !== ''
              ? h('span', { className: 'lib-num' }, `#${item.sourceNumber}`)
              : h('span', { className: 'lib-num' }, `#${item.id}`),
            browseState.scope === 'all' && item.bankName
              ? h('span', { className: 'lib-badge is-bank' }, item.bankName)
              : null,
            renderTypeBadge(item),
            item.chapterName ? h('span', { className: 'lib-chapter-text' }, item.chapterName) : null,
            item.isWrongPending ? h('span', { className: 'lib-badge is-wrong' }, `错 ${item.wrongCount || 1} 次`) : null,
            item.isMastered ? h('span', { className: 'lib-badge is-mastered' }, '已斩') : null,
            item.needsReview ? h('span', { className: 'lib-badge is-warn' }, '待复核') : null,
            renderRecentDots(item.recentHistory),
          ),
          h(
            'button',
            {
              type: 'button',
              className: `icon-btn icon-btn-sm lib-fav-btn${item.isFavorite ? ' is-active' : ''}`,
              title: item.isFavorite ? '取消收藏' : '收藏本题',
              'aria-label': item.isFavorite ? '取消收藏' : '收藏本题',
              'aria-pressed': String(Boolean(item.isFavorite)),
              onClick: async () => {
                try {
                  const desired = !item.isFavorite;
                  const res = typeof ctx.api.setFavorite === 'function'
                    ? await ctx.api.setFavorite(item.id, desired)
                    : await ctx.api.toggleFavorite(item.id);
                  item.isFavorite = typeof res?.isFavorite === 'boolean' ? res.isFavorite : desired;
                  ctx.toast(item.isFavorite ? '已加入收藏' : '已取消收藏', 'success');
                  rerender();
                } catch (err) {
                  if (err.status !== 401) ctx.toast(err.message || '操作失败', 'error');
                }
              },
            },
            icon('star', { size: 16, filled: Boolean(item.isFavorite) }),
          ),
        ),
        h(
          'button',
          {
            type: 'button',
            className: 'lib-stem-btn',
            onClick: () => {
              if (expanded) browseState.expandedIds.delete(item.id);
              else browseState.expandedIds.add(item.id);
              rerender();
            },
          },
          h('div', { className: 'lib-stem-text' }, safeRenderHighlighted(item.stem, item.highlights, keyword)),
        ),
        item.note && !expanded
          ? h('div', { className: 'lib-note-preview' }, icon('note', { size: 13 }), h('span', null, item.note))
          : null,
        h(
          'div',
          { className: 'lib-item-actions' },
          h(
            'button',
            {
              type: 'button',
              className: 'btn btn-ghost btn-sm',
              onClick: () => {
                if (expanded) browseState.expandedIds.delete(item.id);
                else browseState.expandedIds.add(item.id);
                rerender();
              },
            },
            icon('chevronDown', { size: 14, className: expanded ? 'is-rotated' : '' }),
            expanded ? '收起详情' : '展开答案与解析',
          ),
          h(
            'button',
            {
              type: 'button',
              className: 'btn btn-secondary btn-sm',
              onClick: () => startSessionFromIds(ctx, browseState.matchedIds, {
                focusId: item.id,
                bankId: item.bankId,
                practiceMode: 'answer',
                label: '题库跳转练习',
              }),
            },
            icon('play', { size: 13, filled: true }),
            '从此题开始刷',
          ),
        ),
        expanded ? renderDetailBody(item, keyword, browseState, ctx, rerender) : null,
      );
      listWrap.appendChild(card);
    }
  }

  root.appendChild(
    h(
      'div',
      { className: 'lib-page' },
      header,
      toolbar,
      listWrap,
    ),
  );

  if (restoreSearchFocus) {
    const nextInput = document.getElementById('bank-search-input');
    if (nextInput) {
      nextInput.focus();
      if (selStart !== null && selEnd !== null) {
        try {
          nextInput.setSelectionRange(selStart, selEnd);
        } catch {
          // Ignore selection errors on search inputs in older engines.
        }
      }
    }
  }
}

function renderBrowseRow(item, index, keyword, ctx, root) {
  const selected = browseState.selectedId === item.id;
  const rerender = () => paintBankBrowse(root, ctx);
  return h(
    'div',
    {
      className: `w2-bank-row${selected ? ' is-selected' : ''}`,
      role: 'listitem',
      dataset: { patchKey: `bank-row-${item.id}` },
      style: {
        position: 'absolute',
        top: `${index * BROWSE_ROW_HEIGHT}px`,
        left: '0',
        right: '0',
        height: `${BROWSE_ROW_HEIGHT}px`,
      },
    },
    h(
      'button',
      {
        type: 'button',
        className: 'w2-bank-row-main',
        onClick: () => {
          browseState.selectedId = browseState.selectedId === item.id ? null : item.id;
          rerender();
        },
      },
      h(
        'div',
        { className: 'lib-item-meta' },
        h(
          'div',
          { className: 'lib-meta-left' },
          h(
            'span',
            { className: 'lib-num' },
            item.sourceNumber !== undefined && item.sourceNumber !== null && item.sourceNumber !== ''
              ? `#${item.sourceNumber}`
              : `#${item.id}`,
          ),
          browseState.scope === 'all' && item.bankName
            ? h('span', { className: 'lib-badge is-bank' }, item.bankName)
            : null,
          renderTypeBadge(item),
          item.chapterName ? h('span', { className: 'lib-chapter-text' }, item.chapterName) : null,
          item.isWrongPending ? h('span', { className: 'lib-badge is-wrong' }, `错 ${item.wrongCount || 1} 次`) : null,
          item.isMastered ? h('span', { className: 'lib-badge is-mastered' }, '已斩') : null,
          item.needsReview ? h('span', { className: 'lib-badge is-warn' }, '待复核') : null,
          renderRecentDots(item.recentHistory),
        ),
      ),
      h('div', { className: 'w2-bank-row-stem' }, safeRenderHighlighted(item.stem, item.highlights, keyword)),
      item.note
        ? h('div', { className: 'lib-note-preview w2-bank-row-note' }, icon('note', { size: 12 }), h('span', null, item.note))
        : null,
    ),
    h(
      'button',
      {
        type: 'button',
        className: `icon-btn icon-btn-sm lib-fav-btn${item.isFavorite ? ' is-active' : ''}`,
        title: item.isFavorite ? '取消收藏' : '收藏本题',
        'aria-label': item.isFavorite ? '取消收藏' : '收藏本题',
        'aria-pressed': String(Boolean(item.isFavorite)),
        onClick: async () => {
          try {
            const desired = !item.isFavorite;
            const res = typeof ctx.api.setFavorite === 'function'
              ? await ctx.api.setFavorite(item.id, desired)
              : await ctx.api.toggleFavorite(item.id);
            item.isFavorite = typeof res?.isFavorite === 'boolean' ? res.isFavorite : desired;
            ctx.toast(item.isFavorite ? '已加入收藏' : '已取消收藏', 'success');
            rerender();
          } catch (err) {
            if (err.status !== 401) ctx.toast(err.message || '操作失败', 'error');
          }
        },
      },
      icon('star', { size: 16, filled: Boolean(item.isFavorite) }),
    ),
  );
}

function renderBrowseDetail(item, keyword, ctx, root) {
  const rerender = () => paintBankBrowse(root, ctx);
  return h(
    'section',
    {
      className: 'lib-item-card w2-bank-detail',
      dataset: { patchKey: 'bank-detail-panel' },
    },
    h(
      'div',
      { className: 'w2-bank-detail-head' },
      h(
        'div',
        { className: 'lib-item-meta' },
        h(
          'div',
          { className: 'lib-meta-left' },
          h(
            'span',
            { className: 'lib-num' },
            item.sourceNumber !== undefined && item.sourceNumber !== null && item.sourceNumber !== ''
              ? `#${item.sourceNumber}`
              : `#${item.id}`,
          ),
          renderTypeBadge(item),
          item.isWrongPending ? h('span', { className: 'lib-badge is-wrong' }, `错 ${item.wrongCount || 1} 次`) : null,
          item.isMastered ? h('span', { className: 'lib-badge is-mastered' }, '已斩') : null,
          item.needsReview ? h('span', { className: 'lib-badge is-warn' }, '待复核') : null,
        ),
      ),
      h(
        'div',
        { className: 'w2-bank-detail-actions' },
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-secondary btn-sm',
            onClick: () => startSessionFromIds(ctx, browseState.matchedIds, {
              focusId: item.id,
              bankId: item.bankId,
              practiceMode: 'answer',
              label: '题库跳转练习',
            }),
          },
          icon('play', { size: 13, filled: true }),
          '从此题开始刷',
        ),
        h(
          'button',
          {
            type: 'button',
            className: 'icon-btn icon-btn-sm',
            'aria-label': '关闭详情',
            title: '关闭详情',
            onClick: () => {
              browseState.selectedId = null;
              rerender();
            },
          },
          icon('close', { size: 15 }),
        ),
      ),
    ),
    h('div', { className: 'w2-bank-detail-stem' }, safeRenderHighlighted(item.stem, item.highlights, keyword)),
    renderDetailBody(item, keyword, browseState, ctx, rerender),
  );
}

function paintBankBrowse(root, ctx) {
  const activeEl = document.activeElement;
  const restoreSearchFocus = activeEl && activeEl.id === 'bank-search-input';
  const selStart = restoreSearchFocus ? activeEl.selectionStart : null;
  const selEnd = restoreSearchFocus ? activeEl.selectionEnd : null;

  const { state } = ctx;
  const hasBank = state.activeBankId !== null;
  const chapters = browseState.scope === 'current' && Array.isArray(state.bankMeta?.chapters)
    ? state.bankMeta.chapters
    : [];
  const rerender = () => paintBankBrowse(root, ctx);

  const searchInput = h('input', {
    id: 'bank-search-input',
    type: 'search',
    className: 'lib-search-input',
    placeholder: '搜索题干、选项、解析或知识点（支持空格多关键词）…',
    value: browseState.q,
    'aria-label': '搜索题目',
    onInput: (e) => {
      browseState.q = e.target.value;
      if (browseState.debounceTimer) window.clearTimeout(browseState.debounceTimer);
      browseState.debounceTimer = window.setTimeout(() => {
        fetchBrowse(ctx, root);
      }, SEARCH_DEBOUNCE_MS);
    },
    onKeydown: (e) => {
      if (e.key === 'Enter' && !e.isComposing) {
        if (browseState.debounceTimer) window.clearTimeout(browseState.debounceTimer);
        fetchBrowse(ctx, root);
      }
    },
  });

  const header = h(
    'header',
    { className: 'lib-page-header' },
    h(
      'div',
      { className: 'lib-header-title-wrap' },
      h('h1', { className: 'lib-page-title' }, '题库与搜题'),
      h(
        'span',
        { className: 'lib-count-badge' },
        browseState.loadingMore
          ? `共 ${browseState.total} 题 · 载入中`
          : `共 ${browseState.total} 题`,
      ),
    ),
    h(
      'div',
      { className: 'lib-header-actions' },
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-secondary btn-sm',
          onClick: () => ctx.navigate?.('papers'),
        },
        icon('fileText', { size: 15 }),
        '真题套卷',
      ),
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-secondary btn-sm',
          disabled: browseState.matchedIds.length === 0,
          onClick: () => startSessionFromIds(ctx, browseState.matchedIds, {
            practiceMode: 'recite',
            label: '筛选背题浏览',
          }),
        },
        icon('eye', { size: 15 }),
        '背题浏览',
      ),
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-primary btn-sm',
          disabled: browseState.matchedIds.length === 0,
          onClick: () => startSessionFromIds(ctx, browseState.matchedIds, {
            practiceMode: 'answer',
            label: '筛选结果练习',
          }),
        },
        icon('play', { size: 14, filled: true }),
        '筛选结果一键开练',
      ),
    ),
  );

  const typeSelect = h(
    'select',
    {
      className: 'lib-select',
      'aria-label': '按题型筛选',
      onChange: (e) => {
        browseState.type = e.target.value;
        fetchBrowse(ctx, root);
      },
    },
    h('option', { value: '', selected: browseState.type === '' }, '全部题型'),
    ...QUESTION_DISPLAY_TYPES.map((t) =>
      h('option', { value: t, selected: browseState.type === t }, TYPE_LABELS[t] || t),
    ),
  );

  const chapterSelect = chapters.length > 0
    ? h(
        'select',
        {
          className: 'lib-select',
          'aria-label': '按章节筛选',
          onChange: (e) => {
            browseState.chapterId = e.target.value;
            fetchBrowse(ctx, root);
          },
        },
        h('option', { value: '', selected: browseState.chapterId === '' }, '全部章节'),
        ...chapters.map((ch) =>
          h(
            'option',
            { value: String(ch.id), selected: browseState.chapterId === String(ch.id) },
            `${ch.name} (${ch.count ?? 0})`,
          ),
        ),
      )
    : null;

  const toolbar = h(
    'section',
    { className: 'lib-toolbar-card' },
    h(
      'div',
      { className: 'lib-search-row' },
      renderScopeToggle(browseState.scope, hasBank, (nextScope) => {
        if (browseState.scope === nextScope) return;
        browseState.scope = nextScope;
        browseState.chapterId = '';
        fetchBrowse(ctx, root);
      }),
      h(
        'div',
        { className: 'lib-search-box' },
        icon('search', { size: 16, className: 'lib-search-icon' }),
        searchInput,
        browseState.q
          ? h(
              'button',
              {
                type: 'button',
                className: 'lib-search-clear',
                'aria-label': '清空搜索',
                onClick: () => {
                  browseState.q = '';
                  if (browseState.debounceTimer) window.clearTimeout(browseState.debounceTimer);
                  fetchBrowse(ctx, root);
                },
              },
              icon('close', { size: 14 }),
            )
          : null,
      ),
    ),
    h(
      'div',
      { className: 'lib-filter-row' },
      h(
        'div',
        { className: 'chip-group lib-filter-chips' },
        ...BROWSE_FILTERS.map((f) =>
          h(
            'button',
            {
              type: 'button',
              className: `filter-chip${browseState.filter === f.id ? ' is-active' : ''}`,
              onClick: () => {
                if (browseState.filter === f.id) return;
                browseState.filter = f.id;
                fetchBrowse(ctx, root);
              },
            },
            f.label,
          ),
        ),
        h(
          'button',
          {
            type: 'button',
            className: `filter-chip${browseState.type === 'X_PAIR' ? ' is-active' : ''}`,
            'aria-pressed': String(browseState.type === 'X_PAIR'),
            onClick: () => {
              browseState.type = browseState.type === 'X_PAIR' ? '' : 'X_PAIR';
              fetchBrowse(ctx, root);
            },
          },
          'X型配对',
        ),
      ),
      h('div', { className: 'lib-select-group' }, typeSelect, chapterSelect),
    ),
  );

  const keyword = browseState.q.trim();
  const selectedItem = browseState.items.find((it) => it.id === browseState.selectedId) || null;
  const detailPanel = selectedItem ? renderBrowseDetail(selectedItem, keyword, ctx, root) : null;

  let listSection;
  let listScroll = null;
  let rowsHost = null;
  if (browseState.loading && browseState.items.length === 0) {
    listSection = h(
      'div',
      { className: 'lib-list' },
      h('div', { className: 'empty-card' }, h('div', { className: 'boot-spinner', 'aria-hidden': 'true' })),
    );
  } else if (browseState.error && browseState.items.length === 0) {
    listSection = h(
      'div',
      { className: 'lib-list' },
      h(
        'div',
        { className: 'empty-card' },
        h('div', { className: 'empty-title' }, browseState.error),
        h(
          'button',
          { type: 'button', className: 'btn btn-primary btn-sm', onClick: () => fetchBrowse(ctx, root) },
          '重试',
        ),
      ),
    );
  } else if (browseState.items.length === 0) {
    listSection = h(
      'div',
      { className: 'lib-list' },
      h(
        'div',
        { className: 'empty-card' },
        icon('search', { size: 28, className: 'empty-icon' }),
        h('div', { className: 'empty-title' }, '没有符合条件的题目'),
        h('div', { className: 'empty-sub' }, '试试清空关键词或切换筛选状态'),
      ),
    );
  } else {
    listScroll = h('div', {
      className: 'lib-list w2-bank-scroll',
      role: 'list',
      'aria-label': '题目列表（窗口化渲染）',
    });
    rowsHost = h('div', { className: 'w2-bank-rows' });
    rowsHost.style.height = `${browseState.items.length * BROWSE_ROW_HEIGHT}px`;
    listScroll.appendChild(rowsHost);
    listSection = listScroll;
  }

  const listMeta = h(
    'div',
    { className: 'w2-bank-list-meta' },
    browseState.loadingMore
      ? `已载入 ${browseState.items.length} / ${browseState.total} 题，后台继续加载…`
      : browseState.items.length > 0
        ? `已载入 ${browseState.items.length} / ${browseState.total} 题 · 千题列表仅渲染可见行`
        : '',
  );

  patchRoot(
    root,
    h(
      'div',
      { className: 'lib-page w2-bank-page' },
      header,
      toolbar,
      detailPanel,
      listSection,
      listMeta,
    ),
  );

  if (listScroll && rowsHost) {
    const liveScroll = (typeof root.querySelector === 'function' && root.querySelector('.w2-bank-scroll')) || listScroll;
    const liveRows = (typeof root.querySelector === 'function' && root.querySelector('.w2-bank-rows')) || rowsHost;
    liveRows.style.height = `${browseState.items.length * BROWSE_ROW_HEIGHT}px`;
    const drawWindow = () => {
      const viewport = Number(liveScroll.clientHeight) || 560;
      const scrollTop = Number(liveScroll.scrollTop) || 0;
      const start = Math.max(0, Math.floor(scrollTop / BROWSE_ROW_HEIGHT) - BROWSE_OVERSCAN);
      const end = Math.min(
        browseState.items.length,
        Math.ceil((scrollTop + viewport) / BROWSE_ROW_HEIGHT) + BROWSE_OVERSCAN,
      );
      const rows = [];
      for (let i = start; i < end; i += 1) {
        rows.push(renderBrowseRow(browseState.items[i], i, keyword, ctx, root));
      }
      patchChildren(liveRows, rows);
    };
    liveScroll.onscroll = () => {
      browseState.scrollTop = Number(liveScroll.scrollTop) || 0;
      if (typeof window.requestAnimationFrame === 'function') {
        if (browseScrollRafId !== null) window.cancelAnimationFrame(browseScrollRafId);
        browseScrollRafId = window.requestAnimationFrame(() => {
          browseScrollRafId = null;
          drawWindow();
        });
      } else {
        drawWindow();
      }
    };
    if (browseResetScrollNextPaint) {
      browseResetScrollNextPaint = false;
      browseState.scrollTop = 0;
      liveScroll.scrollTop = 0;
    } else if (browseState.scrollTop > 0) {
      liveScroll.scrollTop = browseState.scrollTop;
    }
    drawWindow();
  }

  if (restoreSearchFocus) {
    const nextInput = document.getElementById('bank-search-input');
    if (nextInput) {
      nextInput.focus();
      if (selStart !== null && selEnd !== null) {
        try {
          nextInput.setSelectionRange(selStart, selEnd);
        } catch {
          // Ignore selection errors on search inputs in older engines.
        }
      }
    }
  }
}

export function renderBankBrowse(root, ctx) {
  if (ctx.state.activeBankId === null && browseState.scope === 'current') {
    browseState.scope = 'all';
  }
  if (browseState.lastBankId !== ctx.state.activeBankId && browseState.scope === 'current') {
    browseState.lastBankId = ctx.state.activeBankId;
    browseState.chapterId = '';
  }
  const key = getBrowseKey(ctx.state);
  if (browseState.loadedKey !== key && !browseState.loading) {
    fetchBrowse(ctx, root);
  } else {
    paintBankBrowse(root, ctx);
  }
}

/* ──────────────────────────────────────────────────────────────
 * 2. 错题本 (`#/wrong`)
 * ────────────────────────────────────────────────────────────── */

function getWrongKey(state) {
  const bankId = wrongState.scope === 'current' ? (state.activeBankId ?? '') : 'all';
  return [bankId, wrongState.sort, wrongState.reason, wrongState.q.trim()].join('|');
}

async function fetchWrong(ctx, root) {
  const seq = ++wrongState.reqSeq;
  wrongState.loading = true;
  wrongState.error = '';
  wrongState.loadedKey = getWrongKey(ctx.state);
  paintWrongBook(root, ctx);

  try {
    const params = {
      sort: wrongState.sort,
    };
    if (wrongState.scope === 'current' && ctx.state.activeBankId !== null) {
      params.bankId = ctx.state.activeBankId;
    }
    if (wrongState.reason) params.reason = wrongState.reason;
    if (wrongState.q.trim()) params.q = wrongState.q.trim();

    const res = await ctx.api.getWrongList(params);
    if (seq !== wrongState.reqSeq) return;
    wrongState.items = Array.isArray(res?.items) ? res.items : [];
    wrongState.total = Number(res?.total) || wrongState.items.length;
    wrongState.matchedIds = Array.isArray(res?.matchedIds)
      ? res.matchedIds
      : wrongState.items.map((it) => it.id);
    const validIds = new Set(wrongState.items.map((it) => it.id));
    for (const id of Array.from(wrongState.selectedIds)) {
      if (!validIds.has(id)) wrongState.selectedIds.delete(id);
    }
  } catch (err) {
    if (seq !== wrongState.reqSeq) return;
    if (err.status !== 401) {
      wrongState.error = err.message || '加载错题本失败';
    }
  } finally {
    if (seq === wrongState.reqSeq) {
      wrongState.loading = false;
      if (wrongState.pendingRefresh && ctx.state.route === 'wrong') {
        wrongState.pendingRefresh = false;
        fetchWrong(ctx, root);
        return;
      }
      if (ctx.state.route === 'wrong') {
        paintWrongBook(root, ctx);
      }
    }
  }
}

function paintWrongBook(root, ctx) {
  const activeEl = document.activeElement;
  const restoreSearchFocus = activeEl && activeEl.id === 'wrong-search-input';
  const selStart = restoreSearchFocus ? activeEl.selectionStart : null;
  const selEnd = restoreSearchFocus ? activeEl.selectionEnd : null;

  const { state } = ctx;
  const hasBank = state.activeBankId !== null;
  const rerender = () => paintWrongBook(root, ctx);

  const selectedCount = wrongState.selectedIds.size;
  const visibleItems = wrongState.type
    ? wrongState.items.filter((it) => getQuestionDisplayType(it) === wrongState.type)
    : wrongState.items;
  const visibleMatchedIds = wrongState.type
    ? visibleItems.map((it) => it.id)
    : wrongState.matchedIds;
  const allChecked = visibleItems.length > 0 && visibleItems.every((it) => wrongState.selectedIds.has(it.id));

  const header = h(
    'header',
    { className: 'lib-page-header' },
    h(
      'div',
      { className: 'lib-header-title-wrap' },
      h('h1', { className: 'lib-page-title' }, '错题本'),
      h('span', { className: 'lib-count-badge is-warn' }, `${wrongState.type ? visibleItems.length : wrongState.total} 道错题`),
    ),
    h(
      'div',
      { className: 'lib-header-actions' },
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-primary btn-sm',
          disabled: visibleMatchedIds.length === 0,
          onClick: () => startSessionFromIds(ctx, visibleMatchedIds, {
            mode: 'WRONG',
            practiceMode: 'answer',
            label: '错题重练',
          }),
        },
        icon('play', { size: 14, filled: true }),
        '一键重练当前筛选错题',
      ),
    ),
  );

  const searchInput = h('input', {
    id: 'wrong-search-input',
    type: 'search',
    className: 'lib-search-input',
    placeholder: '搜索错题题干或知识点…',
    value: wrongState.q,
    'aria-label': '搜索错题',
    onInput: (e) => {
      wrongState.q = e.target.value;
      if (wrongState.debounceTimer) window.clearTimeout(wrongState.debounceTimer);
      wrongState.debounceTimer = window.setTimeout(() => {
        fetchWrong(ctx, root);
      }, SEARCH_DEBOUNCE_MS);
    },
  });

  const sortToggle = h(
    'div',
    { className: 'segmented-control', role: 'group', 'aria-label': '错题排序' },
    h(
      'button',
      {
        type: 'button',
        className: `segmented-btn${wrongState.sort === 'recent' ? ' is-active' : ''}`,
        onClick: () => {
          if (wrongState.sort === 'recent') return;
          wrongState.sort = 'recent';
          fetchWrong(ctx, root);
        },
      },
      '最近答错',
    ),
    h(
      'button',
      {
        type: 'button',
        className: `segmented-btn${wrongState.sort === 'frequency' ? ' is-active' : ''}`,
        onClick: () => {
          if (wrongState.sort === 'frequency') return;
          wrongState.sort = 'frequency';
          fetchWrong(ctx, root);
        },
      },
      '高频错题',
    ),
  );

  const toolbar = h(
    'section',
    { className: 'lib-toolbar-card' },
    h(
      'div',
      { className: 'lib-search-row' },
      renderScopeToggle(wrongState.scope, hasBank, (nextScope) => {
        if (wrongState.scope === nextScope) return;
        wrongState.scope = nextScope;
        wrongState.selectedIds.clear();
        fetchWrong(ctx, root);
      }),
      h(
        'div',
        { className: 'lib-search-box' },
        icon('search', { size: 16, className: 'lib-search-icon' }),
        searchInput,
      ),
      sortToggle,
    ),
    h(
      'div',
      { className: 'lib-filter-row' },
      h(
        'div',
        { className: 'chip-group lib-filter-chips' },
        ...WRONG_REASON_FILTERS.map((rf) =>
          h(
            'button',
            {
              type: 'button',
              className: `filter-chip${wrongState.reason === rf.id ? ' is-active' : ''}`,
              onClick: () => {
                if (wrongState.reason === rf.id) return;
                wrongState.reason = rf.id;
                wrongState.selectedIds.clear();
                fetchWrong(ctx, root);
              },
            },
            rf.label,
          ),
        ),
        h(
          'button',
          {
            type: 'button',
            className: `filter-chip${wrongState.type === 'X_PAIR' ? ' is-active' : ''}`,
            'aria-pressed': String(wrongState.type === 'X_PAIR'),
            onClick: () => {
              wrongState.type = wrongState.type === 'X_PAIR' ? '' : 'X_PAIR';
              wrongState.selectedIds.clear();
              rerender();
            },
          },
          'X型配对',
        ),
      ),
      h(
        'div',
        { className: 'lib-select-group' },
        h(
          'select',
          {
            className: 'lib-select',
            'aria-label': '按题型筛选错题',
            onChange: (e) => {
              wrongState.type = e.target.value;
              wrongState.selectedIds.clear();
              rerender();
            },
          },
          h('option', { value: '', selected: wrongState.type === '' }, '全部题型'),
          ...QUESTION_DISPLAY_TYPES.map((t) =>
            h('option', { value: t, selected: wrongState.type === t }, TYPE_LABELS[t] || t),
          ),
        ),
      ),
    ),
  );

  const batchBar = visibleItems.length > 0
    ? h(
        'div',
        { className: 'lib-batch-bar' },
        h(
          'label',
          { className: 'lib-check-all' },
          h('input', {
            type: 'checkbox',
            checked: allChecked,
            onChange: (e) => {
              if (e.target.checked) {
                visibleItems.forEach((it) => wrongState.selectedIds.add(it.id));
              } else {
                wrongState.selectedIds.clear();
              }
              rerender();
            },
          }),
          h('span', null, selectedCount > 0 ? `已选 ${selectedCount} 题` : '全选本页错题'),
        ),
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-secondary btn-sm',
            disabled: selectedCount === 0,
            onClick: async () => {
              const ids = Array.from(wrongState.selectedIds);
              try {
                const res = await ctx.api.batchResolveWrong(ids);
                const count = Number(res?.resolvedCount ?? ids.length);
                ctx.toast(`已将 ${count} 道错题标为已掌握`, 'success');
                wrongState.selectedIds.clear();
                await fetchWrong(ctx, root);
                if (typeof ctx.refreshSummary === 'function') ctx.refreshSummary();
              } catch (err) {
                if (err.status !== 401) ctx.toast(err.message || '批量操作失败', 'error');
              }
            },
          },
          icon('checkCircle', { size: 14 }),
          selectedCount > 0 ? `批量标为已掌握 (${selectedCount})` : '批量标为已掌握',
        ),
      )
    : null;

  const listWrap = h('div', { className: 'lib-list' });

  if (wrongState.loading && wrongState.items.length === 0) {
    listWrap.appendChild(
      h('div', { className: 'empty-card' }, h('div', { className: 'boot-spinner', 'aria-hidden': 'true' })),
    );
  } else if (wrongState.error) {
    listWrap.appendChild(
      h(
        'div',
        { className: 'empty-card' },
        h('div', { className: 'empty-title' }, wrongState.error),
        h('button', { type: 'button', className: 'btn btn-primary btn-sm', onClick: () => fetchWrong(ctx, root) }, '重试'),
      ),
    );
  } else if (visibleItems.length === 0) {
    listWrap.appendChild(
      h(
        'div',
        { className: 'empty-card' },
        icon('checkCircle', { size: 30, className: 'empty-icon is-success' }),
        h('div', { className: 'empty-title' }, wrongState.reason || wrongState.type || wrongState.q.trim() ? '当前筛选下没有错题' : '错题本已清空'),
        h('div', { className: 'empty-sub' }, '继续保持好状态，刷题时答错会自动收录于此'),
      ),
    );
  } else {
    const keyword = wrongState.q.trim();
    for (const item of visibleItems) {
      const expanded = wrongState.expandedIds.has(item.id);
      const checked = wrongState.selectedIds.has(item.id);
      const noteStoreShim = {
        noteDrafts: browseState.noteDrafts,
        savingNoteIds: browseState.savingNoteIds,
      };

      const reasonRow = h(
        'div',
        { className: 'lib-reason-row', role: 'group', 'aria-label': '标记错因' },
        h('span', { className: 'lib-reason-label' }, '错因：'),
        ...MISTAKE_REASONS.map((mr) => {
          const active = item.mistakeReason === mr.id;
          return h(
            'button',
            {
              type: 'button',
              className: `reason-pill${active ? ' is-active' : ''}`,
              'aria-pressed': String(active),
              onClick: async () => {
                const next = active ? null : mr.id;
                try {
                  const res = await ctx.api.setMistakeReason(item.id, next);
                  item.mistakeReason = res && 'mistakeReason' in res ? res.mistakeReason : next;
                  ctx.toast(next ? `已标记为「${mr.label}」` : '已清除错因标记', 'success');
                  if (wrongState.reason && wrongState.reason !== (item.mistakeReason || 'UNMARKED')) {
                    fetchWrong(ctx, root);
                  } else {
                    rerender();
                  }
                } catch (err) {
                  if (err.status !== 401) ctx.toast(err.message || '保存错因失败', 'error');
                }
              },
            },
            mr.label,
          );
        }),
      );

      listWrap.appendChild(
        h(
          'article',
          { className: `lib-item-card is-wrong-card${expanded ? ' is-expanded' : ''}${checked ? ' is-selected' : ''}` },
          h(
            'div',
            { className: 'lib-item-meta' },
            h(
              'div',
              { className: 'lib-meta-left' },
              h('input', {
                type: 'checkbox',
                className: 'lib-item-checkbox',
                checked,
                'aria-label': `选择第 ${item.sourceNumber || item.id} 题`,
                onChange: (e) => {
                  if (e.target.checked) wrongState.selectedIds.add(item.id);
                  else wrongState.selectedIds.delete(item.id);
                  rerender();
                },
              }),
              h('span', { className: 'lib-badge is-wrong' }, `错 ${item.wrongCount || 1} 次`),
              wrongState.scope === 'all' && item.bankName
                ? h('span', { className: 'lib-badge is-bank' }, item.bankName)
                : null,
              renderTypeBadge(item),
              item.chapterName ? h('span', { className: 'lib-chapter-text' }, item.chapterName) : null,
              renderRecentDots(item.recentHistory),
            ),
            item.lastWrongAt
              ? h('span', { className: 'lib-time-text' }, formatShortTime(item.lastWrongAt))
              : null,
          ),
          h(
            'button',
            {
              type: 'button',
              className: 'lib-stem-btn',
              onClick: () => {
                if (expanded) wrongState.expandedIds.delete(item.id);
                else wrongState.expandedIds.add(item.id);
                rerender();
              },
            },
            h('div', { className: 'lib-stem-text' }, safeRenderHighlighted(item.stem, item.highlights, keyword)),
          ),
          reasonRow,
          h(
            'div',
            { className: 'lib-item-actions' },
            h(
              'button',
              {
                type: 'button',
                className: 'btn btn-ghost btn-sm',
                onClick: () => {
                  if (expanded) wrongState.expandedIds.delete(item.id);
                  else wrongState.expandedIds.add(item.id);
                  rerender();
                },
              },
              icon('chevronDown', { size: 14, className: expanded ? 'is-rotated' : '' }),
              expanded ? '收起解析' : '展开原题与解析',
            ),
            h(
              'div',
              { className: 'lib-item-actions-right' },
              h(
                'button',
                {
                  type: 'button',
                  className: 'btn btn-ghost btn-sm',
                  onClick: async () => {
                    try {
                      await ctx.api.resolveWrong(item.id);
                      wrongState.items = wrongState.items.filter((x) => x.id !== item.id);
                      wrongState.matchedIds = wrongState.matchedIds.filter((id) => id !== item.id);
                      wrongState.total = Math.max(0, wrongState.total - 1);
                      wrongState.selectedIds.delete(item.id);
                      ctx.toast('已移出错题本', 'success');
                      rerender();
                      if (typeof ctx.refreshSummary === 'function') ctx.refreshSummary();
                    } catch (err) {
                      if (err.status !== 401) ctx.toast(err.message || '移出失败', 'error');
                    }
                  },
                },
                icon('check', { size: 14 }),
                '标为已掌握',
              ),
              h(
                'button',
                {
                  type: 'button',
                  className: 'btn btn-secondary btn-sm',
                  onClick: () => startSessionFromIds(ctx, visibleMatchedIds, {
                    focusId: item.id,
                    bankId: item.bankId,
                    mode: 'WRONG',
                    label: '错题重练',
                  }),
                },
                icon('play', { size: 13, filled: true }),
                '重练',
              ),
            ),
          ),
          expanded ? renderDetailBody(item, keyword, noteStoreShim, ctx, rerender) : null,
        ),
      );
    }
  }

  patchRoot(root, h('div', { className: 'lib-page' }, header, toolbar, batchBar, listWrap));

  if (restoreSearchFocus) {
    const nextInput = document.getElementById('wrong-search-input');
    if (nextInput) {
      nextInput.focus();
      if (selStart !== null && selEnd !== null) {
        try {
          nextInput.setSelectionRange(selStart, selEnd);
        } catch {
          // ignore
        }
      }
    }
  }
}

export function renderWrongBook(root, ctx) {
  if (ctx.state.activeBankId === null && wrongState.scope === 'current') {
    wrongState.scope = 'all';
  }
  if (wrongState.lastBankId !== ctx.state.activeBankId && wrongState.scope === 'current') {
    wrongState.lastBankId = ctx.state.activeBankId;
    wrongState.selectedIds.clear();
  }
  const key = getWrongKey(ctx.state);
  if (wrongState.loadedKey !== key && !wrongState.loading) {
    fetchWrong(ctx, root);
  } else {
    paintWrongBook(root, ctx);
  }
}

/* ──────────────────────────────────────────────────────────────
 * 3. 收藏与笔记 (`#/collections`)
 * ────────────────────────────────────────────────────────────── */

function getCollectionsKey(state) {
  const bankId = collectionsState.scope === 'current' ? (state.activeBankId ?? '') : 'all';
  return [collectionsState.tab, bankId, collectionsState.q.trim(), collectionsState.page].join('|');
}

async function fetchCollections(ctx, root) {
  const seq = ++collectionsState.reqSeq;
  collectionsState.loading = true;
  collectionsState.error = '';
  collectionsState.loadedKey = getCollectionsKey(ctx.state);
  paintCollections(root, ctx);

  try {
    const params = {
      tab: collectionsState.tab,
      page: collectionsState.page,
      pageSize: collectionsState.pageSize,
    };
    if (collectionsState.scope === 'current' && ctx.state.activeBankId !== null) {
      params.bankId = ctx.state.activeBankId;
    }
    if (collectionsState.q.trim()) params.q = collectionsState.q.trim();

    const res = await ctx.api.getCollections(params);
    if (seq !== collectionsState.reqSeq) return;
    collectionsState.items = Array.isArray(res?.items) ? res.items : [];
    collectionsState.total = Number(res?.total) || 0;
    collectionsState.matchedIds = Array.isArray(res?.matchedIds)
      ? res.matchedIds
      : collectionsState.items.map((it) => it.id);
    const validIds = new Set(collectionsState.items.map((it) => it.id));
    for (const id of Array.from(collectionsState.selectedMasteredIds)) {
      if (!validIds.has(id)) collectionsState.selectedMasteredIds.delete(id);
    }
  } catch (err) {
    if (seq !== collectionsState.reqSeq) return;
    if (err.status !== 401) {
      collectionsState.error = err.message || '加载失败';
    }
  } finally {
    if (seq === collectionsState.reqSeq) {
      collectionsState.loading = false;
      if (collectionsState.pendingRefresh && ctx.state.route === 'collections') {
        collectionsState.pendingRefresh = false;
        fetchCollections(ctx, root);
        return;
      }
      if (ctx.state.route === 'collections') {
        paintCollections(root, ctx);
      }
    }
  }
}

function paintCollections(root, ctx) {
  const activeEl = document.activeElement;
  const restoreSearchFocus = activeEl && activeEl.id === 'col-search-input';
  const selStart = restoreSearchFocus ? activeEl.selectionStart : null;
  const selEnd = restoreSearchFocus ? activeEl.selectionEnd : null;

  const { state } = ctx;
  const hasBank = state.activeBankId !== null;
  const tab = collectionsState.tab;
  const rerender = () => paintCollections(root, ctx);

  const headerAction = tab === 'favorite'
    ? h(
        'button',
        {
          type: 'button',
          className: 'btn btn-primary btn-sm',
          disabled: collectionsState.matchedIds.length === 0,
          onClick: () => startSessionFromIds(ctx, collectionsState.matchedIds, {
            mode: 'FAVORITE',
            practiceMode: 'answer',
            label: '收藏重练',
          }),
        },
        icon('play', { size: 14, filled: true }),
        '一键开练收藏',
      )
    : null;

  const header = h(
    'header',
    { className: 'lib-page-header' },
    h(
      'div',
      { className: 'lib-header-title-wrap' },
      h('h1', { className: 'lib-page-title' }, '收藏与笔记'),
      h('span', { className: 'lib-count-badge' }, `${collectionsState.total} 条`),
    ),
    h('div', { className: 'lib-header-actions' }, headerAction),
  );

  const tabsBar = h(
    'div',
    { className: 'lib-tabs', role: 'tablist', 'aria-label': '收藏与笔记分类' },
    ...COLLECTION_TABS.map((t) =>
      h(
        'button',
        {
          type: 'button',
          role: 'tab',
          className: `lib-tab-btn${tab === t.id ? ' is-active' : ''}`,
          'aria-selected': String(tab === t.id),
          onClick: () => {
            if (collectionsState.tab === t.id) return;
            collectionsState.tab = t.id;
            collectionsState.page = 1;
            collectionsState.selectedMasteredIds.clear();
            fetchCollections(ctx, root);
          },
        },
        icon(t.ic, { size: 15 }),
        t.label,
      ),
    ),
  );

  const searchInput = h('input', {
    id: 'col-search-input',
    type: 'search',
    className: 'lib-search-input',
    placeholder: tab === 'note' ? '搜索笔记内容或题干关键词…' : '搜索题干或知识点…',
    value: collectionsState.q,
    'aria-label': '搜索',
    onInput: (e) => {
      collectionsState.q = e.target.value;
      collectionsState.page = 1;
      if (collectionsState.debounceTimer) window.clearTimeout(collectionsState.debounceTimer);
      collectionsState.debounceTimer = window.setTimeout(() => {
        fetchCollections(ctx, root);
      }, SEARCH_DEBOUNCE_MS);
    },
  });

  const toolbar = h(
    'section',
    { className: 'lib-toolbar-card' },
    h(
      'div',
      { className: 'lib-search-row' },
      renderScopeToggle(collectionsState.scope, hasBank, (nextScope) => {
        if (collectionsState.scope === nextScope) return;
        collectionsState.scope = nextScope;
        collectionsState.page = 1;
        collectionsState.selectedMasteredIds.clear();
        fetchCollections(ctx, root);
      }),
      h(
        'div',
        { className: 'lib-search-box' },
        icon('search', { size: 16, className: 'lib-search-icon' }),
        searchInput,
      ),
    ),
  );

  const masteredCount = collectionsState.selectedMasteredIds.size;
  const masteredAll = collectionsState.items.length > 0 && masteredCount === collectionsState.items.length;

  const batchBar = tab === 'mastered' && collectionsState.items.length > 0
    ? h(
        'div',
        { className: 'lib-batch-bar' },
        h(
          'label',
          { className: 'lib-check-all' },
          h('input', {
            type: 'checkbox',
            checked: masteredAll,
            onChange: (e) => {
              if (e.target.checked) {
                collectionsState.items.forEach((it) => collectionsState.selectedMasteredIds.add(it.id));
              } else {
                collectionsState.selectedMasteredIds.clear();
              }
              rerender();
            },
          }),
          h('span', null, masteredCount > 0 ? `已选 ${masteredCount} 题` : '全选已斩题'),
        ),
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-secondary btn-sm',
            disabled: masteredCount === 0,
            onClick: async () => {
              const ids = Array.from(collectionsState.selectedMasteredIds);
              try {
                const res = await ctx.api.batchRestoreMastered(ids);
                const count = Number(res?.restoredCount ?? ids.length);
                ctx.toast(`已恢复 ${count} 道已斩题`, 'success');
                collectionsState.selectedMasteredIds.clear();
                fetchCollections(ctx, root);
              } catch (err) {
                if (err.status !== 401) ctx.toast(err.message || '批量恢复失败', 'error');
              }
            },
          },
          icon('refresh', { size: 14 }),
          masteredCount > 0 ? `批量一键恢复 (${masteredCount})` : '批量一键恢复',
        ),
      )
    : null;

  const listWrap = h('div', { className: 'lib-list' });

  if (collectionsState.loading && collectionsState.items.length === 0) {
    listWrap.appendChild(
      h('div', { className: 'empty-card' }, h('div', { className: 'boot-spinner', 'aria-hidden': 'true' })),
    );
  } else if (collectionsState.error) {
    listWrap.appendChild(
      h(
        'div',
        { className: 'empty-card' },
        h('div', { className: 'empty-title' }, collectionsState.error),
        h('button', { type: 'button', className: 'btn btn-primary btn-sm', onClick: () => fetchCollections(ctx, root) }, '重试'),
      ),
    );
  } else if (collectionsState.items.length === 0) {
    const emptyTitles = {
      favorite: '还没有收藏题目',
      note: '还没有记录笔记',
      mastered: '还没有已斩题目',
    };
    listWrap.appendChild(
      h(
        'div',
        { className: 'empty-card' },
        icon(tab === 'favorite' ? 'star' : tab === 'note' ? 'note' : 'scissors', { size: 28, className: 'empty-icon' }),
        h('div', { className: 'empty-title' }, collectionsState.q.trim() ? '未找到匹配内容' : emptyTitles[tab]),
      ),
    );
  } else {
    const keyword = collectionsState.q.trim();
    for (const item of collectionsState.items) {
      const expanded = collectionsState.expandedIds.has(item.id);
      const checked = collectionsState.selectedMasteredIds.has(item.id);

      const topActions = tab === 'favorite'
        ? h(
            'button',
            {
              type: 'button',
              className: 'btn btn-ghost btn-sm lib-fav-remove-btn',
              onClick: async () => {
                try {
                  if (typeof ctx.api.setFavorite === 'function') {
                    await ctx.api.setFavorite(item.id, false);
                  } else {
                    await ctx.api.toggleFavorite(item.id);
                  }
                  collectionsState.items = collectionsState.items.filter((x) => x.id !== item.id);
                  collectionsState.matchedIds = collectionsState.matchedIds.filter((id) => id !== item.id);
                  collectionsState.total = Math.max(0, collectionsState.total - 1);
                  ctx.toast('已取消收藏', 'success');
                  rerender();
                } catch (err) {
                  if (err.status !== 401) ctx.toast(err.message || '取消收藏失败', 'error');
                }
              },
            },
            icon('star', { size: 14, filled: true }),
            '取消收藏',
          )
        : tab === 'mastered'
          ? h(
              'button',
              {
                type: 'button',
                className: 'btn btn-secondary btn-sm',
                onClick: async () => {
                  try {
                    await ctx.api.setMastered(item.id, false);
                    collectionsState.items = collectionsState.items.filter((x) => x.id !== item.id);
                    collectionsState.matchedIds = collectionsState.matchedIds.filter((id) => id !== item.id);
                    collectionsState.total = Math.max(0, collectionsState.total - 1);
                    collectionsState.selectedMasteredIds.delete(item.id);
                    ctx.toast('已恢复该题', 'success');
                    rerender();
                  } catch (err) {
                    if (err.status !== 401) ctx.toast(err.message || '恢复失败', 'error');
                  }
                },
              },
              icon('refresh', { size: 14 }),
              '恢复',
            )
          : null;

      const inlineNoteForNoteTab = tab === 'note' && !expanded
        ? renderInlineNoteEditor(item, collectionsState, ctx, rerender, (nextContent) => {
            if (!nextContent.trim()) {
              collectionsState.items = collectionsState.items.filter((x) => x.id !== item.id);
              collectionsState.total = Math.max(0, collectionsState.total - 1);
            }
          })
        : null;

      listWrap.appendChild(
        h(
          'article',
          { className: `lib-item-card${expanded ? ' is-expanded' : ''}${checked ? ' is-selected' : ''}` },
          h(
            'div',
            { className: 'lib-item-meta' },
            h(
              'div',
              { className: 'lib-meta-left' },
              tab === 'mastered'
                ? h('input', {
                    type: 'checkbox',
                    className: 'lib-item-checkbox',
                    checked,
                    'aria-label': `选择已斩题 ${item.id}`,
                    onChange: (e) => {
                      if (e.target.checked) collectionsState.selectedMasteredIds.add(item.id);
                      else collectionsState.selectedMasteredIds.delete(item.id);
                      rerender();
                    },
                  })
                : null,
              item.sourceNumber !== undefined && item.sourceNumber !== null && item.sourceNumber !== ''
                ? h('span', { className: 'lib-num' }, `#${item.sourceNumber}`)
                : null,
              collectionsState.scope === 'all' && item.bankName
                ? h('span', { className: 'lib-badge is-bank' }, item.bankName)
                : null,
              renderTypeBadge(item),
              item.chapterName ? h('span', { className: 'lib-chapter-text' }, item.chapterName) : null,
            ),
            topActions,
          ),
          h(
            'button',
            {
              type: 'button',
              className: 'lib-stem-btn',
              onClick: () => {
                if (expanded) collectionsState.expandedIds.delete(item.id);
                else collectionsState.expandedIds.add(item.id);
                rerender();
              },
            },
            h('div', { className: 'lib-stem-text' }, safeRenderHighlighted(item.stem, item.highlights, keyword)),
          ),
          inlineNoteForNoteTab,
          h(
            'div',
            { className: 'lib-item-actions' },
            h(
              'button',
              {
                type: 'button',
                className: 'btn btn-ghost btn-sm',
                onClick: () => {
                  if (expanded) collectionsState.expandedIds.delete(item.id);
                  else collectionsState.expandedIds.add(item.id);
                  rerender();
                },
              },
              icon('chevronDown', { size: 14, className: expanded ? 'is-rotated' : '' }),
              expanded ? '收起原题' : '展开答案与解析',
            ),
            h(
              'button',
              {
                type: 'button',
                className: 'btn btn-secondary btn-sm',
                onClick: () => startSessionFromIds(ctx, collectionsState.matchedIds, {
                  focusId: item.id,
                  bankId: item.bankId,
                  mode: tab === 'favorite' ? 'FAVORITE' : 'TOPIC',
                  label: tab === 'favorite' ? '收藏练习' : '列表练习',
                }),
              },
              icon('play', { size: 13, filled: true }),
              '从此题开始刷',
            ),
          ),
          expanded
            ? renderDetailBody(item, keyword, collectionsState, ctx, rerender, (nextContent) => {
                if (tab === 'note' && !nextContent.trim()) {
                  collectionsState.items = collectionsState.items.filter((x) => x.id !== item.id);
                  collectionsState.total = Math.max(0, collectionsState.total - 1);
                }
              })
            : null,
        ),
      );
    }
  }

  patchRoot(
    root,
    h(
      'div',
      { className: 'lib-page' },
      header,
      tabsBar,
      toolbar,
      batchBar,
      listWrap,
      renderPagination(collectionsState.page, collectionsState.pageSize, collectionsState.total, (p) => {
        collectionsState.page = p;
        fetchCollections(ctx, root);
        window.scrollTo({ top: 0, behavior: 'smooth' });
      }),
    ),
  );

  if (restoreSearchFocus) {
    const nextInput = document.getElementById('col-search-input');
    if (nextInput) {
      nextInput.focus();
      if (selStart !== null && selEnd !== null) {
        try {
          nextInput.setSelectionRange(selStart, selEnd);
        } catch {
          // ignore
        }
      }
    }
  }
}

export function renderCollections(root, ctx) {
  if (ctx.state.activeBankId === null && collectionsState.scope === 'current') {
    collectionsState.scope = 'all';
  }
  if (collectionsState.lastBankId !== ctx.state.activeBankId && collectionsState.scope === 'current') {
    collectionsState.lastBankId = ctx.state.activeBankId;
    collectionsState.page = 1;
    collectionsState.selectedMasteredIds.clear();
  }
  const key = getCollectionsKey(ctx.state);
  if (collectionsState.loadedKey !== key && !collectionsState.loading) {
    fetchCollections(ctx, root);
  } else {
    paintCollections(root, ctx);
  }
}

function clearLibrarySubState(target, kind) {
  target.reqSeq += 1;
  target.loading = false;
  target.pendingRefresh = false;
  target.error = '';
  target.loadedKey = '';
  target.items = [];
  target.total = 0;
  target.matchedIds = [];
  target.expandedIds.clear();
  if (kind === 'browse') {
    target.noteDrafts.clear();
    target.savingNoteIds.clear();
  } else if (kind === 'wrong') {
    target.selectedIds.clear();
  } else if (kind === 'collections') {
    target.selectedMasteredIds.clear();
    target.noteDrafts.clear();
    target.savingNoteIds.clear();
  }
}

/**
 * Invalidate cached library query keys without discarding currently rendered items,
 * expanded cards, drafts, or selections (used by SSE live sync refresh).
 * @param {'bank' | 'wrong' | 'collections' | null} [route]
 */
export function invalidateLibraryCache(route = null) {
  const targets = [];
  if (!route || route === 'bank') targets.push(browseState);
  if (!route || route === 'wrong') targets.push(wrongState);
  if (!route || route === 'collections') targets.push(collectionsState);
  for (const target of targets) {
    target.loadedKey = '';
    if (target.loading) {
      target.pendingRefresh = true;
    }
  }
}

/**
 * Return whether the given library route is scoped to the currently active bank.
 * @param {string} route
 * @returns {boolean}
 */
export function isLibraryRouteBankScoped(route) {
  if (route === 'bank') return browseState.scope === 'current';
  if (route === 'wrong') return wrongState.scope === 'current';
  if (route === 'collections') return collectionsState.scope === 'current';
  return false;
}

/**
 * Clear cached items/selections only for library tabs currently scoped to the active bank.
 */
export function resetLibraryCacheForBankChange() {
  if (browseState.scope === 'current') clearLibrarySubState(browseState, 'browse');
  if (wrongState.scope === 'current') clearLibrarySubState(wrongState, 'wrong');
  if (collectionsState.scope === 'current') clearLibrarySubState(collectionsState, 'collections');
}

/**
 * Reset cached library queries (e.g. on logout or explicit full refresh).
 */
export function resetLibraryCache() {
  clearLibrarySubState(browseState, 'browse');
  clearLibrarySubState(wrongState, 'wrong');
  clearLibrarySubState(collectionsState, 'collections');
}
