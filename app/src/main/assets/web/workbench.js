/**
 * V2 Study Workbench view (`#/study`).
 * Top dual-zone dark-ink hero dashboard (SVG progress ring + summary metrics +
 * single breakpoint-resume CTA) and a refined 2x3 practice mode grid.
 *
 * Strictly zero innerHTML; uses h() and explicit SVG DOM creation.
 */

import {
  MODE_LABELS,
  QUESTION_DISPLAY_TYPES,
  TYPE_SHORT_LABELS,
  h,
  icon,
  clearChildren,
} from './state.js';
import { patchRoot } from './dom-patch.js';

function formatTopicTypeHint(typeCounts) {
  if (!typeCounts || typeof typeCounts !== 'object') return '按题型 / 标签专项突破';
  const parts = [];
  for (const t of QUESTION_DISPLAY_TYPES) {
    const cnt = Number(typeCounts[t]) || 0;
    if (cnt > 0) {
      parts.push(`${TYPE_SHORT_LABELS[t] || t} ${cnt}`);
    }
  }
  if (parts.length === 0) return '按题型 / 标签专项突破';
  return parts.length <= 4 ? parts.join(' · ') : `${parts.slice(0, 3).join(' · ')} 等`;
}

const SVG_NS = 'http://www.w3.org/2000/svg';
const COUNT_OPTIONS = [10, 20, 30, 50, 0]; // 0 = 全部
const DIRECT_MODES = new Set(['SEQUENCE', 'WRONG', 'FAVORITE']);
const CONFIG_MODES = new Set(['RANDOM', 'CHAPTER', 'TOPIC']);

// Track transient popover state without cluttering global session snapshots.
let openSettingsMode = null;
let outsideClickCleanup = null;

function detachOutsideClick() {
  if (typeof outsideClickCleanup === 'function') {
    outsideClickCleanup();
    outsideClickCleanup = null;
  }
}

function attachOutsideClick(onOutside) {
  detachOutsideClick();
  const handler = (event) => {
    const target = event.target;
    if (target instanceof Element && target.closest('.wb-mode-settings-wrap')) {
      return;
    }
    onOutside();
  };
  document.addEventListener('pointerdown', handler, true);
  outsideClickCleanup = () => document.removeEventListener('pointerdown', handler, true);
}

/**
 * Build a crisp inline SVG circular progress ring.
 * @param {number} pct 0..100
 * @param {number} answered
 * @param {number} total
 */
function createProgressRing(pct, answered, total) {
  const size = 112;
  const stroke = 8;
  const radius = (size - stroke) / 2;
  const circumference = 2 * Math.PI * radius;
  const clamped = Math.max(0, Math.min(100, Number(pct) || 0));
  const offset = circumference * (1 - clamped / 100);

  const svg = document.createElementNS(SVG_NS, 'svg');
  svg.setAttribute('class', 'wb-ring-svg');
  svg.setAttribute('viewBox', `0 0 ${size} ${size}`);
  svg.setAttribute('width', String(size));
  svg.setAttribute('height', String(size));
  svg.setAttribute('aria-hidden', 'true');

  const track = document.createElementNS(SVG_NS, 'circle');
  track.setAttribute('class', 'wb-ring-track');
  track.setAttribute('cx', String(size / 2));
  track.setAttribute('cy', String(size / 2));
  track.setAttribute('r', String(radius));
  track.setAttribute('fill', 'none');
  track.setAttribute('stroke-width', String(stroke));

  const fill = document.createElementNS(SVG_NS, 'circle');
  fill.setAttribute('class', 'wb-ring-fill');
  fill.setAttribute('cx', String(size / 2));
  fill.setAttribute('cy', String(size / 2));
  fill.setAttribute('r', String(radius));
  fill.setAttribute('fill', 'none');
  fill.setAttribute('stroke-width', String(stroke));
  fill.setAttribute('stroke-linecap', 'round');
  fill.setAttribute('stroke-dasharray', String(circumference.toFixed(2)));
  fill.setAttribute('stroke-dashoffset', String(offset.toFixed(2)));
  fill.setAttribute('transform', `rotate(-90 ${size / 2} ${size / 2})`);

  svg.appendChild(track);
  svg.appendChild(fill);

  return h(
    'div',
    {
      className: 'wb-ring-wrap',
      role: 'img',
      'aria-label': `已练 ${answered} 题，共 ${total} 题，完成度 ${clamped}%`,
    },
    svg,
    h(
      'div',
      { className: 'wb-ring-center' },
      h('span', { className: 'wb-ring-pct' }, `${clamped}%`),
      h('span', { className: 'wb-ring-sub' }, `${answered}/${total}`),
    ),
  );
}

function createHeroMetric(valueText, label, tone = '') {
  return h(
    'div',
    { className: 'wb-metric' },
    h('span', { className: `wb-metric-value${tone ? ` is-${tone}` : ''}` }, valueText),
    h('span', { className: 'wb-metric-label' }, label),
  );
}

function renderModeSettingsPopover(modeId, state, rerender) {
  const close = () => {
    openSettingsMode = null;
    detachOutsideClick();
    rerender();
  };

  const makeToggle = (label, checked, onChange) =>
    h(
      'label',
      { className: 'wb-popover-toggle' },
      h('input', {
        type: 'checkbox',
        checked,
        onChange: (e) => onChange(Boolean(e.target.checked)),
      }),
      h('span', null, label),
    );

  return h(
    'div',
    {
      className: 'wb-settings-popover',
      role: 'dialog',
      'aria-label': `${MODE_LABELS[modeId] || ''}练习选项`,
      onClick: (e) => e.stopPropagation(),
    },
    h('div', { className: 'wb-popover-title' }, `${MODE_LABELS[modeId] || ''}设置`),
    makeToggle('跳过已斩题', state.config.skipMastered, (val) => {
      state.config.skipMastered = val;
      rerender();
    }),
    makeToggle('选项随机乱序', state.config.shuffleOptions, (val) => {
      state.config.shuffleOptions = val;
      rerender();
    }),
    h(
      'button',
      {
        type: 'button',
        className: 'btn btn-ghost btn-sm wb-popover-done',
        onClick: close,
      },
      '完成',
    ),
  );
}

function renderConfigDrawer(mode, meta, state, ctx) {
  const rows = [];

  if (mode === 'CHAPTER' || mode === 'TOPIC') {
    const chapters = Array.isArray(meta?.chapters) ? meta.chapters : [];
    if (chapters.length > 0) {
      rows.push(
        h(
          'div',
          { className: 'wb-config-row' },
          h('div', { className: 'wb-config-label' }, mode === 'CHAPTER' ? '选择章节' : '章节筛选（可选）'),
          h(
            'div',
            { className: 'chip-group' },
            mode === 'TOPIC'
              ? h(
                  'button',
                  {
                    type: 'button',
                    className: `filter-chip${state.config.chapterId === null ? ' is-active' : ''}`,
                    onClick: () => {
                      state.config.chapterId = null;
                      ctx.rerender();
                    },
                  },
                  '全部章节',
                )
              : null,
            ...chapters.map((ch) =>
              h(
                'button',
                {
                  type: 'button',
                  className: `filter-chip${state.config.chapterId === ch.id ? ' is-active' : ''}`,
                  onClick: () => {
                    state.config.chapterId = ch.id;
                    ctx.rerender();
                  },
                },
                ch.name,
                h('span', { className: 'chip-count' }, String(ch.count ?? 0)),
              ),
            ),
          ),
        ),
      );
    } else if (mode === 'CHAPTER') {
      rows.push(
        h(
          'div',
          { className: 'wb-config-empty' },
          '当前题库尚未划分章节，可直接开始顺序或随机练习。',
        ),
      );
    }
  }

  if (mode === 'TOPIC') {
    const typeCounts = meta?.typeCounts || {};
    const availableTypes = QUESTION_DISPLAY_TYPES.filter((t) => (Number(typeCounts[t]) || 0) > 0);
    if (availableTypes.length > 0) {
      rows.push(
        h(
          'div',
          { className: 'wb-config-row' },
          h('div', { className: 'wb-config-label' }, '题型（可多选，留空为全部）'),
          h(
            'div',
            { className: 'chip-group' },
            ...availableTypes.map((t) => {
              const selected = state.config.types.includes(t);
              return h(
                'button',
                {
                  type: 'button',
                  className: `filter-chip${selected ? ' is-active' : ''}`,
                  'aria-pressed': String(selected),
                  onClick: () => {
                    state.config.types = selected
                      ? state.config.types.filter((x) => x !== t)
                      : [...state.config.types, t];
                    ctx.rerender();
                  },
                },
                TYPE_SHORT_LABELS[t] || t,
                h('span', { className: 'chip-count' }, String(typeCounts[t])),
              );
            }),
          ),
        ),
      );
    }

    const tags = Array.isArray(meta?.tags) ? meta.tags : [];
    if (tags.length > 0) {
      rows.push(
        h(
          'div',
          { className: 'wb-config-row' },
          h('div', { className: 'wb-config-label' }, '知识点标签（可选）'),
          h(
            'div',
            { className: 'chip-group' },
            h(
              'button',
              {
                type: 'button',
                className: `filter-chip${!state.config.tag ? ' is-active' : ''}`,
                onClick: () => {
                  state.config.tag = '';
                  ctx.rerender();
                },
              },
              '全部标签',
            ),
            ...tags.slice(0, 24).map((tagItem) => {
              const name = typeof tagItem === 'string' ? tagItem : tagItem.name;
              const count = typeof tagItem === 'string' ? null : tagItem.count;
              return h(
                'button',
                {
                  type: 'button',
                  className: `filter-chip${state.config.tag === name ? ' is-active' : ''}`,
                  onClick: () => {
                    state.config.tag = state.config.tag === name ? '' : name;
                    ctx.rerender();
                  },
                },
                name,
                count !== null && count !== undefined
                  ? h('span', { className: 'chip-count' }, String(count))
                  : null,
              );
            }),
          ),
        ),
      );
    }
  }

  if (mode === 'RANDOM' || mode === 'TOPIC') {
    rows.push(
      h(
        'div',
        { className: 'wb-config-row' },
        h('div', { className: 'wb-config-label' }, '本轮题量'),
        h(
          'div',
          { className: 'chip-group' },
          ...COUNT_OPTIONS.map((cnt) =>
            h(
              'button',
              {
                type: 'button',
                className: `filter-chip${state.config.count === cnt ? ' is-active' : ''}`,
                onClick: () => {
                  state.config.count = cnt;
                  ctx.rerender();
                },
              },
              cnt === 0 ? '全部' : `${cnt} 题`,
            ),
          ),
        ),
      ),
    );
  }

  const chapterMissing = mode === 'CHAPTER' && state.config.chapterId === null;

  return h(
    'section',
    {
      className: 'wb-config-drawer is-open',
      'aria-label': `${MODE_LABELS[mode] || ''}参数配置`,
    },
    h(
      'div',
      { className: 'wb-config-header' },
      h(
        'div',
        { className: 'wb-config-title-wrap' },
        h('h3', { className: 'wb-config-title' }, `${MODE_LABELS[mode] || ''}配置`),
      ),
      h(
        'button',
        {
          type: 'button',
          className: 'icon-btn icon-btn-sm',
          title: '收起配置',
          'aria-label': '收起配置',
          onClick: () => {
            state.selectedMode = null;
            ctx.rerender();
          },
        },
        icon('close', { size: 16 }),
      ),
    ),
    h('div', { className: 'wb-config-body' }, ...rows),
    h(
      'div',
      { className: 'wb-config-footer' },
      h(
        'div',
        { className: 'wb-config-switches' },
        h(
          'label',
          { className: 'switch-chip' },
          h('input', {
            type: 'checkbox',
            checked: state.config.skipMastered,
            onChange: (e) => {
              state.config.skipMastered = Boolean(e.target.checked);
              ctx.rerender();
            },
          }),
          h('span', null, '跳过已斩'),
        ),
        h(
          'label',
          { className: 'switch-chip' },
          h('input', {
            type: 'checkbox',
            checked: state.config.shuffleOptions,
            onChange: (e) => {
              state.config.shuffleOptions = Boolean(e.target.checked);
              ctx.rerender();
            },
          }),
          h('span', null, '选项乱序'),
        ),
      ),
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-primary wb-config-start-btn',
          disabled: chapterMissing,
          onClick: () => ctx.startPractice(mode),
        },
        icon('play', { size: 15, filled: true }),
        `开始${MODE_LABELS[mode] || '练习'}`,
      ),
    ),
  );
}

/**
 * Render the V2 Study Workbench into `root`.
 * @param {HTMLElement} root
 * @param {{
 *   state: any,
 *   rerender: () => void,
 *   openBankPicker: () => void,
 *   refreshWorkbench: () => void,
 *   startPractice: (mode: string, options?: any) => void,
 *   navigate: (route: string) => void,
 * }} ctx
 */
export function renderWorkbench(root, ctx) {
  const { state } = ctx;

  const activeBank = state.banks.find((b) => b.id === state.activeBankId) || null;
  const meta = state.bankMeta;
  const summary = state.summary || null;

  const wrapper = h('div', { className: 'wb-page' });

  if (state.workbenchLoading && state.banks.length === 0) {
    wrapper.appendChild(
      h(
        'div',
        { className: 'empty-card' },
        h('div', { className: 'boot-spinner', 'aria-hidden': 'true' }),
        h('div', { className: 'empty-sub' }, '正在同步题库与学习进度…'),
      ),
    );
    patchRoot(root, wrapper);
    return;
  }

  if (state.workbenchError && state.banks.length === 0) {
    wrapper.appendChild(
      h(
        'div',
        { className: 'empty-card' },
        icon('alert', { size: 28, className: 'empty-icon' }),
        h('div', { className: 'empty-title' }, state.workbenchError),
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-primary',
            onClick: () => ctx.refreshWorkbench(),
          },
          icon('refresh', { size: 15 }),
          '重试',
        ),
      ),
    );
    patchRoot(root, wrapper);
    return;
  }

  if (!activeBank) {
    wrapper.appendChild(
      h(
        'div',
        { className: 'empty-card' },
        icon('book', { size: 32, className: 'empty-icon' }),
        h('div', { className: 'empty-title' }, '手机端还没有可用题库'),
        h('div', { className: 'empty-sub' }, '请在手机端导入题库后刷新'),
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-secondary',
            onClick: () => ctx.refreshWorkbench(),
          },
          icon('refresh', { size: 15 }),
          '刷新题库',
        ),
      ),
    );
    patchRoot(root, wrapper);
    return;
  }

  // Metrics
  const total = Number(activeBank.totalCount ?? activeBank.questionCount) || 0;
  const answered = Number(activeBank.answeredCount) || 0;
  const wrong = Number(meta?.wrongCount ?? activeBank.wrongCount ?? 0);
  const favCount = Number(meta?.favoriteCount ?? 0);
  const chapterCount = Array.isArray(meta?.chapters) ? meta.chapters.length : 0;
  const pct = total > 0 ? Math.min(100, Math.round((answered / total) * 100)) : 0;
  const seqIdx = Number(activeBank.sequenceIndex) || 0;

  const todayAnswered = Number(summary?.todayAnswered ?? 0);
  const dailyGoal = Number(summary?.dailyGoal ?? 0);
  const streakDays = Number(summary?.streakDays ?? 0);
  const pendingWrong = summary?.pendingWrong !== undefined && summary?.pendingWrong !== null
    ? Number(summary.pendingWrong)
    : wrong;

  const todayText = dailyGoal > 0 ? `${todayAnswered}/${dailyGoal}` : String(todayAnswered);
  const resumeLabel = seqIdx > 0 && seqIdx < total
    ? `继续顺序第 ${seqIdx + 1} 题`
    : '开始顺序练习';

  // Dual-zone dark-ink hero dashboard card
  const heroCard = h(
    'section',
    { className: 'wb-hero-card' },
    h(
      'div',
      { className: 'wb-hero-left' },
      createProgressRing(pct, answered, total),
      h(
        'div',
        { className: 'wb-hero-info' },
        h('div', { className: 'wb-hero-eyebrow' }, '当前题库'),
        h('h1', { className: 'wb-hero-title' }, activeBank.name),
        h(
          'div',
          { className: 'wb-hero-metrics' },
          createHeroMetric(todayText, '今日已练 / 目标', 'accent'),
          createHeroMetric(`${streakDays} 天`, '连续学习'),
          createHeroMetric(String(pendingWrong), '待复习错题', pendingWrong > 0 ? 'warn' : ''),
        ),
      ),
    ),
    h(
      'div',
      { className: 'wb-hero-right' },
      h(
        'button',
        {
          type: 'button',
          className: 'wb-hero-cta',
          disabled: total === 0,
          onClick: () => ctx.startPractice('SEQUENCE'),
        },
        icon('play', { size: 17, filled: true }),
        resumeLabel,
      ),
      h(
        'button',
        {
          type: 'button',
          className: 'wb-hero-switch-link',
          onClick: () => ctx.openBankPicker(),
        },
        icon('layers', { size: 14 }),
        state.banks.length > 1 ? `换题库（${state.banks.length}）` : '切换题库',
      ),
    ),
  );

  // 2x3 Practice mode grid
  const modeDefs = [
    {
      id: 'SEQUENCE',
      name: MODE_LABELS.SEQUENCE,
      ic: 'listOrdered',
      stat: seqIdx > 0 && seqIdx < total ? `上次第 ${seqIdx + 1} 题` : `共 ${total} 题`,
      direct: true,
    },
    {
      id: 'RANDOM',
      name: MODE_LABELS.RANDOM,
      ic: 'shuffle',
      stat: '自定义题量打乱抽练',
      direct: false,
    },
    {
      id: 'CHAPTER',
      name: MODE_LABELS.CHAPTER,
      ic: 'layers',
      stat: chapterCount > 0 ? `${chapterCount} 个章节` : '暂无章节',
      direct: false,
    },
    {
      id: 'TOPIC',
      name: MODE_LABELS.TOPIC,
      ic: 'target',
      stat: formatTopicTypeHint(meta?.typeCounts),
      direct: false,
    },
    {
      id: 'WRONG',
      name: MODE_LABELS.WRONG,
      ic: 'alert',
      stat: wrong > 0 ? `${wrong} 道待巩固错题` : '暂无错题',
      direct: true,
      accent: wrong > 0 ? 'warn' : '',
    },
    {
      id: 'FAVORITE',
      name: MODE_LABELS.FAVORITE,
      ic: 'star',
      stat: favCount > 0 ? `${favCount} 道收藏题目` : '暂无收藏',
      direct: true,
    },
  ];

  const expandedMode = CONFIG_MODES.has(state.selectedMode) ? state.selectedMode : null;

  const modeGrid = h(
    'div',
    { className: 'wb-mode-grid' },
    ...modeDefs.map((m) => {
      const isExpanded = expandedMode === m.id;
      const isSettingsOpen = openSettingsMode === m.id;
      const gearBtn = m.direct
        ? h(
            'div',
            { className: 'wb-mode-settings-wrap' },
            h(
              'button',
              {
                type: 'button',
                className: `wb-mode-gear-btn${isSettingsOpen ? ' is-active' : ''}`,
                title: `${m.name}选项`,
                'aria-label': `${m.name}设置`,
                'aria-expanded': String(isSettingsOpen),
                onClick: (e) => {
                  e.stopPropagation();
                  if (openSettingsMode === m.id) {
                    openSettingsMode = null;
                    detachOutsideClick();
                  } else {
                    openSettingsMode = m.id;
                    attachOutsideClick(() => {
                      openSettingsMode = null;
                      detachOutsideClick();
                      ctx.rerender();
                    });
                  }
                  ctx.rerender();
                },
              },
              icon('settings', { size: 15 }),
            ),
            isSettingsOpen ? renderModeSettingsPopover(m.id, state, ctx.rerender) : null,
          )
        : h(
            'span',
            { className: `wb-mode-chevron${isExpanded ? ' is-open' : ''}`, 'aria-hidden': 'true' },
            icon('chevronDown', { size: 15 }),
          );

      return h(
        'div',
        {
          className: `wb-mode-card${isExpanded ? ' is-expanded' : ''}${m.direct ? ' is-direct' : ' is-config'}`,
          role: 'button',
          tabindex: '0',
          onClick: () => {
            if (DIRECT_MODES.has(m.id)) {
              openSettingsMode = null;
              detachOutsideClick();
              ctx.startPractice(m.id);
              return;
            }
            openSettingsMode = null;
            detachOutsideClick();
            if (state.selectedMode === m.id) {
              state.selectedMode = null;
            } else {
              state.selectedMode = m.id;
              if (
                m.id === 'CHAPTER'
                && state.config.chapterId === null
                && Array.isArray(meta?.chapters)
                && meta.chapters.length > 0
              ) {
                state.config.chapterId = meta.chapters[0].id;
              }
            }
            ctx.rerender();
          },
          onKeydown: (e) => {
            if (e.key === 'Enter' || e.key === ' ') {
              e.preventDefault();
              e.currentTarget.click();
            }
          },
        },
        h(
          'div',
          { className: 'wb-mode-card-top' },
          h(
            'span',
            { className: `wb-mode-icon${m.accent ? ` is-${m.accent}` : ''}` },
            icon(m.ic, { size: 18 }),
          ),
          h(
            'div',
            { className: 'wb-mode-info' },
            h('div', { className: 'wb-mode-name' }, m.name),
            h('div', { className: 'wb-mode-stat' }, m.stat),
          ),
        ),
        h(
          'div',
          { className: 'wb-mode-card-bottom' },
          h(
            'span',
            { className: 'wb-mode-hint' },
            m.direct ? '点击立即开始' : (isExpanded ? '收起配置' : '配置并开始'),
          ),
          gearBtn,
        ),
      );
    }),
  );

  const modeSection = h(
    'section',
    { className: 'wb-section' },
    h(
      'div',
      { className: 'wb-section-head' },
      h('h2', { className: 'wb-section-title' }, '练习模式'),
    ),
    modeGrid,
    expandedMode ? renderConfigDrawer(expandedMode, meta, state, ctx) : null,
  );

  const draftSummary = (state.exam && state.exam.bankId !== null && String(state.exam.bankId) === String(activeBank.id))
    ? state.exam.draftSummary
    : (activeBank.activeDraft || activeBank.examDraft || activeBank.draftSummary || meta?.activeDraft || meta?.examDraft || null);
  const hasDraft = Boolean(draftSummary && (draftSummary.draftId || draftSummary.exists !== false));

  const draftAnswered = Number(draftSummary?.answeredCount ?? draftSummary?.committedCount ?? 0);
  const draftTotal = Number(draftSummary?.questionCount ?? draftSummary?.totalQuestions ?? 0);
  const draftCue = hasDraft
    ? (draftTotal > 0 ? `未完成试卷 · 已答 ${draftAnswered}/${draftTotal} 题，点击继续` : '检测到未完成模拟考试，点击继续或放弃')
    : '自定义题型分值与限时，支持自动评分、历史趋势与原卷回看';

  const examBanner = h(
    'section',
    {
      className: `wb-exam-banner${hasDraft ? ' has-draft' : ''}`,
      role: 'button',
      tabindex: '0',
      'aria-label': hasDraft ? '继续未完成的模拟考试' : '进入模拟考试',
      onClick: () => {
        if (typeof ctx.navigate === 'function') ctx.navigate('exam');
      },
      onKeydown: (e) => {
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault();
          if (typeof ctx.navigate === 'function') ctx.navigate('exam');
        }
      },
    },
    h(
      'div',
      { className: 'wb-exam-banner-left' },
      h(
        'span',
        { className: 'wb-exam-banner-icon', 'aria-hidden': 'true' },
        icon(hasDraft ? 'clock' : 'clipboardCheck', { size: 20 }),
      ),
      h(
        'div',
        { className: 'wb-exam-banner-info' },
        h(
          'div',
          { className: 'wb-exam-banner-title-row' },
          h('span', { className: 'wb-exam-banner-title' }, '模拟考试'),
          h(
            'span',
            { className: 'wb-exam-banner-badge' },
            hasDraft ? '有未完成试卷' : '考前冲刺',
          ),
        ),
        h('div', { className: 'wb-exam-banner-sub' }, draftCue),
      ),
    ),
    h(
      'div',
      { className: 'wb-exam-banner-right' },
      h(
        'span',
        { className: 'wb-exam-banner-cta' },
        hasDraft ? '继续考试' : '进入模考',
        icon('arrowRight', { size: 15 }),
      ),
    ),
  );

  const quickGrid = h(
    'div',
    { className: 'wb-quick-grid' },
    h(
      'div',
      {
        className: 'wb-quick-card',
        role: 'button',
        tabindex: '0',
        onClick: () => {
          if (typeof ctx.navigate === 'function') ctx.navigate('flashcards');
        },
        onKeydown: (e) => {
          if (e.key === 'Enter' || e.key === ' ') {
            e.preventDefault();
            if (typeof ctx.navigate === 'function') ctx.navigate('flashcards');
          }
        },
      },
      h('span', { className: 'wb-quick-icon is-flashcard', 'aria-hidden': 'true' }, icon('layers', { size: 18 })),
      h(
        'div',
        { className: 'wb-quick-info' },
        h('div', { className: 'wb-quick-title' }, '闪卡复习'),
        h('div', { className: 'wb-quick-sub' }, '间隔记忆 · Space 翻面 / 1–4 评分'),
      ),
      icon('next', { size: 16, className: 'wb-quick-arrow' }),
    ),
    h(
      'div',
      {
        className: 'wb-quick-card',
        role: 'button',
        tabindex: '0',
        onClick: () => {
          if (typeof ctx.navigate === 'function') ctx.navigate('papers');
        },
        onKeydown: (e) => {
          if (e.key === 'Enter' || e.key === ' ') {
            e.preventDefault();
            if (typeof ctx.navigate === 'function') ctx.navigate('papers');
          }
        },
      },
      h('span', { className: 'wb-quick-icon is-paper', 'aria-hidden': 'true' }, icon('fileText', { size: 18 })),
      h(
        'div',
        { className: 'wb-quick-info' },
        h('div', { className: 'wb-quick-title' }, '真题套卷'),
        h('div', { className: 'wb-quick-sub' }, '按年份 / 题库整卷开练或模考'),
      ),
      icon('next', { size: 16, className: 'wb-quick-arrow' }),
    ),
  );

  wrapper.append(heroCard, examBanner, quickGrid, modeSection);
  patchRoot(root, wrapper);
}
