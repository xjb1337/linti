/**
 * Phase 2: Flashcard Spaced Repetition Review View (`#/flashcards`).
 *
 * Security model:
 *   - Strictly ZERO innerHTML / outerHTML / eval.
 *   - Stem & explanation rendered via safe pure-DOM `renderMarkdown()`.
 *   - Images validated via `resolveSafeImageUrl()`.
 */

import { resolveSafeImageUrl } from './api.js';
import { renderMarkdown } from './markdown.js';
import {
  TYPE_SHORT_LABELS,
  clearChildren,
  formatAnswerDisplay,
  getQuestionDisplayType,
  h,
  icon,
} from './state.js';

export const FLASHCARD_RATINGS = [
  { value: 'AGAIN', key: '1', label: '重来', tone: 'again', fallbackInterval: '10 分钟后' },
  { value: 'HARD', key: '2', label: '困难', tone: 'hard', fallbackInterval: '1 天后' },
  { value: 'GOOD', key: '3', label: '良好', tone: 'good', fallbackInterval: '1 天后' },
  { value: 'EASY', key: '4', label: '简单', tone: 'easy', fallbackInterval: '1 天后' },
];

const RATING_KEY_MAP = {
  1: 'AGAIN',
  2: 'HARD',
  3: 'GOOD',
  4: 'EASY',
};

/**
 * Create a fresh flashcard view state object.
 */
export function createFlashcardState() {
  return {
    scope: 'bank', // 'bank' | 'all'
    items: [],
    index: 0,
    flipped: false,
    reviewedSession: 0,
    forgottenTailIds: [],
    totalQuestions: 0,
    reviewedCount: 0,
    introducedToday: 0,
    dailyNewLimit: null,
    nextDueAt: null,
    loading: false,
    submitting: false,
    error: '',
    loadedKey: null,
    loaded: false,
  };
}

/**
 * Map keyboard key ('1'..'4') to flashcard rating value.
 * @param {string} key
 * @returns {'AGAIN' | 'HARD' | 'GOOD' | 'EASY' | null}
 */
export function ratingFromKey(key) {
  if (typeof key !== 'string') return null;
  return RATING_KEY_MAP[key] || null;
}

/**
 * Pure state transition: toggle card flip.
 * @param {ReturnType<typeof createFlashcardState>} fcState
 */
export function flipFlashcard(fcState) {
  return {
    ...fcState,
    flipped: !fcState.flipped,
  };
}

/**
 * Pure keyboard action resolver for the flashcard review screen.
 * - Space / Enter toggles flip
 * - 1–4 submits rating ONLY when card answer is revealed (flipped === true)
 * @param {ReturnType<typeof createFlashcardState> | null | undefined} fcState
 * @param {string} key
 * @returns {{ type: 'flip' } | { type: 'rate', rating: 'AGAIN' | 'HARD' | 'GOOD' | 'EASY' } | null}
 */
export function resolveFlashcardKeyAction(fcState, key) {
  if (!fcState || fcState.loading || fcState.submitting) return null;
  if (!Array.isArray(fcState.items) || fcState.items.length === 0) return null;
  if (key === ' ' || key === 'Spacebar' || key === 'Enter') {
    return { type: 'flip' };
  }
  if (fcState.flipped) {
    const rating = ratingFromKey(key);
    if (rating) return { type: 'rate', rating };
  }
  return null;
}

/**
 * Pure state transition after a flashcard review response from server.
 * AGAIN / FORGOT moves the card to the end of the session queue so it returns later.
 * HARD / GOOD / EASY / REMEMBERED removes the card from today's active queue.
 * @param {ReturnType<typeof createFlashcardState>} fcState
 * @param {number | string} questionId
 * @param {string} rating
 * @param {Record<string, any> | null | undefined} serverResponse
 */
export function applyFlashcardReviewResult(fcState, questionId, rating, serverResponse) {
  const normalizedRating = String(rating || '').trim().toUpperCase();
  const isAgain = normalizedRating === 'AGAIN' || normalizedRating === 'FORGOT';
  const items = Array.isArray(fcState.items) ? fcState.items : [];
  const currentIdx = Math.max(0, Math.min(items.length - 1, Number(fcState.index) || 0));
  const currentCard = items.find((c) => String(c.id) === String(questionId)) || items[currentIdx];

  const remaining = items.filter((c) => String(c.id) !== String(questionId));
  let nextTail = (Array.isArray(fcState.forgottenTailIds) ? fcState.forgottenTailIds : [])
    .filter((id) => String(id) !== String(questionId));

  if (isAgain && currentCard) {
    const nextReview = serverResponse?.review;
    const updatedCard = {
      ...currentCard,
      step: Number.isFinite(Number(nextReview?.step)) ? Number(nextReview.step) : 0,
      dueAt: nextReview?.dueAt ?? currentCard.dueAt,
      lastReviewedAt: nextReview?.lastReviewedAt ?? currentCard.lastReviewedAt,
      reviewCount: Number.isFinite(Number(nextReview?.reviewCount))
        ? Number(nextReview.reviewCount)
        : (Number(currentCard.reviewCount) || 0) + 1,
      lapseCount: Number.isFinite(Number(nextReview?.lapseCount))
        ? Number(nextReview.lapseCount)
        : (Number(currentCard.lapseCount) || 0) + 1,
      isNew: false,
    };
    remaining.push(updatedCard);
    nextTail.push(Number(currentCard.id));
  }

  const qSummary = serverResponse?.queue || null;
  const nextReviewedCount = currentCard && currentCard.isNew
    ? (Number(fcState.reviewedCount) || 0) + 1
    : (Number(fcState.reviewedCount) || 0);

  return {
    ...fcState,
    items: remaining,
    index: 0,
    flipped: false,
    reviewedSession: (Number(fcState.reviewedSession) || 0) + 1,
    forgottenTailIds: nextTail,
    totalQuestions: qSummary && Number.isFinite(Number(qSummary.totalQuestions))
      ? Number(qSummary.totalQuestions)
      : fcState.totalQuestions,
    reviewedCount: nextReviewedCount,
    introducedToday: qSummary && Number.isFinite(Number(qSummary.introducedToday))
      ? Number(qSummary.introducedToday)
      : fcState.introducedToday,
    dailyNewLimit: qSummary && 'dailyNewLimit' in qSummary
      ? qSummary.dailyNewLimit
      : fcState.dailyNewLimit,
    nextDueAt: qSummary && 'nextDueAt' in qSummary
      ? qSummary.nextDueAt
      : fcState.nextDueAt,
    submitting: false,
    error: '',
  };
}

/**
 * Format nextDueAt timestamp into a compact Chinese hint.
 * @param {number | null | undefined} nextDueAt
 * @param {number} [nowMs]
 */
export function formatNextDueHint(nextDueAt, nowMs = Date.now()) {
  const due = Number(nextDueAt);
  if (!Number.isFinite(due) || due <= 0) return '';
  const diffMs = due - Number(nowMs);
  if (diffMs <= 60_000) return '即将到期';
  const diffMin = Math.round(diffMs / 60_000);
  if (diffMin < 60) return `${diffMin} 分钟后`;
  const diffHours = Math.round(diffMin / 60);
  if (diffHours < 24) return `${diffHours} 小时后`;
  const diffDays = Math.round(diffHours / 24);
  if (diffDays <= 7) return `${diffDays} 天后`;
  try {
    const d = new Date(due);
    return `${d.getMonth() + 1}月${d.getDate()}日`;
  } catch {
    return `${diffDays} 天后`;
  }
}

/* ── View Controller State ────────────────────────────────────── */

const SELF_ECHO_SUPPRESS_MS = 4000;
let fcState = createFlashcardState();
let reqSeq = 0;
let lastLocalReviewAt = 0;

export function getFlashcardState() {
  return fcState;
}

export function markFlashcardLocalReview(now = Date.now()) {
  lastLocalReviewAt = Number(now) || Date.now();
}

export function shouldSuppressFlashcardSyncEvent(now = Date.now()) {
  if (!lastLocalReviewAt) return false;
  return (Number(now) || Date.now()) - lastLocalReviewAt < SELF_ECHO_SUPPRESS_MS;
}

export function resetFlashcardViewCache({ clearData = false, resetScope = false } = {}) {
  if (clearData) {
    reqSeq += 1;
    lastLocalReviewAt = 0;
    fcState = createFlashcardState();
    return;
  }
  fcState.loaded = false;
  if (resetScope) {
    fcState.loadedKey = null;
  }
}

function getScopeBankId(ctx) {
  if (fcState.scope === 'all') return null;
  const id = ctx?.state?.activeBankId;
  return id !== null && id !== undefined && id !== '' ? id : null;
}

function getScopeKey(bankId) {
  return bankId === null ? '__all__' : String(bankId);
}

async function loadDueFlashcards(ctx, { force = false, resetSession = false } = {}) {
  const bankId = getScopeBankId(ctx);
  const key = getScopeKey(bankId);
  if (!force && fcState.loading && fcState.loadedKey === key) return;

  const mySeq = ++reqSeq;
  fcState = {
    ...fcState,
    loading: true,
    error: '',
    flipped: false,
    loadedKey: key,
    ...(resetSession ? { reviewedSession: 0, forgottenTailIds: [] } : {}),
  };
  paintFlashcards(ctx);

  try {
    const res = await ctx.api.getDueFlashcards(bankId, fcState.forgottenTailIds);
    if (mySeq !== reqSeq) return;
    fcState = {
      ...fcState,
      items: Array.isArray(res?.items) ? res.items : [],
      index: 0,
      flipped: false,
      totalQuestions: Number(res?.totalQuestions) || 0,
      reviewedCount: Number(res?.reviewedCount) || 0,
      introducedToday: Number(res?.introducedToday) || 0,
      dailyNewLimit: res?.dailyNewLimit ?? null,
      nextDueAt: res?.nextDueAt ?? null,
      loading: false,
      error: '',
      loadedKey: key,
      loaded: true,
    };
  } catch (err) {
    if (mySeq !== reqSeq) return;
    fcState = {
      ...fcState,
      loading: false,
      error: err?.message || '加载闪卡队列失败',
      loaded: true,
    };
    if (err?.status !== 401) {
      ctx.toast?.(fcState.error, 'error');
    }
  }
  paintFlashcards(ctx);
}

export async function triggerFlashcardFlip(ctx) {
  if (fcState.loading || fcState.submitting || fcState.items.length === 0) return;
  fcState = flipFlashcard(fcState);
  paintFlashcards(ctx);
}

export async function triggerFlashcardRating(ctx, rating) {
  if (fcState.loading || fcState.submitting || !fcState.flipped) return;
  const card = fcState.items[0];
  if (!card) return;

  const bankId = getScopeBankId(ctx);
  fcState = { ...fcState, submitting: true, error: '' };
  paintFlashcards(ctx);

  markFlashcardLocalReview();
  try {
    const res = await ctx.api.reviewFlashcard(card.id, rating, {
      bankId,
      tailIds: fcState.forgottenTailIds,
    });
    markFlashcardLocalReview();
    fcState = applyFlashcardReviewResult(fcState, card.id, rating, res);
    if (rating === 'AGAIN' || rating === 'FORGOT') {
      ctx.toast?.('已放回本轮队尾，稍后再巩固', 'info');
    }
  } catch (err) {
    lastLocalReviewAt = 0;
    fcState = { ...fcState, submitting: false };
    if (err?.status !== 401) {
      ctx.toast?.(err?.message || '提交评分失败，请重试', 'error');
    }
  }
  paintFlashcards(ctx);
}

let activeRoot = null;
let activeCtx = null;

function paintFlashcards(ctx) {
  if (!activeRoot) return;
  const useCtx = ctx || activeCtx;
  if (!useCtx) return;
  clearChildren(activeRoot);
  activeRoot.appendChild(buildFlashcardsPage(useCtx));
}

function renderCardImages(images, onOpenLightbox) {
  if (!Array.isArray(images) || images.length === 0) return null;
  const nodes = images
    .map((img) => {
      const url = resolveSafeImageUrl(img?.fileName, img?.url);
      if (!url) return null;
      return h(
        'button',
        {
          type: 'button',
          className: 'fc-image-btn',
          'aria-label': '放大查看题目配图',
          onClick: (e) => {
            e.stopPropagation();
            if (typeof onOpenLightbox === 'function') {
              onOpenLightbox({ url, caption: img?.caption || '' });
            }
          },
        },
        h('img', { src: url, alt: img?.caption || '题目配图', className: 'fc-image' }),
      );
    })
    .filter(Boolean);
  if (nodes.length === 0) return null;
  return h('div', { className: 'fc-images' }, ...nodes);
}

function renderCardOptions(card) {
  const opts = Array.isArray(card.options) && card.options.length > 0
    ? card.options
    : (Array.isArray(card.group?.sharedOptions) ? card.group.sharedOptions : []);
  if (opts.length === 0) return null;
  return h(
    'ul',
    { className: 'fc-options' },
    ...opts.map((opt) => h(
      'li',
      { className: 'fc-option-item' },
      h('span', { className: 'fc-option-label' }, String(opt?.label || '')),
      h('span', { className: 'fc-option-text' }, String(opt?.text || '')),
    )),
  );
}

function buildFlashcardsPage(ctx) {
  const dueCount = fcState.items.length;
  const limitLabel = fcState.dailyNewLimit !== null && fcState.dailyNewLimit !== undefined
    ? `${fcState.introducedToday}/${fcState.dailyNewLimit}`
    : `${fcState.introducedToday}`;

  const header = h(
    'header',
    { className: 'fc-header' },
    h(
      'div',
      { className: 'fc-header-left' },
      h('h1', { className: 'fc-title' }, '闪卡复习'),
      h('span', { className: 'fc-badge' }, `待复习 ${dueCount}`),
      h('span', { className: 'fc-badge is-subtle' }, `今日新卡 ${limitLabel}`),
    ),
    h(
      'div',
      { className: 'fc-header-actions' },
      h(
        'div',
        { className: 'scope-segmented', role: 'group', 'aria-label': '闪卡范围' },
        h(
          'button',
          {
            type: 'button',
            className: `scope-seg-btn${fcState.scope === 'bank' ? ' is-active' : ''}`,
            onClick: () => {
              if (fcState.scope === 'bank') return;
              fcState.scope = 'bank';
              loadDueFlashcards(ctx, { force: true, resetSession: true });
            },
          },
          '当前题库',
        ),
        h(
          'button',
          {
            type: 'button',
            className: `scope-seg-btn${fcState.scope === 'all' ? ' is-active' : ''}`,
            onClick: () => {
              if (fcState.scope === 'all') return;
              fcState.scope = 'all';
              loadDueFlashcards(ctx, { force: true, resetSession: true });
            },
          },
          '全部题库',
        ),
      ),
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-secondary btn-sm',
          disabled: fcState.loading,
          onClick: () => loadDueFlashcards(ctx, { force: true }),
        },
        icon('refresh', { size: 15 }),
        '刷新',
      ),
    ),
  );

  if (fcState.loading && !fcState.loaded) {
    return h(
      'div',
      { className: 'fc-page' },
      header,
      h('div', { className: 'fc-state-card' }, '正在加载今日待复习闪卡…'),
    );
  }

  if (fcState.error && fcState.items.length === 0) {
    return h(
      'div',
      { className: 'fc-page' },
      header,
      h(
        'div',
        { className: 'fc-state-card is-error' },
        icon('alert', { size: 28 }),
        h('div', { className: 'fc-empty-title' }, '加载失败'),
        h('p', { className: 'fc-empty-sub' }, fcState.error),
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-primary btn-sm',
            onClick: () => loadDueFlashcards(ctx, { force: true }),
          },
          '重试',
        ),
      ),
    );
  }

  if (fcState.items.length === 0) {
    const nextHint = formatNextDueHint(fcState.nextDueAt);
    const hasQuestions = fcState.totalQuestions > 0;
    return h(
      'div',
      { className: 'fc-page' },
      header,
      h(
        'div',
        { className: 'fc-empty-card' },
        h('div', { className: 'fc-empty-icon' }, icon('checkCircle', { size: 36 })),
        h('h2', { className: 'fc-empty-title' }, hasQuestions ? '今日复习完成！' : '暂无可复习闪卡'),
        h(
          'p',
          { className: 'fc-empty-sub' },
          hasQuestions
            ? [
              fcState.reviewedSession > 0 ? `本轮已完成 ${fcState.reviewedSession} 次记忆评估` : '当前队列已全部清零',
              nextHint ? ` · 下次待复习：${nextHint}` : '',
            ].join('')
            : '当前范围还没有题目，请先在手机端导入题库或切换到全部题库。',
        ),
        h(
          'div',
          { className: 'fc-empty-actions' },
          h(
            'button',
            {
              type: 'button',
              className: 'btn btn-secondary btn-sm',
              onClick: () => loadDueFlashcards(ctx, { force: true }),
            },
            icon('refresh', { size: 15 }),
            '重新检查队列',
          ),
          h(
            'button',
            {
              type: 'button',
              className: 'btn btn-primary btn-sm',
              onClick: () => ctx.navigate?.('study'),
            },
            icon('home', { size: 15 }),
            '返回工作台',
          ),
          h(
            'button',
            {
              type: 'button',
              className: 'btn btn-ghost btn-sm',
              onClick: () => ctx.navigate?.('papers'),
            },
            icon('fileText', { size: 15 }),
            '真题套卷',
          ),
        ),
      ),
    );
  }

  const card = fcState.items[0];
  const displayType = getQuestionDisplayType(card);
  const typeLabel = TYPE_SHORT_LABELS[displayType] || displayType;
  const sessionTotal = fcState.reviewedSession + fcState.items.length;
  const pct = sessionTotal > 0 ? Math.min(100, Math.round((fcState.reviewedSession / sessionTotal) * 100)) : 0;
  const intervals = card.intervals && typeof card.intervals === 'object' ? card.intervals : {};

  const progressRow = h(
    'div',
    { className: 'fc-progress-wrap' },
    h(
      'div',
      { className: 'fc-progress-meta' },
      h('span', null, `本轮已评 ${fcState.reviewedSession} 次`),
      h('span', null, `剩余 ${fcState.items.length} 张`),
    ),
    h(
      'div',
      { className: 'fc-progress-track', role: 'progressbar', 'aria-valuenow': String(pct), 'aria-valuemin': '0', 'aria-valuemax': '100' },
      h('div', { className: 'fc-progress-fill', style: { width: `${pct}%` } }),
    ),
  );

  const metaTags = h(
    'div',
    { className: 'fc-card-meta' },
    h('span', { className: 'fc-type-pill' }, typeLabel),
    card.isNew
      ? h('span', { className: 'fc-status-pill is-new' }, '新卡')
      : h('span', { className: 'fc-status-pill is-review' }, `第 ${Number(card.step) || 0} 阶`),
    card.bankName ? h('span', { className: 'fc-bank-pill' }, card.bankName) : null,
    card.sourceNumber ? h('span', { className: 'fc-source-pill' }, `#${card.sourceNumber}`) : null,
  );

  const frontContent = h(
    'div',
    { className: 'fc-face-inner fc-front-inner' },
    card.group?.sharedStem
      ? h(
        'div',
        { className: 'fc-shared-stem' },
        h('div', { className: 'fc-section-label' }, '公共材料'),
        renderMarkdown(card.group.sharedStem, { className: 'fc-md' }),
      )
      : null,
    h('div', { className: 'fc-stem' }, renderMarkdown(card.stem || '', { className: 'fc-md' })),
    renderCardImages(card.images, ctx.openLightbox),
    renderCardOptions(card),
  );

  const answerText = formatAnswerDisplay(card, card.answer);
  const backContent = h(
    'div',
    { className: 'fc-face-inner fc-back-inner' },
    h(
      'div',
      { className: 'fc-answer-box' },
      h('span', { className: 'fc-answer-label' }, '参考答案'),
      h('div', { className: 'fc-answer-value' }, answerText || String(card.answer || '—')),
    ),
    h(
      'div',
      { className: 'fc-explanation-box' },
      h('div', { className: 'fc-section-label' }, '解析'),
      renderMarkdown(card.explanation || '暂无解析', { className: 'fc-md' }),
    ),
    (card.knowledgePoint || card.tags)
      ? h(
        'div',
        { className: 'fc-knowledge-row' },
        card.knowledgePoint ? h('span', { className: 'fc-kp-pill' }, String(card.knowledgePoint)) : null,
        card.tags ? h('span', { className: 'fc-kp-pill is-tag' }, String(card.tags)) : null,
      )
      : null,
  );

  const cardSurface = h(
    'div',
    {
      className: `fc-card${fcState.flipped ? ' is-flipped' : ''}`,
      role: 'region',
      'aria-label': fcState.flipped ? '闪卡背面答案' : '闪卡正面题干',
      onClick: (e) => {
        if (e.target instanceof Element && e.target.closest('button')) return;
        triggerFlashcardFlip(ctx);
      },
    },
    metaTags,
    frontContent,
    fcState.flipped
      ? h('div', { className: 'fc-divider' }, h('span', null, '答案与解析'))
      : null,
    fcState.flipped ? backContent : null,
  );

  const actionArea = fcState.flipped
    ? h(
      'div',
      { className: 'fc-rating-grid', role: 'group', 'aria-label': '记忆程度评分' },
      ...FLASHCARD_RATINGS.map((r) => h(
        'button',
        {
          type: 'button',
          className: `fc-rate-btn is-${r.tone}`,
          disabled: fcState.submitting,
          onClick: () => triggerFlashcardRating(ctx, r.value),
        },
        h('span', { className: 'fc-rate-key', 'aria-hidden': 'true' }, r.key),
        h('span', { className: 'fc-rate-label' }, r.label),
        h('span', { className: 'fc-rate-interval' }, String(intervals[r.value] || r.fallbackInterval)),
      )),
    )
    : h(
      'button',
      {
        type: 'button',
        className: 'btn btn-primary btn-lg fc-flip-btn',
        onClick: () => triggerFlashcardFlip(ctx),
      },
      icon('eye', { size: 17 }),
      '查看答案',
      h('span', { className: 'fc-btn-hint' }, 'Space / Enter'),
    );

  const hintBar = h(
    'div',
    { className: 'fc-shortcut-hint' },
    h('span', null, 'Space / Enter 翻面'),
    h('span', { 'aria-hidden': 'true' }, '·'),
    h('span', null, '1 重来 · 2 困难 · 3 良好 · 4 简单'),
  );

  return h(
    'div',
    { className: 'fc-page' },
    header,
    progressRow,
    cardSurface,
    h('div', { className: 'fc-action-bar' }, actionArea),
    hintBar,
  );
}

/**
 * Mount / render the Flashcard Review view into root container.
 * @param {HTMLElement} root
 * @param {any} ctx
 */
export function renderFlashcardsView(root, ctx) {
  if (!root || !ctx) return;
  activeRoot = root;
  activeCtx = ctx;

  const targetBankId = getScopeBankId(ctx);
  const key = getScopeKey(targetBankId);
  if (!fcState.loaded || fcState.loadedKey !== key) {
    loadDueFlashcards(ctx, { force: true, resetSession: fcState.loadedKey !== key });
    return;
  }
  paintFlashcards(ctx);
}

/**
 * Handle keydown while on `#/flashcards`. Returns true if handled.
 * @param {KeyboardEvent} event
 * @param {any} ctx
 */
export function handleFlashcardsKeydown(event, ctx) {
  if (!event || event.isComposing || event.ctrlKey || event.metaKey || event.altKey) {
    return false;
  }
  const target = event.target;
  if (target && typeof Element !== 'undefined' && target instanceof Element) {
    const tag = target.tagName;
    if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || target.isContentEditable) {
      return false;
    }
  }
  const action = resolveFlashcardKeyAction(fcState, event.key);
  if (!action) return false;
  event.preventDefault();
  if (action.type === 'flip') {
    triggerFlashcardFlip(ctx);
  } else if (action.type === 'rate') {
    triggerFlashcardRating(ctx, action.rating);
  }
  return true;
}
