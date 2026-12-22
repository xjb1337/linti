/**
 * Lightweight pure SVG learning statistics dashboard.
 * Zero external charting libraries; zero innerHTML.
 */

import {
  h,
  icon,
  clearChildren,
  TYPE_SHORT_LABELS,
} from './state.js';

const SVG_NS = 'http://www.w3.org/2000/svg';

function svgEl(tag, attrs = {}, text = null) {
  const el = document.createElementNS(SVG_NS, tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (v !== null && v !== undefined) {
      el.setAttribute(k, String(v));
    }
  }
  if (text !== null && text !== undefined) {
    el.textContent = String(text);
  }
  return el;
}

function formatPct(acc) {
  if (acc === null || acc === undefined || !Number.isFinite(Number(acc))) return '—';
  return `${Math.round(Number(acc) * 100)}%`;
}

function formatShortDate(isoDate) {
  const s = String(isoDate || '');
  const parts = s.split('-');
  if (parts.length !== 3) return s;
  return `${Number(parts[1])}/${Number(parts[2])}`;
}

/**
 * Pure SVG 14-day study count bars + accuracy line trend chart.
 * @param {Array<{ date: string, answeredCount: number, correctCount: number, viewedCount?: number, accuracy: number | null }>} points
 */
function buildTrendSvgChart(points) {
  const data = Array.isArray(points) ? points.slice(-14) : [];
  if (data.length === 0) {
    return h('div', { className: 'stats-empty-inline' }, '暂无近 14 天作答数据');
  }

  const W = 680;
  const H = 230;
  const padL = 40;
  const padR = 44;
  const padT = 20;
  const padB = 34;
  const plotW = W - padL - padR;
  const plotH = H - padT - padB;

  const maxCount = Math.max(5, ...data.map((d) => Number(d.answeredCount) || 0));
  const yCountMax = Math.ceil(maxCount / 5) * 5;
  const stepX = plotW / Math.max(data.length, 1);
  const barW = Math.max(10, Math.min(28, stepX * 0.56));

  const svg = svgEl('svg', {
    class: 'stats-trend-svg',
    viewBox: `0 0 ${W} ${H}`,
    role: 'img',
    'aria-label': '近 14 天刷题量与正确率趋势图',
  });

  // Grid lines + left (count) and right (accuracy) ticks
  const gridSteps = 4;
  for (let i = 0; i <= gridSteps; i += 1) {
    const ratio = i / gridSteps;
    const y = padT + plotH - ratio * plotH;
    svg.appendChild(svgEl('line', {
      x1: padL,
      y1: y.toFixed(1),
      x2: W - padR,
      y2: y.toFixed(1),
      class: 'stats-grid-line',
    }));
    const countLabel = Math.round(ratio * yCountMax);
    svg.appendChild(svgEl('text', {
      x: padL - 8,
      y: (y + 4).toFixed(1),
      class: 'stats-axis-text',
      'text-anchor': 'end',
    }, countLabel));
    const accLabel = `${Math.round(ratio * 100)}%`;
    svg.appendChild(svgEl('text', {
      x: W - padR + 8,
      y: (y + 4).toFixed(1),
      class: 'stats-axis-text is-acc',
      'text-anchor': 'start',
    }, accLabel));
  }

  // Daily bars
  const lineSegments = [];
  let currentSeg = [];
  const dots = [];

  data.forEach((d, idx) => {
    const cx = padL + idx * stepX + stepX / 2;
    const answered = Math.max(0, Number(d.answeredCount) || 0);
    const barH = answered > 0 ? Math.max(3, (answered / yCountMax) * plotH) : 0;
    const barY = padT + plotH - barH;
    const dateShort = formatShortDate(d.date);
    const accText = d.accuracy === null || d.accuracy === undefined ? '无计分题' : `正确率 ${formatPct(d.accuracy)}`;

    const barGroup = svgEl('g', { class: 'stats-bar-group' });
    const rect = svgEl('rect', {
      x: (cx - barW / 2).toFixed(1),
      y: (answered > 0 ? barY : padT + plotH - 1.5).toFixed(1),
      width: barW.toFixed(1),
      height: (answered > 0 ? barH : 1.5).toFixed(1),
      rx: answered > 0 ? 4 : 1,
      class: answered > 0 ? 'stats-bar' : 'stats-bar-empty',
    });
    rect.appendChild(svgEl('title', {}, `${d.date}：作答 ${answered} 题 · ${accText}`));
    barGroup.appendChild(rect);
    svg.appendChild(barGroup);

    // Date labels (every 2nd day + last day)
    if (idx === data.length - 1 || idx === 0 || (data.length - 1 - idx) % 2 === 0) {
      svg.appendChild(svgEl('text', {
        x: cx.toFixed(1),
        y: H - 10,
        class: idx === data.length - 1 ? 'stats-axis-text is-today' : 'stats-axis-text',
        'text-anchor': 'middle',
      }, idx === data.length - 1 ? '今日' : dateShort));
    }

    if (d.accuracy !== null && d.accuracy !== undefined && Number.isFinite(Number(d.accuracy))) {
      const clampedAcc = Math.max(0, Math.min(1, Number(d.accuracy)));
      const py = padT + plotH - clampedAcc * plotH;
      const pt = { x: cx, y: py, d, accText };
      currentSeg.push(pt);
      dots.push(pt);
    } else if (currentSeg.length > 0) {
      lineSegments.push(currentSeg);
      currentSeg = [];
    }
  });
  if (currentSeg.length > 0) lineSegments.push(currentSeg);

  // Accuracy polyline segments (avoid bridging gaps with missing days)
  for (const seg of lineSegments) {
    if (seg.length >= 2) {
      const ptsAttr = seg.map((p) => `${p.x.toFixed(1)},${p.y.toFixed(1)}`).join(' ');
      svg.appendChild(svgEl('polyline', {
        points: ptsAttr,
        class: 'stats-acc-line',
        fill: 'none',
      }));
    }
  }

  for (const pt of dots) {
    const c = svgEl('circle', {
      cx: pt.x.toFixed(1),
      cy: pt.y.toFixed(1),
      r: 3.8,
      class: 'stats-acc-dot',
    });
    c.appendChild(svgEl('title', {}, `${pt.d.date}：${pt.accText}（${pt.d.correctCount}/${Math.max(0, (pt.d.answeredCount || 0) - (pt.d.viewedCount || 0))}）`));
    svg.appendChild(c);
  }

  return svg;
}

/**
 * Render the lightweight SVG study statistics view.
 * @param {HTMLElement} root
 * @param {any} ctx
 */
export function renderStatsView(root, ctx) {
  if (!root || !ctx?.state) return;
  clearChildren(root);

  const { state } = ctx;
  const st = state.stats || {};
  const scope = st.scope || 'bank'; // 'bank' | 'all'
  const activeBankId = scope === 'bank' ? state.activeBankId : null;
  const activeBank = state.banks?.find((b) => String(b.id) === String(state.activeBankId)) || null;
  const data = st.data || null;

  const header = h(
    'header',
    { className: 'page-header stats-header' },
    h(
      'div',
      { className: 'page-header-titles' },
      h('h1', { className: 'page-title' }, '学习统计'),
      h(
        'p',
        { className: 'page-subtitle' },
        activeBankId && activeBank ? `当前范围：${activeBank.name}` : '当前范围：全部题库',
      ),
    ),
    h(
      'div',
      { className: 'stats-header-actions' },
      state.activeBankId !== null && state.activeBankId !== undefined
        ? h(
            'div',
            { className: 'segmented-control', role: 'group', 'aria-label': '统计范围' },
            h(
              'button',
              {
                type: 'button',
                className: `seg-btn${scope === 'bank' ? ' is-active' : ''}`,
                'aria-pressed': String(scope === 'bank'),
                onClick: () => ctx.onStatsScopeChange?.('bank'),
              },
              '当前题库',
            ),
            h(
              'button',
              {
                type: 'button',
                className: `seg-btn${scope === 'all' ? ' is-active' : ''}`,
                'aria-pressed': String(scope === 'all'),
                onClick: () => ctx.onStatsScopeChange?.('all'),
              },
              '全部题库',
            ),
          )
        : null,
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-secondary btn-sm',
          disabled: Boolean(st.loading),
          onClick: () => ctx.onRefreshStats?.(),
        },
        icon('refresh', { size: 15 }),
        st.loading ? '刷新中…' : '刷新',
      ),
    ),
  );

  const page = h('div', { className: 'page-container stats-page' }, header);

  if (st.loading && !data) {
    page.appendChild(
      h('div', { className: 'stats-loading-card' }, h('div', { className: 'boot-spinner' }), h('span', null, '正在汇总学习数据…')),
    );
    root.appendChild(page);
    return;
  }

  if (st.error && !data) {
    page.appendChild(
      h(
        'div',
        { className: 'empty-card' },
        h('div', { className: 'empty-title' }, '统计数据加载失败'),
        h('p', { className: 'empty-desc' }, st.error),
        h(
          'button',
          { type: 'button', className: 'btn btn-primary btn-sm', onClick: () => ctx.onRefreshStats?.() },
          '重试',
        ),
      ),
    );
    root.appendChild(page);
    return;
  }

  if (!data) {
    root.appendChild(page);
    ctx.onRefreshStats?.();
    return;
  }

  const agg = data.aggregate || {};
  const accVal = agg.accuracy;
  const kpis = [
    {
      label: '累计作答',
      value: String(agg.totalAnswered ?? 0),
      sub: `题库共 ${data.totalQuestions ?? 0} 题`,
      iconName: 'checkSquare',
      tone: 'primary',
    },
    {
      label: '今日已练',
      value: String(agg.todayAnswered ?? 0),
      sub: `累计 ${agg.sessionCount ?? 0} 场`,
      iconName: 'flame',
      tone: 'warning',
    },
    {
      label: '总正确率',
      value: formatPct(accVal),
      sub: `答对 ${agg.totalCorrect ?? 0} 题`,
      iconName: 'target',
      tone: accVal !== null && accVal !== undefined && accVal >= 0.8 ? 'success' : 'accent',
    },
    {
      label: '连续学习',
      value: `${agg.streakDays ?? 0} 天`,
      sub: `待复错题 ${data.pendingWrong ?? 0} 题`,
      iconName: 'award',
      tone: 'ai',
    },
  ];

  const kpiGrid = h(
    'section',
    { className: 'stats-kpi-grid', 'aria-label': '核心指标' },
    ...kpis.map((item) =>
      h(
        'article',
        { className: `stats-kpi-card is-${item.tone}` },
        h(
          'div',
          { className: 'stats-kpi-top' },
          h('span', { className: 'stats-kpi-label' }, item.label),
          h('span', { className: 'stats-kpi-icon' }, icon(item.iconName, { size: 16 })),
        ),
        h('div', { className: 'stats-kpi-value' }, item.value),
        h('div', { className: 'stats-kpi-sub' }, item.sub),
      ),
    ),
  );

  const trendCard = h(
    'section',
    { className: 'stats-card stats-trend-card' },
    h(
      'div',
      { className: 'stats-card-head' },
      h('h2', { className: 'stats-card-title' }, '近 14 天刷题与正确率趋势'),
      h(
        'div',
        { className: 'stats-legend' },
        h('span', { className: 'stats-legend-item' }, h('i', { className: 'stats-swatch is-bar' }), '作答题数'),
        h('span', { className: 'stats-legend-item' }, h('i', { className: 'stats-swatch is-line' }), '正确率'),
      ),
    ),
    h('div', { className: 'stats-chart-wrap' }, buildTrendSvgChart(data.trend14Days)),
  );

  // Type breakdown card
  const typeStats = Array.isArray(data.typeStats) ? data.typeStats : [];
  const typeCard = h(
    'section',
    { className: 'stats-card' },
    h('div', { className: 'stats-card-head' }, h('h2', { className: 'stats-card-title' }, '题型掌握度')),
    typeStats.length === 0
      ? h('div', { className: 'stats-empty-inline' }, '暂无题型统计')
      : h(
          'div',
          { className: 'stats-bar-list' },
          ...typeStats.map((t) => {
            const pct = t.accuracy === null || t.accuracy === undefined ? null : Math.round(t.accuracy * 100);
            const toneClass = pct === null ? '' : pct >= 80 ? 'is-good' : pct < 60 ? 'is-weak' : 'is-mid';
            return h(
              'div',
              { className: 'stats-row' },
              h('div', { className: 'stats-row-head' },
                h('span', { className: 'stats-row-label' }, TYPE_SHORT_LABELS[t.type] || t.type),
                h('span', { className: `stats-row-meta ${toneClass}` },
                  `${pct === null ? '—' : `${pct}%`} · 已练 ${t.answeredCount ?? 0} / ${t.questionCount ?? 0}`,
                ),
              ),
              h('div', { className: 'stats-progress-track' },
                h('div', {
                  className: `stats-progress-fill ${toneClass}`,
                  style: { width: `${pct === null ? 0 : Math.max(4, pct)}%` },
                }),
              ),
            );
          }),
        ),
  );

  // Weak chapters card
  const weakChapters = Array.isArray(data.weakChapters) ? data.weakChapters : [];
  const weakChaptersCard = h(
    'section',
    { className: 'stats-card' },
    h(
      'div',
      { className: 'stats-card-head' },
      h('h2', { className: 'stats-card-title' }, '薄弱章节'),
      activeBankId === null
        ? h('span', { className: 'stats-card-hint' }, '切换至「当前题库」查看章节详情')
        : null,
    ),
    weakChapters.length === 0
      ? h(
          'div',
          { className: 'stats-empty-inline' },
          activeBankId === null ? '请选择单个题库以分析章节薄弱点' : '当前题库暂无足够章节作答记录',
        )
      : h(
          'div',
          { className: 'stats-weak-grid' },
          ...weakChapters.slice(0, 8).map((ch) => {
            const pct = Math.round((Number(ch.accuracy) || 0) * 100);
            const toneClass = pct < 60 ? 'is-weak' : pct < 80 ? 'is-mid' : 'is-good';
            return h(
              'article',
              { className: `stats-weak-item ${toneClass}` },
              h('div', { className: 'stats-weak-top' },
                h('span', { className: 'stats-weak-name' }, ch.name || '未命名章节'),
                h('span', { className: `stats-weak-pill ${toneClass}` }, `${pct}%`),
              ),
              h('div', { className: 'stats-progress-track' },
                h('div', { className: `stats-progress-fill ${toneClass}`, style: { width: `${Math.max(4, pct)}%` } }),
              ),
              h('div', { className: 'stats-weak-foot' },
                `已练 ${ch.answered ?? 0}/${ch.total ?? 0} 题`,
                ch.attemptCount ? ` · 作答 ${ch.attemptCount} 次` : '',
              ),
            );
          }),
        ),
  );

  // Weak tags card (useful in both single-bank and all-bank views)
  const weakTags = Array.isArray(data.weakTags) ? data.weakTags : [];
  const weakTagsCard = weakTags.length > 0
    ? h(
        'section',
        { className: 'stats-card' },
        h('div', { className: 'stats-card-head' }, h('h2', { className: 'stats-card-title' }, '薄弱知识点标签')),
        h(
          'div',
          { className: 'stats-tag-list' },
          ...weakTags.slice(0, 12).map((tag) => {
            const pct = tag.accuracy === null || tag.accuracy === undefined ? null : Math.round(tag.accuracy * 100);
            const toneClass = pct !== null && pct < 60 ? 'is-weak' : 'is-mid';
            return h(
              'span',
              { className: `stats-tag-chip ${toneClass}` },
              h('span', { className: 'stats-tag-name' }, tag.tag),
              h('span', { className: 'stats-tag-meta' }, `${pct === null ? '—' : `${pct}%`} (${tag.wrongCount ?? 0}错)`),
            );
          }),
        ),
      )
    : null;

  const lowerGrid = h('div', { className: 'stats-lower-grid' }, typeCard, weakChaptersCard);
  page.append(...[kpiGrid, trendCard, lowerGrid, weakTagsCard].filter(Boolean));
  root.appendChild(page);
}
