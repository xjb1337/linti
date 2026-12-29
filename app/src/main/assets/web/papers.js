/**
 * Phase 2: Past Papers Entry View (`#/papers`).
 * Lists past exam papers grouped by year or bank, with direct entry to
 * practice, recite, or timed mock exam.
 *
 * Strictly ZERO innerHTML / outerHTML / eval.
 */

import { clearChildren, h, icon } from './state.js';
import { patchRoot } from './dom-patch.js';

const SOURCE_LABELS = {
  OFFICIAL: '官方发布',
  RECALLED: '考生回忆',
  UNVERIFIED: '未核实',
};

/**
 * Sort papers deterministically: year DESC, title/name ASC, id ASC.
 * @param {Array<Record<string, any>>} papers
 */
export function sortPapers(papers) {
  const list = Array.isArray(papers) ? papers.slice() : [];
  return list.sort((a, b) => {
    const yearDiff = (Number(b?.year) || 0) - (Number(a?.year) || 0);
    if (yearDiff !== 0) return yearDiff;
    const titleA = String(a?.title ?? a?.name ?? '');
    const titleB = String(b?.title ?? b?.name ?? '');
    const titleDiff = titleA.localeCompare(titleB, 'zh-CN');
    if (titleDiff !== 0) return titleDiff;
    return (Number(a?.id) || 0) - (Number(b?.id) || 0);
  });
}

/**
 * Filter papers by bankId ('all' / null / undefined / '' returns all).
 * @param {Array<Record<string, any>>} papers
 * @param {number | string | null | undefined} bankId
 */
export function filterPapersByBank(papers, bankId) {
  const list = Array.isArray(papers) ? papers : [];
  if (bankId === null || bankId === undefined || bankId === '' || bankId === 'all') {
    return list;
  }
  return list.filter((p) => String(p?.bankId) === String(bankId));
}

/**
 * Filter papers by keyword query against title/name/bankName/year/sourceNote.
 * @param {Array<Record<string, any>>} papers
 * @param {string} query
 */
export function filterPapersByQuery(papers, query) {
  const list = Array.isArray(papers) ? papers : [];
  const q = String(query || '').trim().toLowerCase();
  if (!q) return list;
  return list.filter((p) => {
    const haystack = [
      p?.title,
      p?.name,
      p?.bankName,
      p?.year,
      p?.sourceLabel || SOURCE_LABELS[p?.source] || '',
      p?.sourceNote,
    ].filter(Boolean).join(' ').toLowerCase();
    return haystack.includes(q);
  });
}

/**
 * Group & sort past papers either by year (DESC) or by bank (name ASC).
 * @param {Array<Record<string, any>>} papers
 * @param {'year' | 'bank'} [groupBy]
 * @returns {Array<{ key: string, label: string, year?: number, bankId?: any, count: number, papers: Array<Record<string, any>> }>}
 */
export function groupPapers(papers, groupBy = 'year') {
  const sorted = sortPapers(papers);
  if (sorted.length === 0) return [];

  if (groupBy === 'bank') {
    const map = new Map();
    for (const paper of sorted) {
      const bankKey = String(paper?.bankId ?? 'unknown');
      if (!map.has(bankKey)) {
        map.set(bankKey, {
          key: `bank:${bankKey}`,
          bankId: paper?.bankId ?? null,
          label: String(paper?.bankName || '未命名题库'),
          papers: [],
        });
      }
      map.get(bankKey).papers.push(paper);
    }
    return Array.from(map.values())
      .sort((a, b) => {
        const diff = a.label.localeCompare(b.label, 'zh-CN');
        if (diff !== 0) return diff;
        return String(a.bankId ?? '').localeCompare(String(b.bankId ?? ''));
      })
      .map((g) => ({
        ...g,
        count: g.papers.length,
        papers: sortPapers(g.papers),
      }));
  }

  // Default: group by year DESC
  const map = new Map();
  for (const paper of sorted) {
    const yearNum = Number(paper?.year) || 0;
    const key = String(yearNum);
    if (!map.has(key)) {
      map.set(key, {
        key: `year:${key}`,
        year: yearNum,
        label: yearNum > 0 ? `${yearNum} 年` : '未标年份',
        papers: [],
      });
    }
    map.get(key).papers.push(paper);
  }
  return Array.from(map.values())
    .sort((a, b) => b.year - a.year)
    .map((g) => ({
      ...g,
      count: g.papers.length,
      papers: sortPapers(g.papers),
    }));
}

/* ── View State ───────────────────────────────────────────────── */

const papersState = {
  scope: 'all', // 'bank' | 'all'
  groupBy: 'year', // 'year' | 'bank'
  query: '',
  papers: [],
  loading: false,
  error: '',
  loaded: false,
  loadedKey: null,
};

let activeRoot = null;
let activeCtx = null;
let reqSeq = 0;

export function resetPapersViewCache({ clearData = false } = {}) {
  if (clearData) {
    reqSeq += 1;
    papersState.query = '';
    papersState.papers = [];
    papersState.loading = false;
    papersState.error = '';
    papersState.loaded = false;
    papersState.loadedKey = null;
    activeRoot = null;
    activeCtx = null;
    return;
  }
  papersState.loaded = false;
  papersState.loadedKey = null;
}

function getScopeBankId(ctx) {
  if (papersState.scope === 'all') return null;
  const id = ctx?.state?.activeBankId;
  return id !== null && id !== undefined && id !== '' ? id : null;
}

function getScopeKey(bankId) {
  return bankId === null ? '__all__' : String(bankId);
}

async function loadPapers(ctx, { force = false } = {}) {
  const bankId = getScopeBankId(ctx);
  const key = getScopeKey(bankId);
  if (!force && papersState.loading && papersState.loadedKey === key) return;

  const mySeq = ++reqSeq;
  papersState.loading = true;
  papersState.error = '';
  papersState.loadedKey = key;
  paintPapers(ctx);

  try {
    const res = await ctx.api.getPapers(bankId);
    if (mySeq !== reqSeq) return;
    papersState.papers = Array.isArray(res?.papers) ? res.papers : [];
    papersState.loading = false;
    papersState.loaded = true;
    papersState.error = '';
  } catch (err) {
    if (mySeq !== reqSeq) return;
    papersState.loading = false;
    papersState.loaded = true;
    papersState.error = err?.message || '加载真题套卷失败';
    if (err?.status !== 401) {
      ctx.toast?.(papersState.error, 'error');
    }
  }
  paintPapers(ctx);
}

function paintPapers(ctx) {
  if (!activeRoot) return;
  const useCtx = ctx || activeCtx;
  if (!useCtx) return;
  patchRoot(activeRoot, buildPapersPage(useCtx));
}

function renderPaperCard(paper, ctx, showBankName) {
  const count = Number(paper?.questionCount) || 0;
  const disabled = count <= 0;
  const sourceKey = String(paper?.source || 'UNVERIFIED').toUpperCase();
  const sourceLabel = paper?.sourceLabel || SOURCE_LABELS[sourceKey] || '未核实';
  const title = String(paper?.title ?? paper?.name ?? '未命名套卷');

  return h(
    'article',
    { className: `paper-card${disabled ? ' is-empty' : ''}` },
    h(
      'div',
      { className: 'paper-card-top' },
      h(
        'div',
        { className: 'paper-card-badges' },
        paper?.year ? h('span', { className: 'paper-badge is-year' }, `${paper.year}`) : null,
        h('span', { className: `paper-badge is-source is-${sourceKey.toLowerCase()}` }, sourceLabel),
        showBankName && paper?.bankName
          ? h('span', { className: 'paper-badge is-bank' }, String(paper.bankName))
          : null,
      ),
      h('span', { className: 'paper-count-pill' }, `${count} 题`),
    ),
    h('h3', { className: 'paper-card-title' }, title),
    paper?.sourceNote
      ? h('p', { className: 'paper-card-note' }, String(paper.sourceNote))
      : null,
    h(
      'div',
      { className: 'paper-card-actions' },
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-primary btn-sm',
          disabled,
          title: disabled ? '该套卷暂无题目' : '按原卷顺序开始刷题',
          onClick: () => ctx.startPaperPractice?.(paper, 'answer'),
        },
        icon('play', { size: 14 }),
        '开始刷题',
      ),
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-secondary btn-sm',
          disabled,
          title: disabled ? '该套卷暂无题目' : '背题浏览本卷答案与解析',
          onClick: () => ctx.startPaperPractice?.(paper, 'recite'),
        },
        icon('eye', { size: 14 }),
        '背题',
      ),
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-ghost btn-sm',
          disabled,
          title: disabled ? '该套卷暂无题目' : '以本卷题目发起模拟考试',
          onClick: () => ctx.startPaperExam?.(paper),
        },
        icon('clipboardCheck', { size: 14 }),
        '模考',
      ),
    ),
  );
}

function buildPapersPage(ctx) {
  const filtered = filterPapersByQuery(papersState.papers, papersState.query);
  const groups = groupPapers(filtered, papersState.groupBy);

  const header = h(
    'header',
    { className: 'papers-header' },
    h(
      'div',
      { className: 'papers-header-left' },
      h('h1', { className: 'papers-title' }, '真题套卷'),
      h('span', { className: 'papers-count-badge' }, `共 ${filtered.length} 套`),
    ),
    h(
      'div',
      { className: 'papers-header-actions' },
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-secondary btn-sm',
          disabled: papersState.loading,
          onClick: () => loadPapers(ctx, { force: true }),
        },
        icon('refresh', { size: 15 }),
        '刷新',
      ),
    ),
  );

  const searchInput = h('input', {
    type: 'search',
    className: 'papers-search-input',
    placeholder: '搜索套卷名称、年份或题库…',
    value: papersState.query,
    onInput: (e) => {
      papersState.query = e.target.value || '';
      const listHost = activeRoot?.querySelector('.papers-groups-host');
      if (listHost) {
        clearChildren(listHost);
        appendGroupsContent(listHost, ctx);
        const badge = activeRoot?.querySelector('.papers-count-badge');
        if (badge) {
          badge.textContent = `共 ${filterPapersByQuery(papersState.papers, papersState.query).length} 套`;
        }
      }
    },
  });

  const toolbar = h(
    'div',
    { className: 'papers-toolbar' },
    h('div', { className: 'papers-search-wrap' }, icon('search', { size: 15 }), searchInput),
    h(
      'div',
      { className: 'papers-toolbar-controls' },
      h(
        'div',
        { className: 'scope-segmented', role: 'group', 'aria-label': '题库范围' },
        h(
          'button',
          {
            type: 'button',
            className: `scope-seg-btn${papersState.scope === 'all' ? ' is-active' : ''}`,
            onClick: () => {
              if (papersState.scope === 'all') return;
              papersState.scope = 'all';
              loadPapers(ctx, { force: true });
            },
          },
          '全部题库',
        ),
        h(
          'button',
          {
            type: 'button',
            className: `scope-seg-btn${papersState.scope === 'bank' ? ' is-active' : ''}`,
            onClick: () => {
              if (papersState.scope === 'bank') return;
              papersState.scope = 'bank';
              loadPapers(ctx, { force: true });
            },
          },
          '当前题库',
        ),
      ),
      h(
        'div',
        { className: 'scope-segmented', role: 'group', 'aria-label': '分组方式' },
        h(
          'button',
          {
            type: 'button',
            className: `scope-seg-btn${papersState.groupBy === 'year' ? ' is-active' : ''}`,
            onClick: () => {
              papersState.groupBy = 'year';
              paintPapers(ctx);
            },
          },
          '按年份',
        ),
        h(
          'button',
          {
            type: 'button',
            className: `scope-seg-btn${papersState.groupBy === 'bank' ? ' is-active' : ''}`,
            onClick: () => {
              papersState.groupBy = 'bank';
              paintPapers(ctx);
            },
          },
          '按题库',
        ),
      ),
    ),
  );

  const host = h('div', { className: 'papers-groups-host' });
  if (papersState.loading && !papersState.loaded) {
    host.appendChild(h('div', { className: 'papers-state-card' }, '正在加载真题套卷…'));
  } else if (papersState.error && papersState.papers.length === 0) {
    host.appendChild(
      h(
        'div',
        { className: 'papers-state-card is-error' },
        icon('alert', { size: 28 }),
        h('h2', { className: 'papers-empty-title' }, '加载失败'),
        h('p', { className: 'papers-empty-sub' }, papersState.error),
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-primary btn-sm',
            onClick: () => loadPapers(ctx, { force: true }),
          },
          '重试',
        ),
      ),
    );
  } else {
    appendGroupsContent(host, ctx, groups);
  }

  return h('div', { className: 'papers-page' }, header, toolbar, host);
}

function appendGroupsContent(host, ctx, precomputedGroups = null) {
  const groups = precomputedGroups || groupPapers(filterPapersByQuery(papersState.papers, papersState.query), papersState.groupBy);
  if (groups.length === 0) {
    const hasQuery = Boolean(papersState.query.trim());
    host.appendChild(
      h(
        'div',
        { className: 'papers-empty-card' },
        h('div', { className: 'papers-empty-icon' }, icon('fileText', { size: 34 })),
        h('h2', { className: 'papers-empty-title' }, hasQuery ? '没有匹配的真题套卷' : '暂无真题套卷'),
        h(
          'p',
          { className: 'papers-empty-sub' },
          hasQuery
            ? '试试更换关键词，或清空筛选条件。'
            : '可在手机端题库详情中创建并编排真题套卷，刷新即可同步到网页端开练。',
        ),
        h(
          'div',
          { className: 'papers-empty-actions' },
          hasQuery
            ? h(
              'button',
              {
                type: 'button',
                className: 'btn btn-secondary btn-sm',
                onClick: () => {
                  papersState.query = '';
                  paintPapers(ctx);
                },
              },
              '清空搜索',
            )
            : papersState.scope === 'bank'
              ? h(
                'button',
                {
                  type: 'button',
                  className: 'btn btn-secondary btn-sm',
                  onClick: () => {
                    papersState.scope = 'all';
                    loadPapers(ctx, { force: true });
                  },
                },
                '查看全部题库',
              )
              : null,
          h(
            'button',
            {
              type: 'button',
              className: 'btn btn-primary btn-sm',
              onClick: () => ctx.navigate?.('bank'),
            },
            icon('search', { size: 15 }),
            '浏览题库',
          ),
        ),
      ),
    );
    return;
  }

  const showBankName = papersState.groupBy !== 'bank';
  for (const group of groups) {
    host.appendChild(
      h(
        'section',
        { className: 'papers-group' },
        h(
          'div',
          { className: 'papers-group-head' },
          h('h2', { className: 'papers-group-title' }, group.label),
          h('span', { className: 'papers-group-count' }, `${group.count} 套`),
        ),
        h(
          'div',
          { className: 'papers-grid' },
          ...group.papers.map((paper) => renderPaperCard(paper, ctx, showBankName)),
        ),
      ),
    );
  }
}

/**
 * Mount / render the Past Papers view into root container.
 * @param {HTMLElement} root
 * @param {any} ctx
 */
export function renderPapersView(root, ctx) {
  if (!root || !ctx) return;
  activeRoot = root;
  activeCtx = ctx;

  const targetBankId = getScopeBankId(ctx);
  const key = getScopeKey(targetBankId);
  if (!papersState.loaded || papersState.loadedKey !== key) {
    loadPapers(ctx, { force: true });
    return;
  }
  paintPapers(ctx);
}
