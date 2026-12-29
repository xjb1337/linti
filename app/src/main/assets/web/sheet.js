/**
 * Question-type-grouped answer sheet (V2) with compact progress/accuracy strip,
 * 4-state status filters, star badges, and mastered markers.
 */

import {
  h,
  icon,
  clearChildren,
  state,
  QUESTION_DISPLAY_TYPES,
  TYPE_SHORT_LABELS,
  getQuestionDisplayType,
  isQuestionFlagged as isIdFlagged,
} from './state.js';
import { patchChildren } from './dom-patch.js';

const LONG_GROUP_THRESHOLD = 60;

// Track last navigated question so collapsing the active group manually stays collapsed
// until the user actually switches to a different question.
let lastTrackedQuestions = null;
let lastTrackedIndex = -1;
let lastTrackedQuestionId = null;

function resolveDisplayType(question) {
  const t = getQuestionDisplayType(question);
  return QUESTION_DISPLAY_TYPES.includes(t) ? t : 'SINGLE';
}

function getCollapsedStore(opts) {
  if (opts?.collapsedGroups instanceof Set || opts?.collapsedGroups instanceof Map) {
    return opts.collapsedGroups;
  }
  if (state.sheetCollapsedGroups instanceof Set || state.sheetCollapsedGroups instanceof Map) {
    return state.sheetCollapsedGroups;
  }
  state.sheetCollapsedGroups = new Set();
  return state.sheetCollapsedGroups;
}

function isGroupCollapsed(store, type) {
  if (store instanceof Map) return Boolean(store.get(type));
  return store.has(type);
}

function setGroupCollapsed(store, type, collapsed) {
  if (store instanceof Map) {
    if (collapsed) store.set(type, true);
    else store.delete(type);
  } else {
    if (collapsed) store.add(type);
    else store.delete(type);
  }
}

const BASE_FILTERS = [
  { id: 'all', label: '全部' },
  { id: 'unanswered', label: '未做' },
  { id: 'wrong', label: '错题' },
  { id: 'favorite', label: '标星' },
];

const EXAM_FILTERS_SHOW_ANSWER = [
  { id: 'all', label: '全部' },
  { id: 'unanswered', label: '未答' },
  { id: 'flagged', label: '标疑' },
  { id: 'wrong', label: '答错' },
  { id: 'favorite', label: '标星' },
];

const EXAM_FILTERS_BLIND = [
  { id: 'all', label: '全部' },
  { id: 'unanswered', label: '未答' },
  { id: 'flagged', label: '标疑' },
  { id: 'favorite', label: '标星' },
];

function isQuestionFlagged(question, flaggedIds) {
  return Boolean(question) && isIdFlagged(question.id, flaggedIds);
}

export function computeSheetStats(questions, opts = {}) {
  const flaggedIds = opts?.flaggedIds || null;
  const isExam = Boolean(opts?.isExam);
  const showResult = !isExam || Boolean(opts?.showAnswerAfterAnswer);

  let answered = 0;
  let correct = 0;
  let wrong = 0;
  let favorite = 0;
  let mastered = 0;
  let flagged = 0;

  for (const q of questions || []) {
    const st = q.state || {};
    if (st.isFavorite) favorite += 1;
    if (st.isMastered) mastered += 1;
    if (isQuestionFlagged(q, flaggedIds)) flagged += 1;
    if (st.lastAttempt) {
      answered += 1;
      if (st.lastAttempt.isCorrect) {
        correct += 1;
      } else {
        wrong += 1;
      }
    } else if (!isExam && st.isWrongPending) {
      wrong += 1;
    }
  }

  const total = (questions || []).length;
  const unanswered = Math.max(0, total - answered);
  const accuracy = showResult && answered > 0 ? Math.round((correct / answered) * 100) : null;
  const progress = total > 0 ? Math.round((answered / total) * 100) : 0;

  return { total, answered, unanswered, correct, wrong, favorite, mastered, flagged, accuracy, progress };
}

function matchesFilter(question, filterId, opts = {}) {
  const st = question?.state || {};
  const isExam = Boolean(opts?.isExam);
  if (filterId === 'unanswered') return !st.lastAttempt;
  if (filterId === 'flagged') return isQuestionFlagged(question, opts?.flaggedIds);
  if (filterId === 'wrong') {
    if (isExam && !opts?.showAnswerAfterAnswer) return false;
    return Boolean((st.lastAttempt && !st.lastAttempt.isCorrect) || (!isExam && st.isWrongPending));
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
    isExam = false,
    showAnswerAfterAnswer = false,
    flaggedIds = null,
    examSubmitting = false,
    onSelectIndex,
    onFilterChange,
    onSubmitExam,
    onClose,
  } = opts || {};

  const showResult = !isExam || Boolean(showAnswerAfterAnswer);
  const filterOpts = { isExam, showAnswerAfterAnswer, flaggedIds };
  const filters = isExam
    ? (showResult ? EXAM_FILTERS_SHOW_ANSWER : EXAM_FILTERS_BLIND)
    : BASE_FILTERS;
  const effectiveFilter = filters.some((f) => f.id === filter) ? filter : 'all';

  const stats = computeSheetStats(questions, filterOpts);
  const collapsedStore = getCollapsedStore(opts);
  const currentQ = questions[currentIndex] || null;
  const currentQId = currentQ?.id ?? null;
  const questionChanged = questions !== lastTrackedQuestions
    || currentIndex !== lastTrackedIndex
    || currentQId !== lastTrackedQuestionId;

  let shouldSmoothScroll = false;
  if (questionChanged) {
    lastTrackedQuestions = questions;
    lastTrackedIndex = currentIndex;
    lastTrackedQuestionId = currentQId;
    if (currentQ) {
      const targetType = resolveDisplayType(currentQ);
      if (isGroupCollapsed(collapsedStore, targetType)) {
        setGroupCollapsed(collapsedStore, targetType, false);
      }
      shouldSmoothScroll = true;
    }
  }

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
        h('span', { className: 'sheet-accuracy-label' }, isExam ? '答题进度' : '本轮进度'),
        h('strong', { className: 'sheet-accuracy-value' }, `${stats.answered}/${stats.total}`),
      ),
      showResult
        ? h(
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
          )
        : h(
            'div',
            { className: 'sheet-accuracy-right' },
            h('span', { className: 'sheet-accuracy-label' }, '未答'),
            h(
              'strong',
              { className: `sheet-accuracy-value${stats.unanswered > 0 ? '' : ' is-success'}` },
              `${stats.unanswered} 题`,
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
      showResult
        ? h('span', { className: 'sheet-stat-chip is-success' }, `对 ${stats.correct}`)
        : h('span', { className: 'sheet-stat-chip' }, `已答 ${stats.answered}`),
      showResult
        ? h('span', { className: 'sheet-stat-chip is-error' }, `错 ${stats.wrong}`)
        : h('span', { className: 'sheet-stat-chip' }, `未答 ${stats.unanswered}`),
      isExam
        ? h('span', { className: 'sheet-stat-chip is-flag' }, `标疑 ${stats.flagged}`)
        : null,
      h('span', { className: 'sheet-stat-chip is-fav' }, `星 ${stats.favorite}`),
      !isExam && stats.mastered > 0
        ? h('span', { className: 'sheet-stat-chip is-master' }, `已斩 ${stats.mastered}`)
        : null,
    ),
  );
  nodes.push(summary);

  // Filter chips (reuse precomputed stats counts instead of re-filtering questions 4-5x)
  const filterCounts = {
    all: stats.total,
    unanswered: stats.unanswered,
    flagged: stats.flagged,
    wrong: showResult ? stats.wrong : 0,
    favorite: stats.favorite,
  };
  const filterRow = h(
    'div',
    { className: 'sheet-filters', role: 'tablist', 'aria-label': '答题卡筛选' },
    ...filters.map((f) => {
      const count = filterCounts[f.id] ?? 0;
      return h(
        'button',
        {
          type: 'button',
          role: 'tab',
          'aria-selected': String(effectiveFilter === f.id),
          className: `sheet-filter-chip${effectiveFilter === f.id ? ' is-active' : ''}`,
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
    if (!matchesFilter(q, effectiveFilter, filterOpts)) return;
    const t = resolveDisplayType(q);
    if (!grouped.has(t)) grouped.set(t, []);
    grouped.get(t).push({ question: q, index: idx });
  });

  if (grouped.size === 0) {
    groupsWrap.appendChild(
      h('div', { className: 'sheet-empty' }, effectiveFilter === 'all' ? '暂无题目' : '当前筛选下无题目'),
    );
  } else {
    for (const type of QUESTION_DISPLAY_TYPES) {
      const items = grouped.get(type);
      if (!items || items.length === 0) continue;

      const label = TYPE_SHORT_LABELS[type] || type;
      const groupAnswered = items.reduce(
        (acc, { question }) => acc + (question?.state?.lastAttempt ? 1 : 0),
        0,
      );
      const isCollapsed = isGroupCollapsed(collapsedStore, type);
      const isLongGroup = items.length > LONG_GROUP_THRESHOLD;

      const grid = h(
        'div',
        { className: 'sheet-grid' },
        ...items.map(({ question, index }) => {
          const st = question.state || {};
          const flagged = isExam && isQuestionFlagged(question, flaggedIds);
          const classes = ['sheet-cell'];
          if (index === currentIndex) classes.push('is-current');
          if (st.lastAttempt) {
            if (showResult) {
              classes.push(st.lastAttempt.isCorrect ? 'is-correct' : 'is-wrong');
            } else {
              classes.push('is-answered');
            }
          }
          if (flagged) classes.push('is-flagged');
          if (st.isFavorite) classes.push('is-favorite');
          if (!isExam && st.isMastered) classes.push('is-mastered');

          const statusDesc = st.lastAttempt
            ? (showResult ? (st.lastAttempt.isCorrect ? '答对' : '答错') : '已作答')
            : '未作答';

          return h(
            'button',
            {
              type: 'button',
              className: classes.join(' '),
              'aria-label': `第 ${index + 1} 题，${label}，${statusDesc}${flagged ? '，已标疑' : ''}${st.isFavorite ? '，已标星' : ''}${!isExam && st.isMastered ? '，已斩' : ''}`,
              'aria-current': index === currentIndex ? 'true' : null,
              onClick: () => onSelectIndex?.(index),
            },
            String(index + 1),
            flagged ? h('span', { className: 'sheet-dot-flag', 'aria-hidden': 'true' }) : null,
            st.isFavorite ? h('span', { className: 'sheet-dot-fav', 'aria-hidden': 'true' }) : null,
            !isExam && st.isMastered ? h('span', { className: 'sheet-dot-master', 'aria-hidden': 'true' }) : null,
          );
        }),
      );

      const gridWrapClasses = ['sheet-grid-wrap'];
      if (isLongGroup) gridWrapClasses.push('is-long');
      if (isCollapsed) gridWrapClasses.push('is-collapsed');

      const gridWrap = h(
        'div',
        {
          className: gridWrapClasses.join(' '),
          hidden: isCollapsed,
        },
        grid,
      );

      const chevronEl = icon('chevronDown', {
        size: 14,
        className: `sheet-group-chevron${isCollapsed ? ' is-collapsed' : ''}`,
      });
      let sectionEl = null;
      const headerBtn = h(
        'button',
        {
          type: 'button',
          className: `sheet-group-header${isCollapsed ? ' is-collapsed' : ''}`,
          'aria-expanded': String(!isCollapsed),
          onClick: () => {
            const nextCollapsed = !isGroupCollapsed(collapsedStore, type);
            setGroupCollapsed(collapsedStore, type, nextCollapsed);
            if (typeof opts?.onToggleGroup === 'function') {
              opts.onToggleGroup(type, nextCollapsed);
            }
            headerBtn.classList.toggle('is-collapsed', nextCollapsed);
            headerBtn.setAttribute('aria-expanded', String(!nextCollapsed));
            chevronEl.classList.toggle('is-collapsed', nextCollapsed);
            gridWrap.classList.toggle('is-collapsed', nextCollapsed);
            gridWrap.hidden = nextCollapsed;
            if (sectionEl) sectionEl.classList.toggle('is-collapsed', nextCollapsed);
          },
        },
        h('span', { className: 'sheet-group-title' }, `${label} · ${items.length}`),
        h(
          'span',
          { className: 'sheet-group-meta' },
          h('span', { className: 'sheet-group-count' }, `已答 ${groupAnswered}/${items.length}`),
          chevronEl,
        ),
      );

      sectionEl = h(
        'section',
        { className: `sheet-group${isCollapsed ? ' is-collapsed' : ''}` },
        headerBtn,
        gridWrap,
      );
      groupsWrap.appendChild(sectionEl);
    }
  }
  nodes.push(groupsWrap);

  // Legend
  nodes.push(
    h(
      'div',
      { className: 'sheet-legend', 'aria-hidden': 'true' },
      showResult
        ? h('span', { className: 'legend-item' }, h('i', { className: 'legend-swatch is-correct' }), '答对')
        : h('span', { className: 'legend-item' }, h('i', { className: 'legend-swatch is-answered' }), '已答'),
      showResult
        ? h('span', { className: 'legend-item' }, h('i', { className: 'legend-swatch is-wrong' }), '答错')
        : null,
      isExam
        ? h('span', { className: 'legend-item' }, h('i', { className: 'legend-swatch is-flag' }), '标疑')
        : null,
      h('span', { className: 'legend-item' }, h('i', { className: 'legend-swatch is-fav' }), '标星'),
      !isExam
        ? h('span', { className: 'legend-item' }, h('i', { className: 'legend-swatch is-master' }), '已斩')
        : null,
    ),
  );

  // Exam submit footer
  if (isExam && typeof onSubmitExam === 'function') {
    nodes.push(
      h(
        'div',
        { className: 'sheet-exam-footer' },
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-primary sheet-submit-btn',
            disabled: Boolean(examSubmitting),
            onClick: () => onSubmitExam(),
          },
          icon('clipboardCheck', { size: 16 }),
          examSubmitting ? '正在交卷…' : '交卷',
        ),
      ),
    );
  }

  patchChildren(container, nodes.filter(Boolean));

  // Keep active cell scrolled into view gently when visible
  window.requestAnimationFrame(() => {
    if (!container.isConnected || container.offsetParent === null) return;
    const activeCell = container.querySelector('.sheet-cell.is-current');
    if (activeCell && typeof activeCell.scrollIntoView === 'function') {
      activeCell.scrollIntoView({
        block: 'nearest',
        inline: 'nearest',
        behavior: shouldSmoothScroll ? 'smooth' : 'auto',
      });
    }
  });
}
