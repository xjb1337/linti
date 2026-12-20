/**
 * Question-type-grouped answer sheet (V2) with compact progress/accuracy strip,
 * 4-state status filters, star badges, and mastered markers.
 */

import { h, icon, clearChildren, TYPE_ORDER, TYPE_SHORT_LABELS } from './state.js';

const FILTERS = [
  { id: 'all', label: '全部' },
  { id: 'unanswered', label: '未做' },
  { id: 'wrong', label: '错题' },
  { id: 'favorite', label: '标星' },
];

export function computeSheetStats(questions) {
  let answered = 0;
  let correct = 0;
  let wrong = 0;
  let favorite = 0;
  let mastered = 0;

  for (const q of questions || []) {
    const st = q.state || {};
    if (st.isFavorite) favorite += 1;
    if (st.isMastered) mastered += 1;
    if (st.lastAttempt) {
      answered += 1;
      if (st.lastAttempt.isCorrect) {
        correct += 1;
      } else {
        wrong += 1;
      }
    } else if (st.isWrongPending) {
      wrong += 1;
    }
  }

  const total = (questions || []).length;
  const accuracy = answered > 0 ? Math.round((correct / answered) * 100) : null;
  const progress = total > 0 ? Math.round((answered / total) * 100) : 0;

  return { total, answered, correct, wrong, favorite, mastered, accuracy, progress };
}

function matchesFilter(question, filterId) {
  const st = question?.state || {};
  if (filterId === 'unanswered') return !st.lastAttempt;
  if (filterId === 'wrong') {
    return Boolean((st.lastAttempt && !st.lastAttempt.isCorrect) || st.isWrongPending);
  }
  if (filterId === 'favorite') return Boolean(st.isFavorite);
  return true;
}

/**
 * Render the answer sheet panel content into a container element.
 * @param {HTMLElement} container
 * @param {{
 *   questions: any[],
 *   currentIndex: number,
 *   filter: string,
 *   isDrawer?: boolean,
 *   showHeader?: boolean,
 *   onSelectIndex: (index: number) => void,
 *   onFilterChange: (filterId: string) => void,
 *   onClose?: () => void,
 * }} opts
 */
export function renderAnswerSheet(container, opts) {
  const {
    questions = [],
    currentIndex = 0,
    filter = 'all',
    isDrawer = false,
    showHeader = true,
    onSelectIndex,
    onFilterChange,
    onClose,
  } = opts || {};

  clearChildren(container);
  const stats = computeSheetStats(questions);

  const nodes = [];

  if (showHeader) {
    nodes.push(
      h(
        'div',
        { className: 'sheet-header' },
        h(
          'div',
          { className: 'sheet-title-wrap' },
          h('span', { className: 'sheet-title' }, '答题卡'),
          h('span', { className: 'sheet-count' }, `${stats.answered}/${stats.total}`),
        ),
        onClose
          ? h(
              'button',
              {
                type: 'button',
                className: 'icon-btn icon-btn--sm',
                'aria-label': isDrawer ? '关闭答题卡' : '折叠答题卡',
                title: isDrawer ? '关闭 (Esc)' : '折叠伴学栏 (G)',
                onClick: onClose,
              },
              icon(isDrawer ? 'close' : 'sidebar', { size: 17 }),
            )
          : null,
      ),
    );
  }

  // Compact Progress & Accuracy strip
  const summary = h(
    'div',
    { className: 'sheet-summary' },
    h(
      'div',
      { className: 'sheet-accuracy-bar' },
      h(
        'div',
        { className: 'sheet-accuracy-left' },
        h('span', { className: 'sheet-accuracy-label' }, '本轮进度'),
        h('strong', { className: 'sheet-accuracy-value' }, `${stats.answered}/${stats.total}`),
      ),
      h(
        'div',
        { className: 'sheet-accuracy-right' },
        h('span', { className: 'sheet-accuracy-label' }, '正确率'),
        h(
          'strong',
          {
            className: `sheet-accuracy-value${stats.accuracy === null ? '' : stats.accuracy >= 80 ? ' is-success' : stats.accuracy < 60 ? ' is-error' : ''}`,
          },
          stats.accuracy === null ? '—' : `${stats.accuracy}%`,
        ),
      ),
    ),
    h(
      'div',
      {
        className: 'progress-track',
        role: 'progressbar',
        'aria-valuenow': String(stats.progress),
        'aria-valuemin': '0',
        'aria-valuemax': '100',
      },
      h('div', { className: 'progress-fill', style: { width: `${stats.progress}%` } }),
    ),
    h(
      'div',
      { className: 'sheet-metrics-inline' },
      h('span', { className: 'sheet-stat-chip is-success' }, `对 ${stats.correct}`),
      h('span', { className: 'sheet-stat-chip is-error' }, `错 ${stats.wrong}`),
      h('span', { className: 'sheet-stat-chip is-fav' }, `星 ${stats.favorite}`),
      stats.mastered > 0
        ? h('span', { className: 'sheet-stat-chip is-master' }, `已斩 ${stats.mastered}`)
        : null,
    ),
  );
  nodes.push(summary);

  // 4-state filter chips
  const filterRow = h(
    'div',
    { className: 'sheet-filters', role: 'tablist', 'aria-label': '答题卡筛选' },
    ...FILTERS.map((f) => {
      const count = f.id === 'all'
        ? stats.total
        : questions.filter((q) => matchesFilter(q, f.id)).length;
      return h(
        'button',
        {
          type: 'button',
          role: 'tab',
          'aria-selected': String(filter === f.id),
          className: `sheet-filter-chip${filter === f.id ? ' is-active' : ''}`,
          onClick: () => onFilterChange?.(f.id),
        },
        f.label,
        f.id === 'all' ? null : h('span', { className: 'chip-count' }, count),
      );
    }),
  );
  nodes.push(filterRow);

  // Grouped grid
  const groupsWrap = h('div', { className: 'sheet-groups' });
  const grouped = new Map();

  questions.forEach((q, idx) => {
    if (!matchesFilter(q, filter)) return;
    const t = TYPE_ORDER.includes(q.type) ? q.type : 'SINGLE';
    if (!grouped.has(t)) grouped.set(t, []);
    grouped.get(t).push({ question: q, index: idx });
  });

  if (grouped.size === 0) {
    groupsWrap.appendChild(
      h('div', { className: 'sheet-empty' }, filter === 'all' ? '暂无题目' : '当前筛选下无题目'),
    );
  } else {
    for (const type of TYPE_ORDER) {
      const items = grouped.get(type);
      if (!items || items.length === 0) continue;

      const grid = h(
        'div',
        { className: 'sheet-grid' },
        ...items.map(({ question, index }) => {
          const st = question.state || {};
          const classes = ['sheet-cell'];
          if (index === currentIndex) classes.push('is-current');
          if (st.lastAttempt) {
            classes.push(st.lastAttempt.isCorrect ? 'is-correct' : 'is-wrong');
          }
          if (st.isFavorite) classes.push('is-favorite');
          if (st.isMastered) classes.push('is-mastered');

          const statusDesc = st.lastAttempt
            ? (st.lastAttempt.isCorrect ? '答对' : '答错')
            : '未作答';

          return h(
            'button',
            {
              type: 'button',
              className: classes.join(' '),
              'aria-label': `第 ${index + 1} 题，${TYPE_SHORT_LABELS[type] || ''}，${statusDesc}${st.isFavorite ? '，已标星' : ''}${st.isMastered ? '，已斩' : ''}`,
              'aria-current': index === currentIndex ? 'true' : null,
              onClick: () => onSelectIndex?.(index),
            },
            String(index + 1),
            st.isFavorite ? h('span', { className: 'sheet-dot-fav', 'aria-hidden': 'true' }) : null,
            st.isMastered ? h('span', { className: 'sheet-dot-master', 'aria-hidden': 'true' }) : null,
          );
        }),
      );

      groupsWrap.appendChild(
        h(
          'section',
          { className: 'sheet-group' },
          h(
            'div',
            { className: 'sheet-group-head' },
            h('span', { className: 'sheet-group-title' }, TYPE_SHORT_LABELS[type] || type),
            h('span', { className: 'sheet-group-count' }, `${items.length}`),
          ),
          grid,
        ),
      );
    }
  }
  nodes.push(groupsWrap);

  // Legend
  nodes.push(
    h(
      'div',
      { className: 'sheet-legend', 'aria-hidden': 'true' },
      h('span', { className: 'legend-item' }, h('i', { className: 'legend-swatch is-correct' }), '答对'),
      h('span', { className: 'legend-item' }, h('i', { className: 'legend-swatch is-wrong' }), '答错'),
      h('span', { className: 'legend-item' }, h('i', { className: 'legend-swatch is-fav' }), '标星'),
      h('span', { className: 'legend-item' }, h('i', { className: 'legend-swatch is-master' }), '已斩'),
    ),
  );

  container.append(...nodes.filter(Boolean));

  // Keep active cell scrolled into view gently when visible
  window.requestAnimationFrame(() => {
    if (!container.isConnected || container.offsetParent === null) return;
    const activeCell = container.querySelector('.sheet-cell.is-current');
    if (activeCell && typeof activeCell.scrollIntoView === 'function') {
      activeCell.scrollIntoView({ block: 'nearest', inline: 'nearest' });
    }
  });
}
