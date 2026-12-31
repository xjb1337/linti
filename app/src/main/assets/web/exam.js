/**
 * LAN Web V2 Exam Mode views:
 * - renderExamHub(root, ctx)         -> #/exam (draft resume/discard, presets, setup config, history + trend)
 * - renderExamResult(root, ctx)      -> #/exam/result (score ring hero, KPIs, section breakdown, warnings)
 * - renderExamPaperReview(root, ctx) -> #/exam/review/:sessionId (read-only snapshot review with filters & AI exp)
 *
 * Never injects raw HTML strings; uses h(), clearChildren(), icon(), and explicit SVG DOM creation.
 */

import { resolveSafeImageUrl } from './api.js';
import {
  QUESTION_DISPLAY_TYPES,
  TYPE_LABELS,
  TYPE_SHORT_LABELS,
  getQuestionDisplayType,
  formatAnswerDisplay,
  formatScore,
  formatDurationText,
  formatShortDate,
  h,
  icon,
  clearChildren,
} from './state.js';

const SVG_NS = 'http://www.w3.org/2000/svg';

const TYPE_KEY_MAP = {
  SINGLE: { countKey: 'singleCount', pointsKey: 'singlePoints' },
  MULTI: { countKey: 'multiCount', pointsKey: 'multiPoints' },
  X_PAIR: { countKey: 'xPairCount', pointsKey: 'xPairPoints' },
  JUDGE: { countKey: 'judgeCount', pointsKey: 'judgePoints' },
  FILL: { countKey: 'fillCount', pointsKey: 'fillPoints' },
  ESSAY: { countKey: 'essayCount', pointsKey: 'essayPoints' },
};

const MULTI_SELECT_RULES = [
  { value: 'LESS_NO_SCORE', label: '少选不得分' },
  { value: 'LESS_PARTIAL', label: '少选得部分分' },
];

export const EXAM_PRESETS = [
  { id: 'quick', label: '快速自测', maxQuestions: 20, durationMinutes: 20 },
  { id: 'standard', label: '标准模考', maxQuestions: 50, durationMinutes: 60 },
  { id: 'full', label: '全真冲刺', maxQuestions: 100, durationMinutes: 90 },
];

// Transient UI state (not persisted in sessionStorage)
let pendingSetupKey = null;
let pendingHistoryFetch = false;
let pendingReviewKey = null;
let pendingDetailKey = null;
let lastResultSourceSessionId = null;
const aiExpCache = new Map(); // questionId -> { loading, error, text, open }

/* ── Config Helpers ────────────────────────────────────────────── */

function normalizeExamConfig(raw = {}, available = {}) {
  const safeAvail = available && typeof available === 'object' ? available : {};
  const cfg = {
    singleCount: Math.max(0, Math.floor(Number(raw.singleCount ?? 0))),
    multiCount: Math.max(0, Math.floor(Number(raw.multiCount ?? 0))),
    xPairCount: Math.max(0, Math.floor(Number(raw.xPairCount ?? 0))),
    judgeCount: Math.max(0, Math.floor(Number(raw.judgeCount ?? 0))),
    fillCount: Math.max(0, Math.floor(Number(raw.fillCount ?? 0))),
    essayCount: Math.max(0, Math.floor(Number(raw.essayCount ?? 0))),
    singlePoints: Number(raw.singlePoints ?? 2),
    multiPoints: Number(raw.multiPoints ?? 2),
    xPairPoints: Number(raw.xPairPoints ?? 2),
    judgePoints: Number(raw.judgePoints ?? 2),
    fillPoints: Number(raw.fillPoints ?? 2),
    essayPoints: Number(raw.essayPoints ?? 2),
    durationMinutes: Math.max(0, Math.min(600, Math.round(Number(raw.durationMinutes ?? 60)))),
    passScore: Number(raw.passScore ?? 60),
    shuffleOptions: Boolean(raw.shuffleOptions),
    wrongFirst: Boolean(raw.wrongFirst),
    unansweredFirst: Boolean(raw.unansweredFirst),
    multiSelectRule: raw.multiSelectRule === 'LESS_PARTIAL' ? 'LESS_PARTIAL' : 'LESS_NO_SCORE',
    showAnswerAfterAnswer: Boolean(raw.showAnswerAfterAnswer),
  };
  for (const t of QUESTION_DISPLAY_TYPES) {
    const { countKey, pointsKey } = TYPE_KEY_MAP[t];
    const avail = Math.max(0, Math.floor(Number(safeAvail[t] ?? 0)));
    if (!Number.isFinite(cfg[countKey])) cfg[countKey] = 0;
    cfg[countKey] = Math.min(cfg[countKey], avail);
    if (!Number.isFinite(cfg[pointsKey]) || cfg[pointsKey] < 0 || cfg[pointsKey] > 100) {
      cfg[pointsKey] = 2;
    }
  }
  const totals = computeExamTotals(cfg);
  if (!Number.isFinite(cfg.passScore) || cfg.passScore < 0) {
    cfg.passScore = roundHalf(totals.totalPoints * 0.6);
  } else if (totals.totalPoints > 0 && cfg.passScore > totals.totalPoints) {
    cfg.passScore = roundHalf(totals.totalPoints * 0.6);
  }
  return cfg;
}

export function buildDefaultExamConfig(available = {}, defaultConfig = null) {
  if (defaultConfig && typeof defaultConfig === 'object') {
    const normalized = normalizeExamConfig(defaultConfig, available);
    if (computeExamTotals(normalized).totalQuestions > 0) {
      return normalized;
    }
  }
  const base = normalizeExamConfig({}, available);
  return applyPresetToConfig(base, available, EXAM_PRESETS[1]); // standard fallback
}

function roundHalf(val) {
  if (!Number.isFinite(val)) return 0;
  return Math.round(val * 2) / 2;
}

function isHalfStep(val) {
  return Number.isFinite(val) && Math.abs(val * 2 - Math.round(val * 2)) < 1e-6;
}

function applyPresetToConfig(currentConfig, available, preset) {
  const next = { ...currentConfig };
  const availMap = {};
  let totalAvail = 0;
  for (const t of QUESTION_DISPLAY_TYPES) {
    const v = Math.max(0, Math.floor(Number(available?.[t] ?? 0)));
    availMap[t] = v;
    totalAvail += v;
  }
  const target = Math.min(preset.maxQuestions, totalAvail);
  let remaining = target;

  // Reset all counts first
  for (const t of QUESTION_DISPLAY_TYPES) {
    next[TYPE_KEY_MAP[t].countKey] = 0;
  }

  if (target > 0 && totalAvail > 0) {
    // Proportional allocation with largest-remainder method
    const allocations = [];
    let allocated = 0;
    for (const t of QUESTION_DISPLAY_TYPES) {
      if (availMap[t] <= 0) continue;
      const exact = (availMap[t] / totalAvail) * target;
      const floorVal = Math.min(availMap[t], Math.floor(exact));
      allocations.push({ type: t, count: floorVal, rem: exact - floorVal });
      allocated += floorVal;
    }
    remaining = target - allocated;
    allocations.sort((a, b) => b.rem - a.rem);
    let idx = 0;
    while (remaining > 0 && allocations.length > 0) {
      const slot = allocations[idx % allocations.length];
      if (slot.count < availMap[slot.type]) {
        slot.count += 1;
        remaining -= 1;
      }
      idx += 1;
      if (idx > allocations.length * 4 && remaining > 0) break;
    }
    for (const slot of allocations) {
      next[TYPE_KEY_MAP[slot.type].countKey] = slot.count;
    }
  }

  next.durationMinutes = preset.durationMinutes;
  const totals = computeExamTotals(next);
  next.passScore = totals.totalPoints > 0 ? Math.max(0, Math.round(totals.totalPoints * 0.6)) : 0;
  return next;
}

export function computeExamTotals(config) {
  if (!config || typeof config !== 'object') {
    return { totalQuestions: 0, totalPoints: 0 };
  }
  let totalQuestions = 0;
  let totalPoints = 0;
  for (const t of QUESTION_DISPLAY_TYPES) {
    const { countKey, pointsKey } = TYPE_KEY_MAP[t];
    const cnt = Number(config[countKey] ?? 0);
    const pts = Number(config[pointsKey] ?? 0);
    if (Number.isFinite(cnt) && cnt > 0) {
      totalQuestions += cnt;
      if (Number.isFinite(pts) && pts > 0) {
        totalPoints += cnt * pts;
      }
    }
  }
  return { totalQuestions, totalPoints: Math.round(totalPoints * 100) / 100 };
}

export function validateExamConfig(config, available = {}) {
  const fieldErrors = {};
  const messages = [];
  if (!config || typeof config !== 'object') {
    return { valid: false, fieldErrors, messages: ['配置尚未就绪'] };
  }

  for (const t of QUESTION_DISPLAY_TYPES) {
    const { countKey, pointsKey } = TYPE_KEY_MAP[t];
    const avail = Math.max(0, Math.floor(Number(available?.[t] ?? 0)));
    const rawCount = config[countKey];
    const cnt = Number(rawCount);
    if (rawCount === '' || !Number.isInteger(cnt) || cnt < 0 || cnt > avail) {
      fieldErrors[countKey] = `${TYPE_SHORT_LABELS[t]}题量需为 0～${avail} 的整数`;
      messages.push(fieldErrors[countKey]);
    }
    const rawPts = config[pointsKey];
    const pts = Number(rawPts);
    if (rawPts === '' || !Number.isFinite(pts) || pts < 0.5 || pts > 10 || !isHalfStep(pts)) {
      fieldErrors[pointsKey] = `${TYPE_SHORT_LABELS[t]}每题分值需为 0.5～10，间隔 0.5 分`;
      messages.push(fieldErrors[pointsKey]);
    }
  }

  const dur = Number(config.durationMinutes);
  if (!Number.isInteger(dur) || dur < 5 || dur > 240) {
    fieldErrors.durationMinutes = '考试时长需在 5～240 分钟之间';
    messages.push(fieldErrors.durationMinutes);
  }

  const totals = computeExamTotals(config);
  if (totals.totalQuestions <= 0) {
    messages.push('请至少选择 1 道题目');
  }

  const pass = Number(config.passScore);
  if (config.passScore === '' || !Number.isFinite(pass) || pass < 0) {
    fieldErrors.passScore = '请输入有效的及格分';
    messages.push(fieldErrors.passScore);
  } else if (totals.totalPoints > 0 && pass > totals.totalPoints) {
    fieldErrors.passScore = `及格分不能超过试卷满分 ${formatScore(totals.totalPoints)} 分`;
    messages.push(fieldErrors.passScore);
  }

  return { valid: messages.length === 0, fieldErrors, messages };
}

function buildApiExamConfig(formConfig) {
  return {
    singleCount: Math.floor(Number(formConfig.singleCount || 0)),
    multiCount: Math.floor(Number(formConfig.multiCount || 0)),
    xPairCount: Math.floor(Number(formConfig.xPairCount || 0)),
    judgeCount: Math.floor(Number(formConfig.judgeCount || 0)),
    fillCount: Math.floor(Number(formConfig.fillCount || 0)),
    essayCount: Math.floor(Number(formConfig.essayCount || 0)),
    singlePoints: Number(formConfig.singlePoints || 2),
    multiPoints: Number(formConfig.multiPoints || 2),
    xPairPoints: Number(formConfig.xPairPoints || 2),
    judgePoints: Number(formConfig.judgePoints || 2),
    fillPoints: Number(formConfig.fillPoints || 2),
    essayPoints: Number(formConfig.essayPoints || 2),
    durationMinutes: Math.max(5, Math.min(240, Math.round(Number(formConfig.durationMinutes || 60)))),
    passScore: Number(formConfig.passScore || 0),
    shuffleOptions: Boolean(formConfig.shuffleOptions),
    wrongFirst: Boolean(formConfig.wrongFirst),
    unansweredFirst: Boolean(formConfig.unansweredFirst),
    multiSelectRule: formConfig.multiSelectRule === 'LESS_PARTIAL' ? 'LESS_PARTIAL' : 'LESS_NO_SCORE',
    showAnswerAfterAnswer: Boolean(formConfig.showAnswerAfterAnswer),
  };
}

/* ── Formatting Helpers ────────────────────────────────────────── */

function formatDateTime(ts) {
  const num = Number(ts);
  if (!Number.isFinite(num) || num <= 0) return '—';
  try {
    const d = new Date(num);
    const y = d.getFullYear();
    const m = String(d.getMonth() + 1).padStart(2, '0');
    const day = String(d.getDate()).padStart(2, '0');
    const hh = String(d.getHours()).padStart(2, '0');
    const mm = String(d.getMinutes()).padStart(2, '0');
    return `${y}-${m}-${day} ${hh}:${mm}`;
  } catch {
    return '—';
  }
}

function formatAccuracy(acc) {
  if (acc === null || acc === undefined || !Number.isFinite(Number(acc))) return '—';
  const val = Number(acc);
  const pct = val <= 1 ? val * 100 : val;
  return `${Math.round(pct)}%`;
}

function formatRemainingMillis(ms) {
  const num = Number(ms);
  if (!Number.isFinite(num)) return '—';
  if (num <= 0) return '已到期';
  const totalSec = Math.ceil(num / 1000);
  const h = Math.floor(totalSec / 3600);
  const m = Math.floor((totalSec % 3600) / 60);
  const s = totalSec % 60;
  if (h > 0) return `${h}时${String(m).padStart(2, '0')}分`;
  if (m > 0) return `${m}分${String(s).padStart(2, '0')}秒`;
  return `${s}秒`;
}

function getSelectedLetterSet(raw) {
  const str = String(raw ?? '').toUpperCase();
  const letters = str.match(/[A-Z]/g) || [];
  return new Set(letters);
}

/* ── Confirmation Modal Helper ─────────────────────────────────── */

function openConfirmModal({ title, message, confirmLabel = '确认', cancelLabel = '取消', danger = false, onConfirm }) {
  const overlayRoot = document.getElementById('overlay-root') || document.body;
  let busy = false;
  let closed = false;

  const close = () => {
    if (closed) return;
    closed = true;
    backdrop.remove();
    window.removeEventListener('keydown', onKey);
  };
  const onKey = (e) => {
    if (e.key === 'Escape' && !busy) close();
  };
  window.addEventListener('keydown', onKey);

  const confirmBtn = h('button', {
    type: 'button',
    className: `btn ${danger ? 'btn-danger' : 'btn-primary'}`,
    onClick: async () => {
      if (busy) return;
      busy = true;
      confirmBtn.disabled = true;
      try {
        await onConfirm();
        close();
      } catch {
        busy = false;
        confirmBtn.disabled = false;
      }
    },
  }, confirmLabel);

  const backdrop = h('div', {
    className: 'modal-backdrop',
    onClick: (e) => {
      if (e.target === backdrop && !busy) close();
    },
  },
  h('div', {
    className: 'modal-card exam-modal',
    role: 'dialog',
    'aria-modal': 'true',
    'aria-label': title,
  },
  h('div', { className: 'modal-header' },
    h('h3', { className: 'modal-title' }, title),
    h('button', {
      type: 'button',
      className: 'icon-btn',
      'aria-label': '关闭',
      onClick: () => { if (!busy) close(); },
    }, icon('close', { size: 18 })),
  ),
  h('div', { className: 'modal-body' },
    h('div', { className: 'exam-modal-warning' }, message),
  ),
  h('div', { className: 'exam-modal-actions' },
    h('button', {
      type: 'button',
      className: 'btn btn-secondary',
      onClick: () => { if (!busy) close(); },
    }, cancelLabel),
    confirmBtn,
  ),
  ),
  );

  backdrop.__lintiClose = close;
  overlayRoot.appendChild(backdrop);
}

/* ── Inline SVG Charts ─────────────────────────────────────────── */

function createScoreRing(score, maxScore, passed) {
  const size = 128;
  const stroke = 10;
  const radius = (size - stroke) / 2;
  const circumference = 2 * Math.PI * radius;
  const ratio = Number(maxScore) > 0 && Number.isFinite(Number(score))
    ? Math.max(0, Math.min(1, Number(score) / Number(maxScore)))
    : 0;
  const offset = circumference * (1 - ratio);

  const svg = document.createElementNS(SVG_NS, 'svg');
  svg.setAttribute('class', 'exam-score-ring-svg');
  svg.setAttribute('viewBox', `0 0 ${size} ${size}`);
  svg.setAttribute('width', String(size));
  svg.setAttribute('height', String(size));
  svg.setAttribute('aria-hidden', 'true');

  const track = document.createElementNS(SVG_NS, 'circle');
  track.setAttribute('class', 'exam-score-ring-track');
  track.setAttribute('cx', String(size / 2));
  track.setAttribute('cy', String(size / 2));
  track.setAttribute('r', String(radius));
  track.setAttribute('fill', 'none');
  track.setAttribute('stroke-width', String(stroke));

  const fill = document.createElementNS(SVG_NS, 'circle');
  fill.setAttribute('class', `exam-score-ring-fill${passed === true ? ' is-passed' : passed === false ? ' is-failed' : ''}`);
  fill.setAttribute('cx', String(size / 2));
  fill.setAttribute('cy', String(size / 2));
  fill.setAttribute('r', String(radius));
  fill.setAttribute('fill', 'none');
  fill.setAttribute('stroke-width', String(stroke));
  fill.setAttribute('stroke-linecap', 'round');
  fill.setAttribute('stroke-dasharray', circumference.toFixed(2));
  fill.setAttribute('stroke-dashoffset', offset.toFixed(2));
  fill.setAttribute('transform', `rotate(-90 ${size / 2} ${size / 2})`);

  svg.appendChild(track);
  svg.appendChild(fill);

  return h('div', {
    className: 'exam-score-ring-wrap',
    role: 'img',
    'aria-label': `得分 ${formatScore(score)}，满分 ${formatScore(maxScore)}`,
  },
  svg,
  h('div', { className: 'exam-score-ring-center' },
    h('span', { className: 'exam-score-ring-value' }, formatScore(score)),
    h('span', { className: 'exam-score-ring-sub' }, Number(maxScore) > 0 ? `/ ${formatScore(maxScore)} 分` : '分'),
  ),
  );
}

function createAccuracyTrendChart(points) {
  const safePoints = Array.isArray(points) ? points.slice(-10) : [];
  const hasAny = safePoints.some((p) => p && p.accuracy !== null && p.accuracy !== undefined && Number.isFinite(Number(p.accuracy)));
  if (!hasAny) return null;

  const width = 560;
  const height = 132;
  const padL = 34;
  const padR = 18;
  const padT = 16;
  const padB = 26;
  const plotW = width - padL - padR;
  const plotH = height - padT - padB;

  const svg = document.createElementNS(SVG_NS, 'svg');
  svg.setAttribute('viewBox', `0 0 ${width} ${height}`);
  svg.setAttribute('width', '100%');
  svg.setAttribute('height', String(height));
  svg.setAttribute('role', 'img');
  svg.setAttribute('aria-label', '最近模考正确率趋势图');
  svg.style.display = 'block';

  // Grid lines (0%, 50%, 100%)
  for (const pct of [0, 0.5, 1]) {
    const y = padT + plotH * (1 - pct);
    const line = document.createElementNS(SVG_NS, 'line');
    line.setAttribute('x1', String(padL));
    line.setAttribute('x2', String(width - padR));
    line.setAttribute('y1', y.toFixed(1));
    line.setAttribute('y2', y.toFixed(1));
    line.setAttribute('stroke', 'var(--line)');
    line.setAttribute('stroke-width', '1');
    if (pct === 0.5) line.setAttribute('stroke-dasharray', '4 4');
    svg.appendChild(line);

    const txt = document.createElementNS(SVG_NS, 'text');
    txt.setAttribute('x', String(padL - 6));
    txt.setAttribute('y', (y + 4).toFixed(1));
    txt.setAttribute('text-anchor', 'end');
    txt.setAttribute('font-size', '10');
    txt.setAttribute('fill', 'var(--text-tertiary, var(--text-secondary))');
    txt.textContent = `${Math.round(pct * 100)}%`;
    svg.appendChild(txt);
  }

  const coords = safePoints.map((pt, i) => {
    const x = safePoints.length === 1
      ? padL + plotW / 2
      : padL + (plotW * i) / (safePoints.length - 1);
    const raw = pt?.accuracy;
    const valid = raw !== null && raw !== undefined && Number.isFinite(Number(raw));
    const norm = valid ? Math.max(0, Math.min(1, Number(raw) <= 1 ? Number(raw) : Number(raw) / 100)) : null;
    const y = norm === null ? null : padT + plotH * (1 - norm);
    return { x, y, norm, pt };
  });

  // Polyline segments broken at null accuracy points (matching Android rule)
  let seg = [];
  const flushSeg = () => {
    if (seg.length >= 2) {
      const poly = document.createElementNS(SVG_NS, 'polyline');
      poly.setAttribute('fill', 'none');
      poly.setAttribute('stroke', 'var(--primary)');
      poly.setAttribute('stroke-width', '2.5');
      poly.setAttribute('stroke-linecap', 'round');
      poly.setAttribute('stroke-linejoin', 'round');
      poly.setAttribute('points', seg.map((c) => `${c.x.toFixed(1)},${c.y.toFixed(1)}`).join(' '));
      svg.appendChild(poly);
    }
    seg = [];
  };
  for (const c of coords) {
    if (c.y === null) flushSeg();
    else seg.push(c);
  }
  flushSeg();

  for (const c of coords) {
    const dateLabel = formatShortDate(c.pt?.submittedAt);
    if (dateLabel) {
      const tx = document.createElementNS(SVG_NS, 'text');
      tx.setAttribute('x', c.x.toFixed(1));
      tx.setAttribute('y', String(height - 6));
      tx.setAttribute('text-anchor', 'middle');
      tx.setAttribute('font-size', '10');
      tx.setAttribute('fill', 'var(--text-secondary)');
      tx.textContent = dateLabel;
      svg.appendChild(tx);
    }
    if (c.y !== null) {
      const dot = document.createElementNS(SVG_NS, 'circle');
      dot.setAttribute('cx', c.x.toFixed(1));
      dot.setAttribute('cy', c.y.toFixed(1));
      dot.setAttribute('r', '4');
      dot.setAttribute('fill', 'var(--primary)');
      dot.setAttribute('stroke', 'var(--surface)');
      dot.setAttribute('stroke-width', '2');
      const title = document.createElementNS(SVG_NS, 'title');
      title.textContent = `${c.pt?.bankName || ''} ${Math.round(c.norm * 100)}%`;
      dot.appendChild(title);
      svg.appendChild(dot);
    }
  }

  return h('section', { className: 'exam-card' },
    h('div', { className: 'exam-section-head' },
      h('h3', { className: 'exam-section-title' }, '近期正确率趋势'),
      h('span', { className: 'exam-section-hint' }, `最近 ${safePoints.length} 场`),
    ),
    svg,
  );
}

/* ── Data Loading Helpers ──────────────────────────────────────── */

async function fetchExamSetup(ctx, bankId, force = false) {
  const { state, api } = ctx;
  const exam = state.exam;
  if (bankId === null || bankId === undefined || bankId === '') return;
  const key = String(bankId);
  if (!force && pendingSetupKey === key) return;
  pendingSetupKey = key;
  exam.loading = true;
  exam.error = '';
  exam.bankId = bankId;
  if (state.route === 'exam') ctx.rerender();

  try {
    const res = await api.getExamSetup(bankId);
    if (String(state.activeBankId) !== key) return;
    exam.setup = res || null;
    exam.bankId = bankId;
    exam.draftSummary = res?.activeDraft || null;
    const avail = res?.available || {};
    exam.formConfig = buildDefaultExamConfig(avail, res?.defaultConfig);
    exam.activePreset = null;
    if (typeof ctx.refreshShellChrome === 'function') ctx.refreshShellChrome();
  } catch (err) {
    if (String(state.activeBankId) === key) {
      exam.error = err?.message || '加载模拟考试配置失败';
    }
  } finally {
    if (pendingSetupKey === key) pendingSetupKey = null;
    exam.loading = false;
    if (state.route === 'exam') ctx.rerender();
  }
}

async function fetchExamHistory(ctx, force = false) {
  const { state, api } = ctx;
  const exam = state.exam;
  if (!force && pendingHistoryFetch) return;
  pendingHistoryFetch = true;
  exam.historyLoading = true;
  exam.historyError = '';
  if (state.route === 'exam') ctx.rerender();

  try {
    const res = await api.getExamHistory();
    exam.history = Array.isArray(res?.entries) ? res.entries : [];
    exam.accuracyPoints = Array.isArray(res?.accuracyPoints) ? res.accuracyPoints : [];
  } catch (err) {
    exam.historyError = err?.message || '读取模考历史失败';
  } finally {
    pendingHistoryFetch = false;
    exam.historyLoading = false;
    if (state.route === 'exam') ctx.rerender();
  }
}

async function fetchExamHistoryDetail(ctx, sessionId) {
  const { state, api } = ctx;
  const exam = state.exam;
  const key = String(sessionId);
  if (pendingDetailKey === key) return;
  pendingDetailKey = key;
  exam.historyDetailLoading = true;
  if (state.route === 'exam-result') ctx.rerender();

  try {
    const detail = await api.getExamHistoryDetail(sessionId);
    exam.historyDetail = detail;
    exam.currentResult = detail;
    lastResultSourceSessionId = detail?.sessionId ?? sessionId;
  } catch (err) {
    if (typeof ctx.toast === 'function') {
      ctx.toast(err?.message || '读取模考详情失败', 'error');
    }
  } finally {
    if (pendingDetailKey === key) pendingDetailKey = null;
    exam.historyDetailLoading = false;
    if (state.route === 'exam-result') ctx.rerender();
  }
}

async function fetchExamPaperReview(ctx, sessionId, force = false) {
  const { state, api } = ctx;
  const exam = state.exam;
  const key = String(sessionId);
  if (!force && pendingReviewKey === key) return;
  pendingReviewKey = key;
  exam.reviewSessionId = sessionId;
  exam.reviewLoading = true;
  exam.reviewError = '';
  if (state.route === 'exam-review') ctx.rerender();

  try {
    const res = await api.getExamPaperReview(sessionId);
    if (String(exam.reviewSessionId) !== key) return;
    exam.review = res || null;
  } catch (err) {
    if (String(exam.reviewSessionId) === key) {
      exam.review = null;
      exam.reviewError = err?.message || '原卷快照读取失败或不存在';
    }
  } finally {
    if (pendingReviewKey === key) pendingReviewKey = null;
    exam.reviewLoading = false;
    if (state.route === 'exam-review') ctx.rerender();
  }
}

/* ── View 1: Exam Hub (#/exam) ─────────────────────────────────── */

function renderDraftBanner(draft, ctx) {
  const { state, api } = ctx;
  const exam = state.exam;
  const qCount = Number(draft.questionCount ?? draft.totalQuestions ?? 0);
  const ansCount = Number(draft.answeredCount ?? 0);
  const flagCount = Number(draft.flaggedCount ?? 0);
  const expired = Boolean(draft.expired);
  const remText = draft.remainingMillis !== undefined && draft.remainingMillis !== null
    ? formatRemainingMillis(draft.remainingMillis)
    : (draft.startedAt && draft.durationMinutes
      ? formatRemainingMillis(Number(draft.startedAt) + Number(draft.durationMinutes) * 60000 - Date.now())
      : '—');

  async function handleResume() {
    if (exam.starting || exam.discarding) return;
    exam.starting = true;
    ctx.rerender();
    try {
      const res = await api.getExamDraft(draft.bankId ?? state.activeBankId);
      const payload = res?.draft;
      if (!payload || !Array.isArray(payload.questions) || payload.questions.length === 0) {
        ctx.toast('该考试草稿已不存在或已交卷', 'error');
        await fetchExamSetup(ctx, state.activeBankId, true);
        return;
      }
      if (typeof ctx.enterExamQuiz === 'function') {
        ctx.enterExamQuiz(payload, []);
      } else {
        ctx.toast('答题视图未就绪', 'error');
      }
    } catch (err) {
      ctx.toast(err?.message || '无法恢复考试', 'error');
    } finally {
      exam.starting = false;
      if (state.route === 'exam') ctx.rerender();
    }
  }

  function handleDiscard() {
    openConfirmModal({
      title: '放弃本场考试？',
      message: '未交卷的作答记录将被永久删除，无法恢复。确定放弃吗？',
      confirmLabel: '放弃本场',
      danger: true,
      onConfirm: async () => {
        exam.discarding = true;
        try {
          await api.discardExamDraft(draft.draftId, draft.revision);
          exam.draftSummary = null;
          if (exam.setup) exam.setup.activeDraft = null;
          if (typeof ctx.toast === 'function') ctx.toast('已放弃未完成的考试', 'success');
          if (typeof ctx.refreshShellChrome === 'function') ctx.refreshShellChrome();
          await fetchExamSetup(ctx, state.activeBankId, true);
        } catch (err) {
          if (err?.status === 409) {
            if (typeof ctx.toast === 'function') {
              ctx.toast('手机端已有更新的考试进度，正在刷新', 'warning');
            }
            if (typeof ctx.refreshShellChrome === 'function') ctx.refreshShellChrome();
            await fetchExamSetup(ctx, state.activeBankId, true);
            return;
          }
          if (typeof ctx.toast === 'function') ctx.toast(err?.message || '放弃失败，请重试', 'error');
          throw err;
        } finally {
          exam.discarding = false;
          if (state.route === 'exam') ctx.rerender();
        }
      },
    });
  }

  return h('section', { className: 'exam-draft-banner', role: 'region', 'aria-label': '未完成的考试' },
    h('div', { className: 'exam-draft-info' },
      h('div', { className: 'exam-draft-eyebrow' }, expired ? '考试已到期 · 待交卷' : '未完成的考试'),
      h('div', { className: 'exam-draft-title' },
        draft.bankName ? `${draft.bankName} · 第 ${Number(draft.currentIndex ?? 0) + 1}/${qCount || '—'} 题` : `共 ${qCount || '—'} 题`,
      ),
      h('div', { className: 'exam-draft-meta' },
        `已答 ${ansCount}/${qCount} 题 · 标疑 ${flagCount} 题 · 剩余 ${remText}`,
      ),
    ),
    h('div', { className: 'exam-draft-actions' },
      h('button', {
        type: 'button',
        className: 'btn btn-secondary',
        disabled: exam.starting || exam.discarding,
        onClick: handleDiscard,
      }, '放弃本场'),
      h('button', {
        type: 'button',
        className: 'btn btn-primary',
        disabled: exam.starting || exam.discarding,
        onClick: handleResume,
      },
      icon('play', { size: 15, filled: true }),
      exam.starting ? '正在进入…' : '继续考试',
      ),
    ),
  );
}

function renderSetupSection(ctx) {
  const { state, api } = ctx;
  const exam = state.exam;
  const setup = exam.setup;
  const avail = setup?.available || {};
  const draft = setup?.activeDraft || exam.draftSummary || null;
  const config = exam.formConfig || buildDefaultExamConfig(avail, setup?.defaultConfig);
  exam.formConfig = config;

  const totalEligible = QUESTION_DISPLAY_TYPES.reduce((sum, t) => sum + Math.max(0, Number(avail[t] ?? 0)), 0);
  if (totalEligible === 0) {
    return h('div', { className: 'exam-card' },
      h('div', { className: 'empty-card' },
        icon('book', { size: 32, className: 'empty-icon' }),
        h('div', { className: 'empty-title' }, '当前题库暂无可组卷题目'),
        h('div', { className: 'empty-sub' }, '请先在手机端完善题目或切换其他题库'),
        h('button', {
          type: 'button',
          className: 'btn btn-secondary',
          onClick: () => ctx.openBankPicker(),
        }, '切换题库'),
      ),
    );
  }

  const totals = computeExamTotals(config);
  const validation = validateExamConfig(config, avail);

  function updateField(patch, keepPreset = false) {
    exam.formConfig = { ...config, ...patch };
    if (!keepPreset) exam.activePreset = null;
    ctx.rerender();
  }

  // Presets card
  const presetCard = h('section', { className: 'exam-card' },
    h('div', { className: 'exam-section-head' },
      h('h2', { className: 'exam-section-title' }, '快捷方案'),
      h('span', { className: 'exam-section-hint' }, `可抽取 ${totalEligible} 题 · 错题 ${Number(setup?.wrongCount ?? 0)} · 未做 ${Number(setup?.unansweredCount ?? 0)}`),
    ),
    h('div', { className: 'exam-preset-row' },
      ...EXAM_PRESETS.map((preset) => {
        const cap = Math.min(preset.maxQuestions, totalEligible);
        const isActive = exam.activePreset === preset.id;
        return h('button', {
          type: 'button',
          className: `exam-preset-chip${isActive ? ' is-active' : ''}`,
          'aria-pressed': String(isActive),
          onClick: () => {
            exam.formConfig = applyPresetToConfig(config, avail, preset);
            exam.activePreset = preset.id;
            ctx.rerender();
          },
        }, `${preset.label}（${cap}题 / ${preset.durationMinutes}分）`);
      }),
    ),
  );

  // Type count & points card
  const typeRows = QUESTION_DISPLAY_TYPES.map((t) => {
    const { countKey, pointsKey } = TYPE_KEY_MAP[t];
    const typeAvail = Math.max(0, Math.floor(Number(avail[t] ?? 0)));
    const disabled = typeAvail === 0;
    const countErr = Boolean(validation.fieldErrors[countKey]);
    const ptsErr = Boolean(validation.fieldErrors[pointsKey]);

    return h('div', {
      className: `exam-type-row${t === 'X_PAIR' ? ' is-xpair' : ''}${disabled ? ' is-disabled' : ''}`,
    },
    h('div', { className: 'exam-type-info' },
      h('div', { className: 'exam-type-name' }, TYPE_LABELS[t] || t),
      h('div', { className: 'exam-type-avail' }, disabled ? '暂无可用题目' : `可用 ${typeAvail} 题`),
    ),
    h('div', { className: 'exam-type-controls' },
      h('label', { className: 'exam-num-field' },
        h('span', { className: 'exam-num-label' }, '题量'),
        h('input', {
          type: 'number',
          className: 'exam-num-input',
          min: '0',
          max: String(typeAvail),
          step: '1',
          disabled,
          value: String(config[countKey] ?? 0),
          'aria-label': `${TYPE_SHORT_LABELS[t]}题量`,
          'aria-invalid': countErr ? 'true' : undefined,
          onChange: (e) => {
            const raw = e.target.value.trim();
            updateField({ [countKey]: raw === '' ? '' : Number(raw) });
          },
        }),
      ),
      h('label', { className: 'exam-num-field' },
        h('span', { className: 'exam-num-label' }, '分值'),
        h('input', {
          type: 'number',
          className: 'exam-num-input',
          min: '0.5',
          max: '10',
          step: '0.5',
          disabled,
          value: String(config[pointsKey] ?? 2),
          'aria-label': `${TYPE_SHORT_LABELS[t]}每题分值`,
          'aria-invalid': ptsErr ? 'true' : undefined,
          onChange: (e) => {
            const raw = e.target.value.trim();
            updateField({ [pointsKey]: raw === '' ? '' : Number(raw) });
          },
        }),
      ),
    ),
    );
  });

  const typesCard = h('section', { className: 'exam-card' },
    h('div', { className: 'exam-section-head' },
      h('h2', { className: 'exam-section-title' }, '题型与分值'),
      h('span', { className: 'exam-section-hint' }, `共 ${totals.totalQuestions} 题 · 满分 ${formatScore(totals.totalPoints)} 分`),
    ),
    h('div', { className: 'exam-type-grid' }, ...typeRows),
  );

  // Duration & pass score card
  const optionsCard = h('section', { className: 'exam-card' },
    h('div', { className: 'exam-section-head' },
      h('h2', { className: 'exam-section-title' }, '时间与及格线'),
    ),
    h('div', { className: 'exam-options-grid' },
      h('div', { className: 'exam-field-card' },
        h('div', { className: 'exam-field-label' }, '考试时长'),
        h('div', { className: 'exam-field-row' },
          h('button', {
            type: 'button',
            className: 'btn btn-secondary btn-sm',
            'aria-label': '减少 5 分钟',
            disabled: Number(config.durationMinutes) <= 5,
            onClick: () => updateField({ durationMinutes: Math.max(5, Number(config.durationMinutes) - 5) }),
          }, '−'),
          h('input', {
            type: 'number',
            className: 'exam-num-input',
            min: '5',
            max: '240',
            step: '5',
            value: String(config.durationMinutes ?? 60),
            'aria-label': '考试时长（分钟）',
            onChange: (e) => updateField({ durationMinutes: Number(e.target.value) }),
          }),
          h('span', { className: 'exam-field-unit' }, '分钟'),
          h('button', {
            type: 'button',
            className: 'btn btn-secondary btn-sm',
            'aria-label': '增加 5 分钟',
            disabled: Number(config.durationMinutes) >= 240,
            onClick: () => updateField({ durationMinutes: Math.min(240, Number(config.durationMinutes) + 5) }),
          }, '+'),
        ),
        h('div', { className: 'exam-field-hint' }, '范围 5～240 分钟'),
      ),
      h('div', { className: 'exam-field-card' },
        h('div', { className: 'exam-field-label' }, '及格分数线'),
        h('div', { className: 'exam-field-row' },
          h('input', {
            type: 'number',
            className: 'exam-num-input',
            min: '0',
            max: String(Math.max(0, totals.totalPoints)),
            step: '0.5',
            value: String(config.passScore ?? 0),
            'aria-label': '及格分数',
            onChange: (e) => {
              const raw = e.target.value.trim();
              updateField({ passScore: raw === '' ? '' : Number(raw) });
            },
          }),
          h('span', { className: 'exam-field-unit' }, '分'),
          h('button', {
            type: 'button',
            className: 'btn btn-ghost btn-sm',
            disabled: totals.totalPoints <= 0,
            onClick: () => updateField({ passScore: Math.round(totals.totalPoints * 0.6) }),
          }, '按60%'),
        ),
        h('div', { className: 'exam-field-hint' }, `当前满分 ${formatScore(totals.totalPoints)} 分`),
      ),
    ),
  );

  // Switches & MultiSelectRule card
  const makeSwitchRow = (title, desc, checked, onChange) =>
    h('label', { className: 'exam-switch-row' },
      h('div', { className: 'exam-switch-text' },
        h('span', { className: 'exam-switch-title' }, title),
        h('span', { className: 'exam-switch-desc' }, desc),
      ),
      h('input', {
        type: 'checkbox',
        checked: Boolean(checked),
        onChange: (e) => onChange(Boolean(e.target.checked)),
      }),
    );

  const rulesCard = h('section', { className: 'exam-card' },
    h('div', { className: 'exam-section-head' },
      h('h2', { className: 'exam-section-title' }, '组卷与判分规则'),
    ),
    h('div', { className: 'exam-switch-grid' },
      makeSwitchRow('选项乱序', '打乱单选/多选选项顺序，X型配对同组保持一致', config.shuffleOptions, (v) => updateField({ shuffleOptions: v })),
      makeSwitchRow('错题优先', '优先抽取历史答错的题目', config.wrongFirst, (v) => updateField({ wrongFirst: v })),
      makeSwitchRow('未做优先', '优先抽取尚未练习过的题目', config.unansweredFirst, (v) => updateField({ unansweredFirst: v })),
      makeSwitchRow('答后立即显示答案', '提交单题后显示解析及 AI 助教', config.showAnswerAfterAnswer, (v) => updateField({ showAnswerAfterAnswer: v })),
    ),
    h('div', { className: 'exam-section-head', style: { marginTop: '14px' } },
      h('span', { className: 'exam-field-label' }, '多选题计分规则'),
    ),
    h('div', { className: 'chip-group' },
      ...MULTI_SELECT_RULES.map((rule) => h('button', {
        type: 'button',
        className: `filter-chip${config.multiSelectRule === rule.value ? ' is-active' : ''}`,
        'aria-pressed': String(config.multiSelectRule === rule.value),
        onClick: () => updateField({ multiSelectRule: rule.value }),
      }, rule.label)),
    ),
  );

  // Start handler
  async function handleStartExam() {
    if (exam.starting || draft || !validation.valid) return;
    exam.starting = true;
    ctx.rerender();
    try {
      const apiCfg = buildApiExamConfig(config);
      const res = await api.startExam(state.activeBankId, apiCfg);
      const warnings = Array.isArray(res?.warnings) ? res.warnings : [];
      if (warnings.length > 0 && typeof ctx.toast === 'function') {
        ctx.toast(warnings.join('；'), 'info');
      }
      if (res?.draft && typeof ctx.enterExamQuiz === 'function') {
        exam.draftSummary = {
          draftId: res.draft.draftId,
          bankId: res.draft.bankId,
          bankName: res.draft.bankName,
          questionCount: res.draft.questions?.length ?? 0,
          answeredCount: 0,
          flaggedCount: 0,
          currentIndex: 0,
          startedAt: res.draft.startedAt,
          durationMinutes: apiCfg.durationMinutes,
          revision: res.draft.revision,
        };
        if (typeof ctx.refreshShellChrome === 'function') ctx.refreshShellChrome();
        ctx.enterExamQuiz(res.draft, warnings);
      } else {
        throw new Error('服务端未返回有效试卷');
      }
    } catch (err) {
      if (err?.status === 409 && err?.code === 'ACTIVE_DRAFT_EXISTS') {
        ctx.toast('当前题库已有一场未完成的考试，请先继续或放弃', 'error');
        await fetchExamSetup(ctx, state.activeBankId, true);
      } else {
        ctx.toast(err?.message || '组卷失败，请检查配置后重试', 'error');
      }
    } finally {
      exam.starting = false;
      if (state.route === 'exam') ctx.rerender();
    }
  }

  const noticeNodes = [];
  if (!validation.valid) {
    noticeNodes.push(
      h('div', { className: 'exam-error-box', role: 'alert' }, validation.messages[0]),
    );
  }
  if (draft) {
    noticeNodes.push(
      h('div', { className: 'exam-warning-box' }, '当前题库已有未完成的考试，请先在上方继续或放弃该场次后再开始新考试。'),
    );
  }

  const summaryBar = h('section', { className: 'exam-summary-bar' },
    h('div', { className: 'exam-summary-stats' },
      h('div', { className: 'exam-summary-item' },
        h('span', { className: 'exam-summary-value' }, String(totals.totalQuestions)),
        h('span', { className: 'exam-summary-label' }, '总题数'),
      ),
      h('div', { className: 'exam-summary-item' },
        h('span', { className: 'exam-summary-value' }, formatScore(totals.totalPoints)),
        h('span', { className: 'exam-summary-label' }, '试卷满分'),
      ),
      h('div', { className: 'exam-summary-item' },
        h('span', { className: 'exam-summary-value' }, `${config.durationMinutes}分`),
        h('span', { className: 'exam-summary-label' }, '考试时长'),
      ),
      h('div', { className: 'exam-summary-item' },
        h('span', { className: 'exam-summary-value' }, formatScore(config.passScore)),
        h('span', { className: 'exam-summary-label' }, '及格分'),
      ),
    ),
    h('div', { className: 'exam-summary-actions' },
      h('button', {
        type: 'button',
        className: 'btn btn-primary exam-start-btn',
        disabled: exam.starting || Boolean(draft) || !validation.valid,
        onClick: handleStartExam,
      },
      icon('play', { size: 16, filled: true }),
      exam.starting ? '正在组卷…' : '开始考试',
      ),
    ),
  );

  return h('div', { className: 'exam-setup-wrap', style: { display: 'flex', flexDirection: 'column', gap: '16px' } },
    presetCard,
    typesCard,
    optionsCard,
    rulesCard,
    ...noticeNodes,
    summaryBar,
  );
}

function renderHistorySection(ctx) {
  const { state, api } = ctx;
  const exam = state.exam;

  if (exam.historyLoading && exam.history.length === 0) {
    return h('div', { className: 'exam-card' },
      h('div', { className: 'empty-card' },
        h('div', { className: 'boot-spinner', 'aria-hidden': 'true' }),
        h('div', { className: 'empty-sub' }, '正在载入模考历史…'),
      ),
    );
  }

  if (exam.historyError && exam.history.length === 0) {
    return h('div', { className: 'exam-card' },
      h('div', { className: 'empty-card' },
        icon('alert', { size: 28, className: 'empty-icon' }),
        h('div', { className: 'empty-title' }, exam.historyError),
        h('button', {
          type: 'button',
          className: 'btn btn-primary',
          onClick: () => fetchExamHistory(ctx, true),
        }, icon('refresh', { size: 15 }), '重试'),
      ),
    );
  }

  const entries = Array.isArray(exam.history) ? exam.history : [];
  if (entries.length === 0) {
    return h('div', { className: 'exam-card' },
      h('div', { className: 'empty-card' },
        icon('history', { size: 32, className: 'empty-icon' }),
        h('div', { className: 'empty-title' }, '还没有模考记录'),
        h('div', { className: 'empty-sub' }, '完成一场模拟考试并交卷后，成绩与原卷快照将保存在这里'),
        h('button', {
          type: 'button',
          className: 'btn btn-primary',
          onClick: () => {
            exam.tab = 'setup';
            ctx.rerender();
          },
        }, '去组卷开考'),
      ),
    );
  }

  function handleClearAll() {
    openConfirmModal({
      title: '清空全部模考历史？',
      message: '将删除所有已交卷的模考成绩和原卷快照，操作不可撤销。',
      confirmLabel: '全部清空',
      danger: true,
      onConfirm: async () => {
        try {
          await api.clearExamHistory();
          exam.history = [];
          exam.accuracyPoints = [];
          if (typeof ctx.toast === 'function') ctx.toast('已清空模考历史', 'success');
          if (state.route === 'exam') ctx.rerender();
        } catch (err) {
          if (typeof ctx.toast === 'function') ctx.toast(err?.message || '清空失败', 'error');
          throw err;
        }
      },
    });
  }

  function handleDeleteOne(entry) {
    openConfirmModal({
      title: '删除这条模考记录？',
      message: `将删除「${entry.bankName || '模拟考试'}」的成绩和原卷快照，不可撤销。`,
      confirmLabel: '删除',
      danger: true,
      onConfirm: async () => {
        try {
          await api.deleteExamHistory(entry.sessionId);
          exam.history = exam.history.filter((e) => String(e.sessionId) !== String(entry.sessionId));
          if (Array.isArray(exam.accuracyPoints)) {
            exam.accuracyPoints = exam.accuracyPoints.filter((p) => String(p.sessionId) !== String(entry.sessionId));
          }
          if (typeof ctx.toast === 'function') ctx.toast('已删除记录', 'success');
          if (state.route === 'exam') ctx.rerender();
        } catch (err) {
          if (typeof ctx.toast === 'function') ctx.toast(err?.message || '删除失败', 'error');
          throw err;
        }
      },
    });
  }

  async function handleOpenDetail(entry) {
    exam.currentResult = null;
    lastResultSourceSessionId = entry.sessionId;
    ctx.navigate('exam-result', { sessionId: entry.sessionId });
    await fetchExamHistoryDetail(ctx, entry.sessionId);
  }

  const trendChart = createAccuracyTrendChart(exam.accuracyPoints || []);

  const toolbar = h('div', { className: 'exam-history-toolbar' },
    h('span', { className: 'exam-section-hint' }, `共 ${entries.length} 条记录`),
    h('div', { style: { display: 'flex', gap: '8px' } },
      h('button', {
        type: 'button',
        className: 'btn btn-secondary btn-sm',
        onClick: () => fetchExamHistory(ctx, true),
      }, icon('refresh', { size: 14 }), '刷新'),
      h('button', {
        type: 'button',
        className: 'btn btn-ghost btn-sm is-danger',
        onClick: handleClearAll,
      }, icon('trash', { size: 14 }), '清空'),
    ),
  );

  const list = h('div', { className: 'exam-history-list' },
    ...entries.map((entry) => {
      const passedClass = entry.passed === true ? ' is-passed' : entry.passed === false ? ' is-failed' : '';
      return h('article', { className: `exam-history-card${passedClass}` },
        h('div', { className: 'exam-history-score-box' },
          h('span', { className: 'exam-history-score' }, formatScore(entry.score)),
          h('span', { className: 'exam-history-total' }, Number(entry.maxScore) > 0 ? `/ ${formatScore(entry.maxScore)}` : '分'),
        ),
        h('div', { className: 'exam-history-main' },
          h('div', { className: 'exam-history-title-row' },
            h('span', { className: 'exam-history-title' }, entry.bankName || '模拟考试'),
            entry.passed === true
              ? h('span', { className: 'exam-status-badge is-passed' }, '及格')
              : entry.passed === false
                ? h('span', { className: 'exam-status-badge is-failed' }, '未及格')
                : null,
          ),
          h('div', { className: 'exam-history-meta' },
            `交卷 ${formatDateTime(entry.submittedAt)} · 正确率 ${formatAccuracy(entry.accuracy)}`,
          ),
        ),
        h('div', { className: 'exam-history-actions' },
          h('button', {
            type: 'button',
            className: 'btn btn-secondary btn-sm',
            onClick: () => handleOpenDetail(entry),
          }, '详情'),
          h('button', {
            type: 'button',
            className: 'btn btn-secondary btn-sm',
            onClick: () => {
              exam.reviewFilter = 'all';
              ctx.navigate('exam-review', { sessionId: entry.sessionId });
            },
          }, '回看原卷'),
          h('button', {
            type: 'button',
            className: 'icon-btn icon-btn--sm',
            title: '删除记录',
            'aria-label': '删除记录',
            onClick: () => handleDeleteOne(entry),
          }, icon('trash', { size: 15 })),
        ),
      );
    }),
  );

  return h('div', { style: { display: 'flex', flexDirection: 'column', gap: '14px' } },
    trendChart,
    toolbar,
    list,
  );
}

export function renderExamHub(root, ctx) {
  const { state } = ctx;
  const exam = state.exam;
  clearChildren(root);

  const activeBank = state.banks.find((b) => String(b.id) === String(state.activeBankId)) || null;
  const page = h('div', { className: 'exam-page' });

  // Trigger lazy data fetch on mount or bank switch
  if (activeBank) {
    const bankChanged = String(exam.bankId) !== String(activeBank.id);
    if (bankChanged) {
      exam.setup = null;
      exam.draftSummary = null;
      exam.formConfig = null;
      exam.error = '';
      exam.bankId = activeBank.id;
    }
    const setupMatches = Boolean(exam.setup && String(exam.bankId) === String(activeBank.id));
    if (!setupMatches && !exam.loading && !exam.error) {
      Promise.resolve().then(() => fetchExamSetup(ctx, activeBank.id));
    }
    if (exam.tab === 'history' && !exam.historyLoading && exam.history.length === 0 && !exam.historyError && !pendingHistoryFetch) {
      Promise.resolve().then(() => fetchExamHistory(ctx));
    }
  }

  const header = h('header', { className: 'exam-header' },
    h('div', { className: 'exam-header-title-wrap' },
      h('h1', { className: 'exam-title' }, '模拟考试'),
      h('div', { className: 'exam-subtitle' },
        activeBank ? `当前题库：${activeBank.name}` : '请先选择一个题库',
      ),
    ),
    h('div', { className: 'exam-header-actions' },
      h('div', { className: 'exam-tabs', role: 'tablist', 'aria-label': '模拟考试视图' },
        h('button', {
          type: 'button',
          role: 'tab',
          'aria-selected': String(exam.tab !== 'history'),
          className: `exam-tab-btn${exam.tab !== 'history' ? ' is-active' : ''}`,
          onClick: () => {
            exam.tab = 'setup';
            ctx.rerender();
          },
        }, '组卷开考'),
        h('button', {
          type: 'button',
          role: 'tab',
          'aria-selected': String(exam.tab === 'history'),
          className: `exam-tab-btn${exam.tab === 'history' ? ' is-active' : ''}`,
          onClick: () => {
            exam.tab = 'history';
            fetchExamHistory(ctx, exam.history.length === 0);
            ctx.rerender();
          },
        }, exam.history.length > 0 ? `历史记录 (${exam.history.length})` : '历史记录'),
      ),
    ),
  );
  page.appendChild(header);

  if (!activeBank) {
    page.appendChild(
      h('div', { className: 'empty-card' },
        icon('book', { size: 32, className: 'empty-icon' }),
        h('div', { className: 'empty-title' }, '手机端还没有可用题库'),
        h('div', { className: 'empty-sub' }, '请先在手机端导入题库后刷新'),
      ),
    );
    root.appendChild(page);
    return;
  }

  // Active draft banner (bank-scoped)
  const draft = (String(exam.bankId) === String(activeBank.id))
    ? (exam.setup?.activeDraft || exam.draftSummary)
    : null;
  if (draft && draft.draftId && exam.tab !== 'history') {
    page.appendChild(renderDraftBanner(draft, ctx));
  }

  const setupMatches = Boolean(activeBank && exam.setup && String(exam.bankId) === String(activeBank.id));
  if (exam.tab === 'history') {
    page.appendChild(renderHistorySection(ctx));
  } else if (exam.loading && !setupMatches) {
    page.appendChild(
      h('div', { className: 'empty-card' },
        h('div', { className: 'boot-spinner', 'aria-hidden': 'true' }),
        h('div', { className: 'empty-sub' }, '正在准备组卷信息…'),
      ),
    );
  } else if (exam.error && !setupMatches) {
    page.appendChild(
      h('div', { className: 'empty-card' },
        icon('alert', { size: 28, className: 'empty-icon' }),
        h('div', { className: 'empty-title' }, exam.error),
        h('button', {
          type: 'button',
          className: 'btn btn-primary',
          onClick: () => fetchExamSetup(ctx, activeBank.id, true),
        }, icon('refresh', { size: 15 }), '重试'),
      ),
    );
  } else if (setupMatches) {
    page.appendChild(renderSetupSection(ctx));
  } else {
    page.appendChild(
      h('div', { className: 'empty-card' },
        h('div', { className: 'boot-spinner', 'aria-hidden': 'true' }),
        h('div', { className: 'empty-sub' }, '正在准备组卷信息…'),
      ),
    );
  }

  root.appendChild(page);
}

/* ── View 2: Exam Result (#/exam/result) ───────────────────────── */

function readRouteParam(routeParams, key) {
  if (!routeParams) return null;
  if (typeof routeParams.get === 'function') return routeParams.get(key);
  if (typeof routeParams === 'object' && routeParams[key] !== undefined && routeParams[key] !== null && routeParams[key] !== '') {
    return String(routeParams[key]);
  }
  return null;
}

export function renderExamResult(root, ctx) {
  const { state } = ctx;
  const exam = state.exam;
  clearChildren(root);

  const page = h('div', { className: 'exam-result-page' });

  // Support deep link #/exam/result?sessionId=123
  const paramSessionId = readRouteParam(ctx.routeParams, 'sessionId');
  if (!exam.currentResult && paramSessionId && !exam.historyDetailLoading) {
    Promise.resolve().then(() => fetchExamHistoryDetail(ctx, paramSessionId));
  }

  if (exam.historyDetailLoading && !exam.currentResult) {
    page.appendChild(
      h('div', { className: 'empty-card' },
        h('div', { className: 'boot-spinner', 'aria-hidden': 'true' }),
        h('div', { className: 'empty-sub' }, '正在载入考试成绩…'),
      ),
    );
    root.appendChild(page);
    return;
  }

  const res = exam.currentResult;
  if (!res) {
    page.appendChild(
      h('div', { className: 'empty-card' },
        icon('award', { size: 32, className: 'empty-icon' }),
        h('div', { className: 'empty-title' }, '暂无可展示的考试成绩'),
        h('div', { className: 'empty-sub' }, '请先完成一场模拟考试，或从历史记录中查看详情'),
        h('div', { style: { display: 'flex', gap: '10px', flexWrap: 'wrap', justifyContent: 'center' } },
          h('button', {
            type: 'button',
            className: 'btn btn-secondary',
            onClick: () => {
              exam.tab = 'history';
              ctx.navigate('exam');
            },
          }, '查看历史记录'),
          h('button', {
            type: 'button',
            className: 'btn btn-primary',
            onClick: () => {
              exam.tab = 'setup';
              ctx.navigate('exam');
            },
          }, '返回模拟考试'),
        ),
      ),
    );
    root.appendChild(page);
    return;
  }

  const score = res.totalScore ?? res.score;
  const maxScore = res.maxScore ?? res.totalPoints;
  const passed = res.passed === true ? true : res.passed === false ? false : null;
  const correctCount = Number(res.correctCount ?? 0);
  const wrongCount = Number(res.wrongCount ?? 0);
  const unansweredCount = Number(res.unansweredCount ?? 0);
  const hasPaper = res.hasPaper !== false && Boolean(res.sessionId);
  const warnings = Array.isArray(res.warnings) ? res.warnings : [];
  const breakdown = Array.isArray(res.sectionBreakdown) ? res.sectionBreakdown : [];
  lastResultSourceSessionId = res.sessionId ?? lastResultSourceSessionId;

  const heroClass = `exam-result-hero${passed === true ? ' is-passed' : passed === false ? ' is-failed' : ''}`;
  const badgeText = passed === true ? '考试通过' : passed === false ? '未达及格线' : '已交卷';
  const subParts = [];
  if (res.submittedAt) subParts.push(`交卷 ${formatDateTime(res.submittedAt)}`);
  if (res.durationSeconds !== null && res.durationSeconds !== undefined) {
    subParts.push(`用时 ${formatDurationText(res.durationSeconds)}`);
  }
  if (res.passScore !== null && res.passScore !== undefined) {
    subParts.push(`及格线 ${formatScore(res.passScore)} 分`);
  }
  if (res.autoSubmitted) subParts.push('时间到自动交卷');

  const hero = h('section', { className: heroClass },
    createScoreRing(score, maxScore, passed),
    h('div', { className: 'exam-result-info' },
      h('span', { className: 'exam-result-badge' }, badgeText),
      h('h1', { className: 'exam-result-title' }, res.bankName || '模拟考试成绩'),
      h('div', { className: 'exam-result-sub' }, subParts.join(' · ')),
      h('div', { className: 'exam-result-kpis' },
        h('div', { className: 'exam-result-kpi' },
          h('span', { className: 'exam-result-kpi-val' }, String(correctCount)),
          h('span', { className: 'exam-result-kpi-lbl' }, '答对'),
        ),
        h('div', { className: 'exam-result-kpi' },
          h('span', { className: 'exam-result-kpi-val' }, String(wrongCount)),
          h('span', { className: 'exam-result-kpi-lbl' }, '答错'),
        ),
        h('div', { className: 'exam-result-kpi' },
          h('span', { className: 'exam-result-kpi-val' }, String(unansweredCount)),
          h('span', { className: 'exam-result-kpi-lbl' }, '未答'),
        ),
        h('div', { className: 'exam-result-kpi' },
          h('span', { className: 'exam-result-kpi-val' }, formatAccuracy(res.accuracy)),
          h('span', { className: 'exam-result-kpi-lbl' }, '正确率'),
        ),
      ),
      h('div', { className: 'exam-result-actions' },
        hasPaper
          ? h('button', {
            type: 'button',
            className: 'btn btn-primary',
            onClick: () => {
              exam.reviewFilter = 'all';
              ctx.navigate('exam-review', { sessionId: res.sessionId });
            },
          }, icon('fileText', { size: 15 }), '查看原卷解析')
          : null,
        hasPaper && wrongCount > 0
          ? h('button', {
            type: 'button',
            className: 'btn btn-secondary',
            onClick: () => {
              exam.reviewFilter = 'wrong';
              ctx.navigate('exam-review', { sessionId: res.sessionId });
            },
          }, `只看错题 (${wrongCount})`)
          : null,
        h('button', {
          type: 'button',
          className: 'btn btn-secondary',
          onClick: () => {
            const targetBank = res.bankId && state.banks.some((b) => String(b.id) === String(res.bankId))
              ? res.bankId
              : state.activeBankId;
            if (targetBank !== null && targetBank !== undefined) {
              state.activeBankId = targetBank;
            }
            exam.tab = 'setup';
            ctx.navigate('exam');
            fetchExamSetup(ctx, targetBank, true);
          },
        }, '再考一次'),
        h('button', {
          type: 'button',
          className: 'btn btn-ghost',
          onClick: () => {
            exam.tab = 'history';
            ctx.navigate('exam');
            fetchExamHistory(ctx, true);
          },
        }, '返回模拟考试'),
      ),
    ),
  );
  page.appendChild(hero);

  if (warnings.length > 0) {
    page.appendChild(
      h('section', { className: 'exam-warnings-list', role: 'note' },
        ...warnings.map((w) => h('div', { className: 'exam-warning-item' },
          icon('alert', { size: 15 }),
          h('span', null, String(w)),
        )),
      ),
    );
  }

  if (breakdown.length > 0) {
    const tbody = h('tbody', null,
      ...breakdown.map((row) => h('tr', null,
        h('td', null, row.label || TYPE_LABELS[row.displayType || row.type] || row.displayType || row.type || '—'),
        h('td', null, String(row.total ?? 0)),
        h('td', null, String(row.correct ?? 0)),
        h('td', null, String(row.wrong ?? 0)),
        h('td', null, String(row.unanswered ?? 0)),
        h('td', null, `${formatScore(row.score)} / ${formatScore(row.maxScore)}`),
        h('td', null, formatAccuracy(row.accuracy)),
      )),
    );

    page.appendChild(
      h('section', { className: 'exam-breakdown-card' },
        h('div', { className: 'exam-section-head' },
          h('h2', { className: 'exam-section-title' }, '各题型得分明细'),
        ),
        h('div', { className: 'exam-breakdown-table-wrap' },
          h('table', { className: 'exam-breakdown-table' },
            h('thead', null,
              h('tr', null,
                h('th', null, '题型'),
                h('th', null, '题数'),
                h('th', null, '答对'),
                h('th', null, '答错'),
                h('th', null, '未答'),
                h('th', null, '得分 / 满分'),
                h('th', null, '正确率'),
              ),
            ),
            tbody,
          ),
        ),
      ),
    );
  }

  root.appendChild(page);
}

/* ── View 3: Exam Paper Review (#/exam/review/:sessionId) ──────── */

function renderReviewQuestionCard(q, ctx) {
  const { api } = ctx;
  const displayType = getQuestionDisplayType(q);
  const outcome = String(q.outcome || 'UNANSWERED').toUpperCase();
  const score = Number(q.score ?? 0);
  const maxScore = Number(q.maxScore ?? q.points ?? 0);
  const isPartial = outcome === 'WRONG' && score > 0 && score < maxScore;
  const flagged = Boolean(q.flagged);

  const cardStateClass = outcome === 'CORRECT'
    ? ' is-correct'
    : isPartial
      ? ' is-partial'
      : outcome === 'WRONG'
        ? ' is-wrong'
        : ' is-unanswered';

  const outcomeLabel = outcome === 'CORRECT'
    ? '正确'
    : isPartial
      ? '部分得分'
      : outcome === 'WRONG'
        ? '答错'
        : '未答';
  const badgeClass = outcome === 'CORRECT'
    ? 'is-correct'
    : isPartial
      ? 'is-partial'
      : outcome === 'WRONG'
        ? 'is-wrong'
        : 'is-unanswered';

  const header = h('div', { className: 'exam-review-card-head' },
    h('div', { className: 'exam-review-card-left' },
      h('span', { className: 'exam-review-qnum' }, `第 ${Number(q.index ?? 0) + 1} 题`),
      h('span', { className: `type-chip${displayType === 'X_PAIR' ? ' is-xpair' : ''}` }, TYPE_SHORT_LABELS[displayType] || displayType),
      flagged
        ? h('span', { className: 'exam-status-badge is-flagged' }, icon('flag', { size: 12 }), '标疑')
        : null,
    ),
    h('div', { className: 'exam-review-card-right' },
      h('span', { className: 'exam-review-points' }, `${formatScore(score)} / ${formatScore(maxScore)} 分`),
      h('span', { className: `exam-status-badge ${badgeClass}` }, outcomeLabel),
    ),
  );

  const bodyNodes = [];

  if (q.group && q.group.sharedStem) {
    bodyNodes.push(
      h('div', { className: 'group-stem-card', style: { marginBottom: '4px' } },
        h('div', { className: 'group-stem-text' }, String(q.group.sharedStem)),
      ),
    );
  }

  bodyNodes.push(h('div', { className: 'exam-review-stem' }, String(q.stem ?? '')));

  // Images
  const imgs = Array.isArray(q.images) ? q.images : [];
  if (imgs.length > 0) {
    const imgWrap = h('div', { className: 'stem-images' },
      ...imgs.map((img) => {
        const url = resolveSafeImageUrl(img?.fileName, img?.url);
        if (!url) return null;
        return h('img', {
          className: 'stem-image',
          src: url,
          alt: '题目配图',
          loading: 'lazy',
          onClick: () => {
            if (typeof ctx.openLightbox === 'function') {
              ctx.openLightbox({ url, fileName: img?.fileName || '' });
            }
          },
        });
      }).filter(Boolean),
    );
    if (imgWrap.childNodes.length > 0) bodyNodes.push(imgWrap);
  }

  // Options (for SINGLE / MULTI / X_PAIR)
  const options = Array.isArray(q.options) && q.options.length > 0
    ? q.options
    : (Array.isArray(q.group?.sharedOptions) ? q.group.sharedOptions : []);
  if (options.length > 0 && (q.type === 'SINGLE' || q.type === 'MULTI' || displayType === 'X_PAIR')) {
    const userSet = getSelectedLetterSet(q.userAnswer);
    const correctSet = getSelectedLetterSet(q.correctAnswer);
    bodyNodes.push(
      h('div', { className: 'exam-review-options' },
        ...options.map((opt) => {
          const key = String(opt?.label ?? '').toUpperCase();
          const isCorrectOpt = correctSet.has(key);
          const isUserOpt = userSet.has(key);
          const cls = ['exam-review-opt'];
          let tag = '';
          if (isCorrectOpt && isUserOpt) {
            cls.push('is-correct', 'is-user-selected');
            tag = '正确 · 你的选择';
          } else if (isCorrectOpt) {
            cls.push(outcome === 'WRONG' ? 'is-missed' : 'is-correct');
            tag = q.type === 'MULTI' && outcome === 'WRONG' ? '漏选 / 正确项' : '正确答案';
          } else if (isUserOpt) {
            cls.push('is-user-wrong');
            tag = '你的选择';
          }
          return h('div', { className: cls.join(' ') },
            h('span', { className: 'exam-review-opt-key' }, key),
            h('span', { className: 'exam-review-opt-text' }, String(opt?.text ?? '')),
            tag ? h('span', { className: 'exam-review-opt-tag' }, tag) : null,
          );
        }),
      ),
    );
  }

  // User answer vs Reference answer comparison
  const formattedUser = q.userAnswer !== null && q.userAnswer !== undefined && String(q.userAnswer).trim() !== ''
    ? formatAnswerDisplay(q, q.userAnswer)
    : '未作答';
  const formattedCorrect = formatAnswerDisplay(q, q.correctAnswer) || '—';
  const userValClass = outcome === 'CORRECT' ? 'is-correct' : outcome === 'WRONG' ? 'is-wrong' : 'is-unanswered';

  bodyNodes.push(
    h('div', { className: 'exam-review-answers' },
      h('div', { className: 'exam-review-answer-item' },
        h('span', { className: 'exam-review-answer-label' }, '你的作答'),
        h('span', { className: `exam-review-answer-val ${userValClass}` }, formattedUser),
      ),
      h('div', { className: 'exam-review-answer-item' },
        h('span', { className: 'exam-review-answer-label' }, '正确答案'),
        h('span', { className: 'exam-review-answer-val is-correct' }, formattedCorrect),
      ),
    ),
  );

  // Full explanation block (never clips!)
  const explanationText = String(q.explanation ?? '').trim();
  bodyNodes.push(
    h('div', { className: 'exam-review-explanation' },
      h('div', { className: 'exam-review-exp-head' },
        icon('book', { size: 15 }),
        h('span', null, '答案解析'),
      ),
      h('div', { className: 'exam-review-exp-text' }, explanationText || '暂无解析'),
    ),
  );

  // Optional AI explanation preview
  const cachedAi = aiExpCache.get(String(q.questionId));
  if (cachedAi && cachedAi.open) {
    bodyNodes.push(
      h('div', { className: 'exam-review-explanation' },
        h('div', { className: 'exam-review-exp-head' },
          icon('sparkles', { size: 15 }),
          h('span', null, 'AI 深度解析'),
        ),
        h('div', { className: 'exam-review-exp-text' },
          cachedAi.loading ? '正在加载 AI 解析…' : (cachedAi.error || cachedAi.text || '暂无已缓存的 AI 解析'),
        ),
      ),
    );
  }

  const footer = q.hasAiExplanation
    ? h('div', { className: 'exam-review-footer' },
      h('button', {
        type: 'button',
        className: 'exam-review-ai-link',
        onClick: async () => {
          const idKey = String(q.questionId);
          const existing = aiExpCache.get(idKey);
          if (existing && existing.text) {
            aiExpCache.set(idKey, { ...existing, open: !existing.open });
            ctx.rerender();
            return;
          }
          aiExpCache.set(idKey, { loading: true, error: '', text: '', open: true });
          ctx.rerender();
          try {
            const res = await api.getAiExplanation(q.questionId);
            const text = res?.cached?.content || res?.explanation || res?.content || res?.text || '';
            aiExpCache.set(idKey, { loading: false, error: '', text: text || '暂无 AI 解析内容', open: true });
          } catch (err) {
            aiExpCache.set(idKey, { loading: false, error: err?.message || '读取 AI 解析失败', text: '', open: true });
          }
          ctx.rerender();
        },
      },
      icon('sparkles', { size: 14 }),
      cachedAi && cachedAi.open ? '收起 AI 解析' : '查看 AI 解析',
      ),
    )
    : null;

  return h('article', { className: `exam-review-card${cardStateClass}${flagged ? ' is-flagged' : ''}` },
    header,
    ...bodyNodes,
    footer,
  );
}

export function renderExamPaperReview(root, ctx) {
  const { state } = ctx;
  const exam = state.exam;
  clearChildren(root);

  const paramSessionId = readRouteParam(ctx.routeParams, 'sessionId');
  const targetSessionId = paramSessionId || exam.reviewSessionId;

  const page = h('div', { className: 'exam-review-page' });

  if (!targetSessionId) {
    page.appendChild(
      h('div', { className: 'empty-card' },
        icon('fileText', { size: 32, className: 'empty-icon' }),
        h('div', { className: 'empty-title' }, '未指定要回看的考试场次'),
        h('button', {
          type: 'button',
          className: 'btn btn-primary',
          onClick: () => {
            exam.tab = 'history';
            ctx.navigate('exam');
          },
        }, '前往模考历史'),
      ),
    );
    root.appendChild(page);
    return;
  }

  // Lazy load if needed
  const loadedMatches = exam.review && String(exam.review.sessionId) === String(targetSessionId);
  const errorMatches = exam.reviewError && String(exam.reviewSessionId) === String(targetSessionId);
  if (!loadedMatches && !exam.reviewLoading && !errorMatches) {
    Promise.resolve().then(() => fetchExamPaperReview(ctx, targetSessionId));
  }

  const goBack = () => {
    if (lastResultSourceSessionId && String(lastResultSourceSessionId) === String(targetSessionId) && exam.currentResult) {
      ctx.navigate('exam-result', { sessionId: targetSessionId });
    } else {
      exam.tab = 'history';
      ctx.navigate('exam');
    }
  };

  if (exam.reviewLoading && !loadedMatches) {
    page.appendChild(
      h('div', { className: 'empty-card' },
        h('div', { className: 'boot-spinner', 'aria-hidden': 'true' }),
        h('div', { className: 'empty-sub' }, '正在载入原卷快照…'),
      ),
    );
    root.appendChild(page);
    return;
  }

  if (exam.reviewError && !loadedMatches) {
    page.appendChild(
      h('div', { className: 'empty-card' },
        icon('alert', { size: 28, className: 'empty-icon' }),
        h('div', { className: 'empty-title' }, exam.reviewError),
        h('div', { style: { display: 'flex', gap: '10px' } },
          h('button', {
            type: 'button',
            className: 'btn btn-secondary',
            onClick: goBack,
          }, '返回'),
          h('button', {
            type: 'button',
            className: 'btn btn-primary',
            onClick: () => fetchExamPaperReview(ctx, targetSessionId, true),
          }, icon('refresh', { size: 15 }), '重试'),
        ),
      ),
    );
    root.appendChild(page);
    return;
  }

  const review = exam.review;
  const allQuestions = Array.isArray(review?.questions) ? review.questions : [];
  const wrongCount = allQuestions.filter((q) => String(q.outcome || '').toUpperCase() === 'WRONG').length;
  const unansweredCount = allQuestions.filter((q) => String(q.outcome || '').toUpperCase() === 'UNANSWERED').length;
  const flaggedCount = allQuestions.filter((q) => Boolean(q.flagged)).length;

  const filter = exam.reviewFilter || 'all';
  const filtered = allQuestions.filter((q) => {
    const out = String(q.outcome || '').toUpperCase();
    if (filter === 'wrong') return out === 'WRONG';
    if (filter === 'unanswered') return out === 'UNANSWERED';
    if (filter === 'flagged') return Boolean(q.flagged);
    return true;
  });

  const filterDefs = [
    { id: 'all', label: `全部 (${allQuestions.length})` },
    { id: 'wrong', label: `答错 (${wrongCount})` },
    { id: 'unanswered', label: `未答 (${unansweredCount})` },
    { id: 'flagged', label: `标疑 (${flaggedCount})` },
  ];

  const topbar = h('header', { className: 'exam-review-topbar' },
    h('div', { className: 'exam-review-topbar-main' },
      h('div', { style: { display: 'flex', alignItems: 'center', gap: '10px', minWidth: 0 } },
        h('button', {
          type: 'button',
          className: 'icon-btn icon-btn--sm',
          'aria-label': '返回',
          onClick: goBack,
        }, icon('back', { size: 18 })),
        h('div', { style: { minWidth: 0 } },
          h('h1', { className: 'exam-title', style: { fontSize: '18px' } }, '原卷解析回看'),
          h('div', { className: 'exam-subtitle' },
            `${review?.bankName || '模拟考试'} · 交卷 ${formatDateTime(review?.submittedAt)}`,
          ),
        ),
      ),
      h('div', { className: 'exam-history-badges' },
        review?.score !== undefined && review?.score !== null
          ? h('span', { className: `exam-status-badge${review.passed === true ? ' is-passed' : review.passed === false ? ' is-failed' : ''}` },
            `${formatScore(review.score)}${Number(review.maxScore) > 0 ? ` / ${formatScore(review.maxScore)}` : ''} 分`,
          )
          : null,
        review?.passed === true
          ? h('span', { className: 'exam-status-badge is-passed' }, '及格')
          : review?.passed === false
            ? h('span', { className: 'exam-status-badge is-failed' }, '未及格')
            : null,
      ),
    ),
    h('div', { className: 'exam-review-filters', role: 'group', 'aria-label': '筛选原卷题目' },
      ...filterDefs.map((f) => h('button', {
        type: 'button',
        className: `filter-chip${filter === f.id ? ' is-active' : ''}`,
        'aria-pressed': String(filter === f.id),
        onClick: () => {
          exam.reviewFilter = f.id;
          ctx.rerender();
        },
      }, f.label)),
    ),
    h('div', { className: 'exam-review-summary' },
      `当前显示 ${filtered.length} / ${allQuestions.length} 题`,
    ),
  );
  page.appendChild(topbar);

  if (filtered.length === 0) {
    page.appendChild(
      h('div', { className: 'exam-card' },
        h('div', { className: 'empty-card' },
          icon('checkCircle', { size: 32, className: 'empty-icon' }),
          h('div', { className: 'empty-title' },
            filter === 'wrong' ? '本场没有错题'
              : filter === 'unanswered' ? '本场全部题目已作答'
                : filter === 'flagged' ? '本场没有标疑题目'
                  : '原卷暂无题目',
          ),
          filter !== 'all'
            ? h('button', {
              type: 'button',
              className: 'btn btn-secondary',
              onClick: () => {
                exam.reviewFilter = 'all';
                ctx.rerender();
              },
            }, '查看全部试题')
            : null,
        ),
      ),
    );
  } else {
    page.appendChild(
      h('div', { className: 'exam-review-list' },
        ...filtered.map((q) => renderReviewQuestionCard(q, ctx)),
      ),
    );
  }

  root.appendChild(page);
}
