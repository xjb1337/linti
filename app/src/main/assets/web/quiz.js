/**
 * Quiz main pane renderer and interaction controller (V2).
 *
 * Exports:
 *   - renderQuizMain(root, ctx)
 *   - cleanupQuiz()
 *
 * Features:
 *   - All 5 question types (SINGLE / MULTI / JUDGE / FILL / ESSAY) & material groups
 *   - Option elimination, auto-advance on correct (cancelable), image grid & lightbox
 *   - Debounced sequence position sync, favorite / master / resolve-wrong
 *   - Stem 3-color UTF-16 highlighting (yellow / green / blue + clear) with floating toolbar
 *   - Recent 5 attempts micro-trajectory dots
 *   - Recite "blind recite (默背)" mask mode with Space / button reveal
 *   - Wrong answer 4 mistake-reason capsules (PUT /api/questions/{id}/mistake-reason)
 *   - Lightweight Note & AI quick badges that open/focus the persistent companion panel
 */

import { ApiError, generateSubmissionId, resolveSafeImageUrl } from './api.js';
import {
  h,
  icon,
  clearChildren,
  TYPE_SHORT_LABELS,
  MODE_LABELS,
  MISTAKE_REASONS,
  HIGHLIGHT_COLORS,
  encodeEssayAnswer,
  stripEssayPrefix,
  normalizeJudgeValue,
  normalizeLetters,
  gradeQuestionLocally,
  formatAnswerDisplay,
  formatScore,
  getQuestionDisplayType,
  isQuestionFlagged as isIdFlagged,
  renderHighlightedText,
  saveQuizSnapshot,
  scheduleQuizSnapshotSave,
} from './state.js';
import { patchRoot } from './dom-patch.js';
import { renderMarkdown } from './markdown.js';

const DEFAULT_JUDGE_OPTIONS = [
  { label: 'true', badge: 'T', text: '正确' },
  { label: 'false', badge: 'F', text: '错误' },
];

function getGroupId(question) {
  const g = question?.group;
  if (!g) return null;
  if (g.groupId !== undefined && g.groupId !== null && g.groupId !== '') return g.groupId;
  if (g.id !== undefined && g.id !== null && g.id !== '') return g.id;
  return null;
}

function resolveXPairSiblings(state, question) {
  const group = question?.group;
  const questions = Array.isArray(state?.quiz?.questions) ? state.quiz.questions : [];
  const rawSibs = Array.isArray(group?.siblingIndices) ? group.siblingIndices : [];

  if (rawSibs.length > 0) {
    return rawSibs
      .map((sib, pos) => {
        const idx = Number(sib?.index);
        const qid = sib?.questionId;
        const matched = (Number.isInteger(idx) && questions[idx] && (qid === undefined || questions[idx].id === qid))
          ? questions[idx]
          : questions.find((q) => q.id === qid) || null;
        return {
          questionId: qid ?? matched?.id ?? null,
          index: Number.isInteger(idx) ? idx : questions.indexOf(matched),
          order: Number(sib?.order) > 0 ? Number(sib.order) : pos + 1,
          question: matched,
        };
      })
      .filter((s) => s.index >= 0 && s.index < questions.length);
  }

  const gid = getGroupId(question);
  if (gid === null) return [];

  const found = [];
  questions.forEach((q, idx) => {
    if (getGroupId(q) === gid) {
      found.push({
        questionId: q.id,
        index: idx,
        order: Number(q.group?.groupOrder) > 0 ? Number(q.group.groupOrder) : found.length + 1,
        question: q,
      });
    }
  });
  return found.sort((a, b) => a.order - b.order || a.index - b.index);
}

// ── Persistent module-level timers & transient runtime state ──
let autoAdvanceTimer = null;
let seqSyncTimer = null;
let pendingSeqSync = null; // { bankId, index }
let pendingAutoAdvanceMeta = null; // { delayMs }
let blindRevealedByQuestion = new Set();

// Exam countdown timer state
let examTimerInterval = null;
let examExpiredTriggeredDraftId = null;

// Highlight floating toolbar state
let hlToolbarEl = null;
let hlDismissListenersBound = false;
let hlSelectionChangeTimer = null;
let hlSelectionChangeBound = false;
let activeStemHlTarget = null; // { ctx, question, stemEl }
let activeCtx = null;

function isTouchViewport() {
  try {
    if (window.matchMedia && window.matchMedia('(pointer: coarse)').matches) {
      return true;
    }
  } catch {
    // ignore
  }
  return typeof window !== 'undefined' && window.innerWidth < 960;
}

function isExamMode(state) {
  return state?.quiz?.mode === 'EXAM';
}

function canShowExamAnswer(state) {
  return Boolean(state?.quiz?.examConfig?.showAnswerAfterAnswer);
}

function isQuestionFlagged(state, questionId) {
  return isIdFlagged(questionId, state?.quiz?.flaggedIds);
}

function canUseAiForQuestion(state, question) {
  if (!isExamMode(state)) return true;
  if (!canShowExamAnswer(state)) return false;
  return Boolean(question?.state?.lastAttempt);
}

function computeExamRemainingMs(state) {
  const startedAt = Number(state?.quiz?.examStartedAt || 0);
  const durationMinutes = Number(state?.quiz?.examDurationMinutes || state?.quiz?.examConfig?.durationMinutes || 0);
  if (startedAt <= 0 || durationMinutes <= 0) return null;
  return Math.max(0, startedAt + durationMinutes * 60_000 - Date.now());
}

function formatExamCountdown(remainingMs) {
  const totalSec = Math.max(0, Math.ceil(remainingMs / 1000));
  const hrs = Math.floor(totalSec / 3600);
  const mins = Math.floor((totalSec % 3600) / 60);
  const secs = totalSec % 60;
  if (hrs > 0) {
    return `${hrs}:${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
  }
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
}

function stopExamTimer() {
  if (examTimerInterval !== null) {
    window.clearInterval(examTimerInterval);
    examTimerInterval = null;
  }
}

function updateExamTimerDom(ctx) {
  const state = ctx?.state;
  if (!isExamMode(state)) {
    stopExamTimer();
    return;
  }
  const remainingMs = computeExamRemainingMs(state);
  if (remainingMs === null) return;

  const pill = document.querySelector('.exam-timer-pill');
  if (pill) {
    const textEl = pill.querySelector('.exam-timer-text');
    if (textEl) textEl.textContent = formatExamCountdown(remainingMs);
    const isCritical = remainingMs <= 60_000;
    const isWarning = !isCritical && remainingMs <= 300_000;
    pill.classList.toggle('is-warning', isWarning);
    pill.classList.toggle('is-critical', isCritical);
    pill.setAttribute('aria-label', `剩余时间 ${formatExamCountdown(remainingMs)}`);
  }

  if (remainingMs <= 0) {
    const draftId = state?.quiz?.examDraftId || '__active__';
    if (examExpiredTriggeredDraftId !== draftId && !state?.quiz?.examSubmitting) {
      examExpiredTriggeredDraftId = draftId;
      stopExamTimer();
      ctx?.onExamTimeExpired?.();
    }
  }
}

function ensureExamTimerRunning(ctx) {
  const state = ctx?.state;
  if (!isExamMode(state)) {
    stopExamTimer();
    return;
  }
  updateExamTimerDom(ctx);
  if (examTimerInterval !== null) return;
  examTimerInterval = window.setInterval(() => {
    if (!activeCtx || !isExamMode(activeCtx.state) || activeCtx.state.route !== 'quiz') {
      stopExamTimer();
      return;
    }
    updateExamTimerDom(activeCtx);
  }, 1000);
}

function getEffectiveOptions(question) {
  if (!question) return [];
  if (question.type === 'JUDGE') return DEFAULT_JUDGE_OPTIONS;
  if (Array.isArray(question.options) && question.options.length > 0) {
    return question.options.map((opt, idx) => ({
      label: String(opt.label || String.fromCharCode(65 + idx)).toUpperCase(),
      badge: String(opt.label || String.fromCharCode(65 + idx)).toUpperCase(),
      text: String(opt.text ?? ''),
    }));
  }
  const shared = question.group?.sharedOptions;
  if (Array.isArray(shared) && shared.length > 0) {
    return shared.map((opt, idx) => ({
      label: String(opt.label || String.fromCharCode(65 + idx)).toUpperCase(),
      badge: String(opt.label || String.fromCharCode(65 + idx)).toUpperCase(),
      text: String(opt.text ?? ''),
    }));
  }
  return [];
}

function getFillBlankCount(question) {
  if (Array.isArray(question?.acceptedAnswers) && question.acceptedAnswers.length > 0) {
    return question.acceptedAnswers.length;
  }
  const stem = String(question?.stem ?? '');
  const matches = stem.match(/(?:_{2,}|（\s*）|\(\s*\))/g);
  if (matches && matches.length > 1) {
    return Math.min(matches.length, 8);
  }
  return 1;
}

function splitFillDraftFromAnswer(rawAnswer, count) {
  const parts = String(rawAnswer ?? '').split(/[；;\n]/);
  const result = [];
  for (let i = 0; i < count; i += 1) {
    result.push(parts[i] ? parts[i].trim() : '');
  }
  return result;
}

function parseTags(rawTags) {
  if (!rawTags) return [];
  if (Array.isArray(rawTags)) return rawTags.map((t) => String(t).trim()).filter(Boolean);
  return String(rawTags)
    .split(/[，,、；;\s]+/)
    .map((t) => t.trim())
    .filter(Boolean);
}

function getStemSelectionOffsets(stemEl, range) {
  if (!stemEl || !range || range.collapsed) return null;
  if (!stemEl.contains(range.startContainer) || !stemEl.contains(range.endContainer)) {
    return null;
  }
  try {
    const preStart = document.createRange();
    preStart.selectNodeContents(stemEl);
    preStart.setEnd(range.startContainer, range.startOffset);
    const start = preStart.toString().length;

    const preEnd = document.createRange();
    preEnd.selectNodeContents(stemEl);
    preEnd.setEnd(range.endContainer, range.endOffset);
    const end = preEnd.toString().length;

    if (end <= start) return null;
    return { start, end };
  } catch {
    return null;
  }
}

function hideHighlightToolbar() {
  if (hlToolbarEl && hlToolbarEl.parentNode) {
    hlToolbarEl.parentNode.removeChild(hlToolbarEl);
  }
  hlToolbarEl = null;
}

function handleGlobalPointerDown(event) {
  if (!hlToolbarEl) return;
  if (hlToolbarEl.contains(event.target)) return;
  hideHighlightToolbar();
}

function handleGlobalScroll() {
  if (hlToolbarEl) {
    hideHighlightToolbar();
  }
}

function bindGlobalHlDismiss() {
  if (hlDismissListenersBound) return;
  hlDismissListenersBound = true;
  document.addEventListener('mousedown', handleGlobalPointerDown);
  document.addEventListener('touchstart', handleGlobalPointerDown, { passive: true });
  window.addEventListener('scroll', handleGlobalScroll, { passive: true });
  window.addEventListener('resize', handleGlobalScroll, { passive: true });
}

function handleDocumentSelectionChange() {
  if (!activeStemHlTarget) return;
  if (hlSelectionChangeTimer !== null) {
    window.clearTimeout(hlSelectionChangeTimer);
    hlSelectionChangeTimer = null;
  }
  hlSelectionChangeTimer = window.setTimeout(() => {
    hlSelectionChangeTimer = null;
    const target = activeStemHlTarget;
    if (!target || !target.stemEl || !target.stemEl.isConnected) return;
    const sel = window.getSelection();
    if (!sel || sel.rangeCount === 0 || sel.isCollapsed) {
      // Only dismiss if toolbar is in create mode (not editing an existing <mark>)
      if (hlToolbarEl && hlToolbarEl.dataset.hlMode === 'create') {
        hideHighlightToolbar();
      }
      return;
    }
    const range = sel.getRangeAt(0);
    const offsets = getStemSelectionOffsets(target.stemEl, range);
    if (!offsets) return;
    showHighlightToolbar(target.ctx, target.question, target.stemEl, range, offsets);
  }, 180);
}

function bindSelectionChangeListener() {
  if (hlSelectionChangeBound) return;
  hlSelectionChangeBound = true;
  document.addEventListener('selectionchange', handleDocumentSelectionChange);
}

function unbindSelectionChangeListener() {
  if (hlSelectionChangeTimer !== null) {
    window.clearTimeout(hlSelectionChangeTimer);
    hlSelectionChangeTimer = null;
  }
  if (!hlSelectionChangeBound) return;
  hlSelectionChangeBound = false;
  document.removeEventListener('selectionchange', handleDocumentSelectionChange);
}

function unbindGlobalHlDismiss() {
  if (!hlDismissListenersBound) return;
  hlDismissListenersBound = false;
  document.removeEventListener('mousedown', handleGlobalPointerDown);
  document.removeEventListener('touchstart', handleGlobalPointerDown);
  window.removeEventListener('scroll', handleGlobalScroll);
  window.removeEventListener('resize', handleGlobalScroll);
}

/**
 * Clean up all active quiz timers, floating highlight toolbar, and listeners.
 */
export function cleanupQuiz() {
  if (autoAdvanceTimer !== null) {
    window.clearTimeout(autoAdvanceTimer);
    autoAdvanceTimer = null;
  }
  pendingAutoAdvanceMeta = null;
  if (seqSyncTimer !== null) {
    window.clearTimeout(seqSyncTimer);
    seqSyncTimer = null;
  }
  stopExamTimer();
  pendingSeqSync = null;
  blindRevealedByQuestion.clear();
  activeStemHlTarget = null;
  hideHighlightToolbar();
  unbindSelectionChangeListener();
  unbindGlobalHlDismiss();
  activeCtx = null;
}

export function resetExamExpiredGuard() {
  examExpiredTriggeredDraftId = null;
}

function callRenderMain(ctx) {
  if (typeof ctx?.rerenderMain === 'function') ctx.rerenderMain();
  else if (typeof ctx?.onRender === 'function') ctx.onRender();
}

function callSyncCompanion(ctx) {
  if (typeof ctx?.syncCompanion === 'function') ctx.syncCompanion();
  else if (typeof ctx?.onSyncCompanion === 'function') ctx.onSyncCompanion();
}

function callBack(ctx) {
  if (typeof ctx?.exitQuiz === 'function') ctx.exitQuiz();
  else if (typeof ctx?.onBack === 'function') ctx.onBack();
}

function callOpenLightbox(ctx, item) {
  if (typeof ctx?.openLightbox === 'function') ctx.openLightbox(item);
  else if (typeof ctx?.onOpenLightbox === 'function') ctx.onOpenLightbox(item);
}

function callToggleHelp(ctx) {
  if (typeof ctx?.toggleHelp === 'function') ctx.toggleHelp();
  else if (typeof ctx?.onToggleHelp === 'function') ctx.onToggleHelp();
}

function callFocusNote(ctx) {
  if (typeof ctx?.focusNote === 'function') ctx.focusNote();
  else if (typeof ctx?.onFocusNote === 'function') ctx.onFocusNote();
}

function callOpenAi(ctx) {
  if (!canUseAiForQuestion(ctx?.state, currentQuestion(ctx?.state))) return;
  if (typeof ctx?.openAiTab === 'function') ctx.openAiTab();
  else if (typeof ctx?.onOpenAi === 'function') ctx.onOpenAi();
}

function callRequestExamLeave(ctx) {
  if (typeof ctx?.onRequestExamLeave === 'function') ctx.onRequestExamLeave();
  else callBack(ctx);
}

function callRequestExamSubmit(ctx) {
  if (typeof ctx?.onRequestExamSubmit === 'function') ctx.onRequestExamSubmit();
}

function emitExamDraftChange(ctx, reason = 'change', meta = null) {
  if (!isExamMode(ctx?.state)) return;
  if (typeof ctx?.onExamDraftChange === 'function') {
    ctx.onExamDraftChange(reason, meta);
  }
}

function callToggleCompanion(ctx) {
  if (typeof ctx?.toggleCompanion === 'function') ctx.toggleCompanion();
  else if (typeof ctx?.onToggleCompanion === 'function') ctx.onToggleCompanion();
}

function callOpenSheetMobile(ctx) {
  if (typeof ctx?.onOpenSheet === 'function') {
    ctx.onOpenSheet();
  } else if (typeof ctx?.setCompanionTab === 'function' && typeof ctx?.toggleCompanion === 'function') {
    ctx.setCompanionTab('sheet');
    if (!ctx.state?.quiz?.companionOpenMobile) {
      ctx.toggleCompanion();
    }
  } else {
    callToggleCompanion(ctx);
  }
}

function notifyStateChange(ctx, opts = {}) {
  const q = ctx?.state?.quiz;
  if (q && Array.isArray(q.questions) && q.questions.length > 0) {
    if (typeof ctx?.saveSnapshot === 'function') ctx.saveSnapshot();
    else saveQuizSnapshot(q);
  }
  if (opts.refreshMain !== false) {
    callRenderMain(ctx);
  }
  if (opts.refreshCompanion) {
    callSyncCompanion(ctx);
  }
  if (opts.stateUpdated && typeof ctx?.onStateUpdated === 'function') {
    ctx.onStateUpdated();
  }
}

function currentQuestion(state) {
  const q = state?.quiz;
  if (!q || !Array.isArray(q.questions) || q.questions.length === 0) return null;
  return q.questions[q.currentIndex] || null;
}

function cancelAutoAdvance(ctx, shouldRender = false) {
  if (autoAdvanceTimer !== null) {
    window.clearTimeout(autoAdvanceTimer);
    autoAdvanceTimer = null;
  }
  const hadPending = pendingAutoAdvanceMeta !== null;
  pendingAutoAdvanceMeta = null;
  if (shouldRender && hadPending && ctx) {
    notifyStateChange(ctx, { refreshMain: true, refreshCompanion: false });
  }
}

function flushSequenceSync(api) {
  if (seqSyncTimer !== null) {
    window.clearTimeout(seqSyncTimer);
    seqSyncTimer = null;
  }
  if (!pendingSeqSync || !api?.saveSequencePosition) return;
  const { bankId, index, updatedAt } = pendingSeqSync;
  pendingSeqSync = null;
  api.saveSequencePosition(bankId, index, updatedAt).catch(() => {
    // Non-blocking background sync.
  });
}

function scheduleSequenceSync(ctx, bankId, index) {
  if (ctx?.state?.quiz?.mode !== 'SEQUENCE' || !bankId) return;
  pendingSeqSync = { bankId, index, updatedAt: Date.now() };
  if (seqSyncTimer !== null) {
    window.clearTimeout(seqSyncTimer);
  }
  seqSyncTimer = window.setTimeout(() => {
    flushSequenceSync(ctx.api);
  }, 420);
}

function scheduleAutoAdvance(ctx) {
  cancelAutoAdvance(ctx, false);
  const state = ctx.state;
  if (isExamMode(state)) return;
  const prefs = state.preferences || {};
  if (!prefs.autoAdvanceOnCorrect) return;
  if (state.quiz.practiceMode === 'recite') return;
  if (state.quiz.currentIndex >= state.quiz.questions.length - 1) return;

  const delayMs = Math.max(400, Number(prefs.autoAdvanceDelayMs) || 1200);
  pendingAutoAdvanceMeta = { delayMs };
  autoAdvanceTimer = window.setTimeout(() => {
    autoAdvanceTimer = null;
    pendingAutoAdvanceMeta = null;
    if (
      state.route === 'quiz'
      && state.quiz.currentIndex < state.quiz.questions.length - 1
    ) {
      goToIndex(ctx, state.quiz.currentIndex + 1);
    }
  }, delayMs);
}

function scrollQuizPaneToTop() {
  const inner = document.querySelector('.quiz-main-inner');
  if (inner && typeof inner.scrollTop === 'number') {
    inner.scrollTop = 0;
  }
  const scrollWrap = document.querySelector('.quiz-main-scroll');
  if (scrollWrap && typeof scrollWrap.scrollTop === 'number') {
    scrollWrap.scrollTop = 0;
  }
  window.scrollTo({ top: 0, behavior: 'auto' });
}

function goToIndex(ctx, index, opts = {}) {
  const state = ctx.state;
  const total = state.quiz.questions.length;
  if (total === 0) return;
  const target = Math.max(0, Math.min(total - 1, index));
  if (target === state.quiz.currentIndex && !opts.force) return;
  hideHighlightToolbar();
  cancelAutoAdvance(ctx, false);
  state.quiz.currentIndex = target;
  state.quiz.companionOpenMobile = false;
  state.quiz.sheetOpenMobile = false;
  if (isExamMode(state)) {
    emitExamDraftChange(ctx, 'navigate', { currentIndex: target });
  } else {
    scheduleSequenceSync(ctx, state.quiz.bankId, target);
  }
  if (typeof ctx?.onQuestionChange === 'function') {
    ctx.onQuestionChange(currentQuestion(state));
  }
  notifyStateChange(ctx, { refreshMain: true, refreshCompanion: true });
  scrollQuizPaneToTop();
}

function getEliminatedSet(state, questionId) {
  let set = state.quiz.eliminatedByQuestion.get(questionId);
  if (!set) {
    set = new Set();
    state.quiz.eliminatedByQuestion.set(questionId, set);
  }
  return set;
}

function getMultiDraftSet(state, questionId) {
  let set = state.quiz.multiDraftByQuestion.get(questionId);
  if (!set) {
    set = new Set();
    state.quiz.multiDraftByQuestion.set(questionId, set);
  }
  return set;
}

function getFillDraft(state, question) {
  const count = getFillBlankCount(question);
  let draft = state.quiz.fillDraftByQuestion.get(question.id);
  if (!Array.isArray(draft) || draft.length !== count) {
    draft = question.state?.lastAttempt?.answer
      ? splitFillDraftFromAnswer(question.state.lastAttempt.answer, count)
      : Array(count).fill('');
    state.quiz.fillDraftByQuestion.set(question.id, draft);
  }
  return draft;
}

function getEssayDraft(state, question) {
  if (!state.quiz.essayDraftByQuestion.has(question.id)) {
    const initial = question.state?.lastAttempt?.answer
      ? stripEssayPrefix(question.state.lastAttempt.answer)
      : '';
    state.quiz.essayDraftByQuestion.set(question.id, initial);
  }
  return state.quiz.essayDraftByQuestion.get(question.id) || '';
}

function isBlindMasked(state, question) {
  if (!question) return false;
  if (state.quiz.practiceMode !== 'recite') return false;
  if (!state.quiz.blindRecite) return false;
  return !blindRevealedByQuestion.has(question.id);
}

function revealBlindRecite(ctx) {
  const q = currentQuestion(ctx.state);
  if (!q) return;
  blindRevealedByQuestion.add(q.id);
  notifyStateChange(ctx, { refreshMain: true, refreshCompanion: false });
}

function toggleBlindRecite(ctx) {
  const state = ctx.state;
  if (isExamMode(state)) return;
  const next = !state.quiz.blindRecite;
  state.quiz.blindRecite = next;
  if (next) {
    blindRevealedByQuestion.clear();
  }
  notifyStateChange(ctx, { refreshMain: true, refreshCompanion: false });
}

function getSubmittingSet(state) {
  if (!(state?.quiz?.submittingIds instanceof Set)) {
    state.quiz.submittingIds = new Set();
  }
  return state.quiz.submittingIds;
}

function isQuestionSubmitting(state, questionId) {
  return getSubmittingSet(state).has(questionId) || state?.quiz?.submittingId === questionId;
}

function setQuestionSubmitting(state, questionId, active) {
  const set = getSubmittingSet(state);
  if (active) {
    set.add(questionId);
  } else {
    set.delete(questionId);
  }
  // Keep legacy scalar field in sync for any external readers.
  state.quiz.submittingId = set.size > 0 ? Array.from(set)[set.size - 1] : null;
}

function patchFavoriteDom(isFavorite) {
  const btn = document.querySelector('.tool-btn[data-quiz-action="favorite"]');
  if (!btn) return false;
  btn.classList.toggle('is-fav', isFavorite);
  btn.setAttribute('aria-pressed', String(isFavorite));
  btn.title = isFavorite ? '取消收藏 (S)' : '收藏本题 (S)';
  const label = btn.querySelector('.tool-label');
  if (label) label.textContent = isFavorite ? '已收藏' : '收藏';
  const svg = btn.querySelector('svg');
  if (svg) svg.setAttribute('fill', isFavorite ? 'currentColor' : 'none');
  return true;
}

function patchFlagDom(flagged) {
  const btn = document.querySelector('.tool-btn[data-quiz-action="flag"]');
  if (!btn) return false;
  btn.classList.toggle('is-flagged', flagged);
  btn.setAttribute('aria-pressed', String(flagged));
  btn.title = flagged ? '取消标疑 (F)' : '标疑待复查 (F)';
  const label = btn.querySelector('.tool-label');
  if (label) label.textContent = flagged ? '已标疑' : '标疑';
  const svg = btn.querySelector('svg');
  if (svg) svg.setAttribute('fill', flagged ? 'currentColor' : 'none');

  const metaLeft = document.querySelector('.q-meta-left');
  if (metaLeft) {
    const existingPill = metaLeft.querySelector('.status-pill.is-flagged');
    if (flagged && !existingPill) {
      metaLeft.appendChild(h('span', { className: 'status-pill is-flagged' }, '已标疑'));
    } else if (!flagged && existingPill) {
      existingPill.remove();
    }
  }
  const mobileBtn = document.querySelector('.mobile-bar-btn[data-quiz-action="flag"]');
  if (mobileBtn) {
    mobileBtn.classList.toggle('is-flagged', flagged);
    const mLabel = mobileBtn.querySelector('span');
    if (mLabel) mLabel.textContent = flagged ? '已标疑' : '标疑';
    const mSvg = mobileBtn.querySelector('svg');
    if (mSvg) mSvg.setAttribute('fill', flagged ? 'currentColor' : 'none');
  }
  return true;
}

function patchOptionStateDom(optionIndex, { selected, eliminated, optBadge, multiDraftSize, isMulti, submitting }) {
  const row = document.querySelector(`.option-row[data-option-index="${optionIndex}"]`);
  if (!row) return false;
  if (typeof selected === 'boolean') {
    row.classList.toggle('is-selected', selected);
    const mainBtn = row.querySelector('.option-main');
    if (mainBtn) mainBtn.setAttribute('aria-pressed', String(selected));
  }
  if (typeof eliminated === 'boolean') {
    row.classList.toggle('is-eliminated', eliminated);
    const elimBtn = row.querySelector('.option-elim-btn');
    if (elimBtn) {
      elimBtn.classList.toggle('is-active', eliminated);
      if (optBadge) {
        elimBtn.title = eliminated ? `恢复选项 ${optBadge} (Shift+${optBadge})` : `排除选项 ${optBadge} (Shift+${optBadge})`;
        elimBtn.setAttribute('aria-label', eliminated ? `恢复选项 ${optBadge}` : `排除选项 ${optBadge}`);
      }
    }
  }
  if (isMulti && typeof multiDraftSize === 'number') {
    const confirmBtn = document.querySelector('.btn-multi-confirm');
    if (confirmBtn) {
      confirmBtn.disabled = Boolean(submitting) || multiDraftSize === 0;
      const letters = Array.from(document.querySelectorAll('.option-row.is-selected .option-badge'))
        .map((el) => el.textContent?.trim() || '')
        .filter(Boolean)
        .sort()
        .join('');
      confirmBtn.textContent = submitting
        ? '提交中…'
        : `确认答案${letters ? ` (${letters})` : ''}`;
    }
  }
  return true;
}

export async function submitAnswer(ctx, question, rawAnswer, opts = {}) {
  const { state, api, toast } = ctx;
  if (!question || isQuestionSubmitting(state, question.id)) return;
  if (!isExamMode(state) && state.quiz.practiceMode === 'recite') return;

  hideHighlightToolbar();
  cancelAutoAdvance(ctx, false);

  if (isExamMode(state)) {
    if (!question.state) question.state = {};
    const isCorrect = gradeQuestionLocally(question, rawAnswer);
    question.state.lastAttempt = {
      answer: rawAnswer,
      isCorrect,
    };
    emitExamDraftChange(ctx, 'commit', { questionId: question.id, answer: rawAnswer });
    if (typeof ctx?.onAnswerSubmitted === 'function') {
      ctx.onAnswerSubmitted(question);
    }
    notifyStateChange(ctx, { refreshMain: true, refreshCompanion: true });
    return;
  }

  const round = state.quiz;
  const submissionId = generateSubmissionId();
  const payload = {
    submissionId,
    sessionScope: ctx.sessionScope,
    practiceSessionId: state.quiz.practiceSessionId || null,
    bankId: state.quiz.bankId || question.bankId,
    questionId: question.id,
    mode: state.quiz.mode,
    answer: rawAnswer,
    currentIndex: state.quiz.currentIndex,
    roundStartedAt: state.quiz.roundStartedAt,
    answerViewed: Boolean(opts.answerViewed),
  };

  setQuestionSubmitting(state, question.id, true);
  notifyStateChange(ctx, { refreshMain: true, refreshCompanion: false });

  let staged = false;
  try {
    if (ctx.answerOutbox && !ctx.answerOutbox.accepts(payload)) return;
    staged = Boolean(ctx.answerOutbox?.stage(payload));
    if (ctx.answerOutbox && !staged && state.connectionStatus === 'disconnected') {
      toast?.('本地暂存空间不足或写入失败，请清理缓存后重试', 'error');
      return;
    }
    if (state.connectionStatus === 'disconnected' && ctx.answerOutbox) {
      throw new ApiError('手机连接中断', 0, 'NETWORK_ERROR');
    }
    const res = await api.submitAnswer(payload);
    if (staged) ctx.answerOutbox.finish(submissionId, true);
    if (state.quiz !== round) return;

    if (!question.state) question.state = {};
    const isCorrect = Boolean(res.isCorrect);
    question.state.lastAttempt = {
      answer: rawAnswer,
      isCorrect,
      pendingSync: false,
      submissionId,
    };
    if (typeof res.isWrongPending === 'boolean') {
      question.state.isWrongPending = res.isWrongPending;
    }
    if (typeof res.correctAnswer === 'string' && res.correctAnswer) {
      question.answer = res.correctAnswer;
    }
    if (typeof res.explanation === 'string' && res.explanation) {
      question.explanation = res.explanation;
    }
    if (!Array.isArray(question.recentHistory)) {
      question.recentHistory = [];
    }
    question.recentHistory = [...question.recentHistory, isCorrect].slice(-5);

    if (opts.allowAutoAdvance && isCorrect && state.route === 'quiz'
        && currentQuestion(state) === question && (question.type === 'SINGLE' || question.type === 'JUDGE')) {
      scheduleAutoAdvance(ctx);
    }
  } catch (err) {
    const isOfflineErr = err && (err.status === 0 || err.status === 429 || err.status >= 500 || err.code === 'TIMEOUT' || err.code === 'NETWORK_ERROR');
    if (staged) ctx.answerOutbox.finish(submissionId, !isOfflineErr);
    // The phone may already have committed the answer. Retry with its original ID.
    const inMemory = isOfflineErr && !staged && ctx.answerOutbox?.retainInMemory(payload);
    if (state.quiz !== round || (ctx.answerOutbox && !ctx.answerOutbox.accepts(payload))) return;
    if (isOfflineErr && (staged || inMemory)) {
      if (!question.state) question.state = {};
      const localCorrect = gradeQuestionLocally(question, rawAnswer);
      question.state.lastAttempt = {
        answer: rawAnswer,
        isCorrect: localCorrect,
        pendingSync: true,
        submissionId,
      };
      if (!Array.isArray(question.recentHistory)) {
        question.recentHistory = [];
      }
      question.recentHistory = [...question.recentHistory, localCorrect].slice(-5);
      toast?.(inMemory
        ? '本地存储不可用，作答仅保留在当前页面，请勿刷新或关闭，连接恢复后将自动同步'
        : '网络中断，作答已暂存将在恢复后自动同步', 'info');
    } else {
      toast?.(err?.message || '提交失败，请重试', 'error');
    }
  } finally {
    setQuestionSubmitting({ quiz: round }, question.id, false);
    if (state.quiz === round) {
      if (question.state?.lastAttempt?.submissionId === submissionId) ctx.onAnswerSubmitted?.(question);
      notifyStateChange(ctx, { refreshMain: true, refreshCompanion: true });
    }
  }
}

function handleOptionClick(ctx, optionIndex) {
  const state = ctx.state;
  const question = currentQuestion(state);
  if (!question) return;
  const exam = isExamMode(state);
  const showAns = canShowExamAnswer(state);
  if (!exam && state.quiz.practiceMode === 'recite') return;
  // Lock options once committed in practice mode or when exam shows answer immediately.
  if (question.state?.lastAttempt && (!exam || showAns)) return;
  if (question.type !== 'SINGLE' && question.type !== 'MULTI' && question.type !== 'JUDGE') return;

  const options = getEffectiveOptions(question);
  const opt = options[optionIndex];
  if (!opt) return;

  const eliminated = getEliminatedSet(state, question.id);
  const wasElim = eliminated.delete(opt.label);

  if (question.type === 'SINGLE' || question.type === 'JUDGE') {
    submitAnswer(ctx, question, opt.label, { allowAutoAdvance: !exam });
    return;
  }

  const draft = getMultiDraftSet(state, question.id);
  let nowSelected;
  if (draft.has(opt.label)) {
    draft.delete(opt.label);
    nowSelected = false;
  } else {
    draft.add(opt.label);
    nowSelected = true;
  }
  const clearedCommitted = Boolean(exam && !showAns && question.state?.lastAttempt);
  if (clearedCommitted) {
    question.state.lastAttempt = null;
  }
  if (exam) {
    emitExamDraftChange(ctx, 'draft', { questionId: question.id });
  }
  const patched = !clearedCommitted && patchOptionStateDom(optionIndex, {
    selected: nowSelected,
    eliminated: wasElim ? false : undefined,
    optBadge: opt.badge,
    multiDraftSize: draft.size,
    isMulti: true,
    submitting: isQuestionSubmitting(state, question.id),
  });
  notifyStateChange(ctx, { refreshMain: !patched, refreshCompanion: exam });
}

function handleJudgeShortcut(ctx, value) {
  const state = ctx.state;
  const question = currentQuestion(state);
  if (!question || question.type !== 'JUDGE') return;
  const exam = isExamMode(state);
  const showAns = canShowExamAnswer(state);
  if (!exam && state.quiz.practiceMode === 'recite') return;
  if (question.state?.lastAttempt && (!exam || showAns)) return;
  submitAnswer(ctx, question, value, { allowAutoAdvance: !exam });
}

function toggleEliminateIndex(ctx, optionIndex) {
  const state = ctx.state;
  const question = currentQuestion(state);
  if (!question) return;
  if (question.type !== 'SINGLE' && question.type !== 'MULTI' && question.type !== 'JUDGE') return;
  const options = getEffectiveOptions(question);
  const opt = options[optionIndex];
  if (!opt) return;

  const eliminated = getEliminatedSet(state, question.id);
  let nowEliminated;
  let clearedMulti = false;
  if (eliminated.has(opt.label)) {
    eliminated.delete(opt.label);
    nowEliminated = false;
  } else {
    eliminated.add(opt.label);
    nowEliminated = true;
    if (question.type === 'MULTI') {
      clearedMulti = getMultiDraftSet(state, question.id).delete(opt.label);
    }
  }
  const patched = patchOptionStateDom(optionIndex, {
    selected: clearedMulti ? false : undefined,
    eliminated: nowEliminated,
    optBadge: opt.badge,
    multiDraftSize: question.type === 'MULTI' ? getMultiDraftSet(state, question.id).size : undefined,
    isMulti: question.type === 'MULTI',
    submitting: isQuestionSubmitting(state, question.id),
  });
  notifyStateChange(ctx, { refreshMain: !patched, refreshCompanion: false });
}

function submitMulti(ctx, question) {
  const draft = getMultiDraftSet(ctx.state, question.id);
  if (draft.size === 0) {
    ctx.toast?.('请至少选择一个选项', 'info');
    return;
  }
  const answer = Array.from(draft).sort().join('');
  submitAnswer(ctx, question, answer, { allowAutoAdvance: false });
}

function submitFill(ctx, question) {
  const draft = getFillDraft(ctx.state, question);
  const hasAny = draft.some((v) => v.trim().length > 0);
  if (!hasAny) {
    ctx.toast?.('请输入答案后再提交', 'info');
    return;
  }
  const joined = draft.length === 1
    ? draft[0].trim()
    : draft.map((v) => v.trim()).join('；');
  submitAnswer(ctx, question, joined, { allowAutoAdvance: false });
}

function revealEssay(ctx, question) {
  ctx.state.quiz.essayRevealedByQuestion.add(question.id);
  notifyStateChange(ctx, { refreshMain: true, refreshCompanion: false });
}

function gradeEssay(ctx, question, isCorrect) {
  const draftText = getEssayDraft(ctx.state, question);
  const encoded = encodeEssayAnswer(draftText, isCorrect);
  submitAnswer(ctx, question, encoded, { allowAutoAdvance: false, answerViewed: true });
}

function toggleReciteMode(ctx) {
  if (isExamMode(ctx?.state)) return;
  cancelAutoAdvance(ctx, false);
  const state = ctx.state;
  const nextMode = state.quiz.practiceMode === 'recite' ? 'answer' : 'recite';
  state.quiz.practiceMode = nextMode;
  if (nextMode === 'recite' && state.quiz.blindRecite) {
    blindRevealedByQuestion.clear();
  }
  notifyStateChange(ctx, { refreshMain: true, refreshCompanion: false });
}

function handlePrimaryEnter(ctx) {
  const state = ctx.state;
  const question = currentQuestion(state);
  if (!question) return;
  if (!isExamMode(state) && state.quiz.practiceMode === 'recite') {
    if (isBlindMasked(state, question)) {
      revealBlindRecite(ctx);
    } else {
      goToIndex(ctx, state.quiz.currentIndex + 1);
    }
    return;
  }
  if (question.state?.lastAttempt) {
    goToIndex(ctx, state.quiz.currentIndex + 1);
    return;
  }
  if (question.type === 'MULTI') submitMulti(ctx, question);
  else if (question.type === 'FILL') submitFill(ctx, question);
  else if (question.type === 'ESSAY' && !state.quiz.essayRevealedByQuestion.has(question.id)) {
    revealEssay(ctx, question);
  }
}

function handleForceSubmit(ctx) {
  const state = ctx.state;
  if (isExamMode(state)) {
    callRequestExamSubmit(ctx);
    return;
  }
  const question = currentQuestion(state);
  if (!question) return;
  if (question.state?.lastAttempt) {
    goToIndex(ctx, state.quiz.currentIndex + 1);
    return;
  }
  if (question.type === 'FILL') submitFill(ctx, question);
  else if (question.type === 'MULTI') submitMulti(ctx, question);
  else if (question.type === 'ESSAY' && !state.quiz.essayRevealedByQuestion.has(question.id)) {
    revealEssay(ctx, question);
  }
}

function handleSpaceShortcut(ctx) {
  const state = ctx.state;
  const question = currentQuestion(state);
  if (!question) return;
  if (isExamMode(state)) {
    if (
      question.type === 'ESSAY'
      && !question.state?.lastAttempt
      && !state.quiz.essayRevealedByQuestion.has(question.id)
    ) {
      revealEssay(ctx, question);
    }
    return;
  }
  if (isBlindMasked(state, question)) {
    revealBlindRecite(ctx);
    return;
  }
  if (
    question.type === 'ESSAY'
    && state.quiz.practiceMode === 'answer'
    && !question.state?.lastAttempt
    && !state.quiz.essayRevealedByQuestion.has(question.id)
  ) {
    revealEssay(ctx, question);
    return;
  }
  toggleReciteMode(ctx);
}

function toggleFlag(ctx) {
  const { state, toast } = ctx;
  if (!isExamMode(state)) return;
  const question = currentQuestion(state);
  if (!question) return;
  if (!(state.quiz.flaggedIds instanceof Set)) {
    state.quiz.flaggedIds = new Set(Array.isArray(state.quiz.flaggedIds) ? state.quiz.flaggedIds : []);
  }
  const qid = Number(question.id);
  const key = Number.isFinite(qid) ? qid : question.id;
  const wasFlagged = isQuestionFlagged(state, key);
  const nextFlagged = !wasFlagged;
  if (wasFlagged) {
    state.quiz.flaggedIds.delete(key);
    state.quiz.flaggedIds.delete(String(key));
    toast?.('已取消标疑', 'info');
  } else {
    state.quiz.flaggedIds.add(key);
    toast?.('已标疑，交卷前可快速复查', 'info');
  }
  emitExamDraftChange(ctx, 'flag', { questionId: key, flagged: nextFlagged });
  const patched = patchFlagDom(nextFlagged);
  notifyStateChange(ctx, { refreshMain: !patched, refreshCompanion: true });
}

async function toggleFavorite(ctx) {
  const { state, api, toast } = ctx;
  const question = currentQuestion(state);
  if (!question) return;
  const prev = Boolean(question.state?.isFavorite);
  const next = !prev;
  if (!question.state) question.state = {};
  question.state.isFavorite = next;
  if (isExamMode(state)) {
    emitExamDraftChange(ctx, 'bookmark', { questionId: question.id, bookmarked: next });
  }
  const patchedOptimistic = patchFavoriteDom(next);
  notifyStateChange(ctx, { refreshMain: !patchedOptimistic, refreshCompanion: true });
  try {
    const res = typeof api.setFavorite === 'function'
      ? await api.setFavorite(question.id, next)
      : await api.toggleFavorite(question.id);
    if (typeof res?.isFavorite === 'boolean') {
      question.state.isFavorite = res.isFavorite;
    }
    toast?.(question.state.isFavorite ? '已加入收藏' : '已取消收藏', 'info');
  } catch (err) {
    question.state.isFavorite = prev;
    toast?.(err?.message || '收藏操作失败', 'error');
  } finally {
    if (isExamMode(state)) {
      emitExamDraftChange(ctx, 'bookmark', { questionId: question.id, bookmarked: Boolean(question.state.isFavorite) });
    }
    const cur = currentQuestion(state);
    const patchedFinal = cur && cur.id === question.id && patchFavoriteDom(Boolean(question.state.isFavorite));
    notifyStateChange(ctx, { refreshMain: !patchedFinal, refreshCompanion: true });
  }
}

async function toggleMastered(ctx) {
  const { state, api, toast } = ctx;
  if (isExamMode(state)) return;
  const question = currentQuestion(state);
  if (!question) return;
  const prev = Boolean(question.state?.isMastered);
  const next = !prev;
  if (!question.state) question.state = {};
  question.state.isMastered = next;
  notifyStateChange(ctx, { refreshMain: true, refreshCompanion: true });
  let needsRerender = false;
  try {
    const res = await api.setMastered(question.id, next);
    if (typeof res?.isMastered === 'boolean' && res.isMastered !== next) {
      question.state.isMastered = res.isMastered;
      needsRerender = true;
    }
    toast?.(question.state.isMastered ? '已斩题，后续练习将自动跳过' : '已恢复该题', 'info');
  } catch (err) {
    question.state.isMastered = prev;
    needsRerender = true;
    toast?.(err?.message || '操作失败', 'error');
  }
  if (needsRerender) {
    notifyStateChange(ctx, { refreshMain: true, refreshCompanion: true });
  }
}

async function resolveWrong(ctx) {
  const { state, api, toast } = ctx;
  if (isExamMode(state)) return;
  const question = currentQuestion(state);
  if (!question) return;
  try {
    await api.resolveWrong(question.id);
    if (!question.state) question.state = {};
    question.state.isWrongPending = false;
    toast?.('已移出错题本', 'success');
    notifyStateChange(ctx, { refreshMain: true, refreshCompanion: true });
  } catch (err) {
    toast?.(err?.message || '移出错题本失败', 'error');
  }
}

async function updateMistakeReason(ctx, question, reasonValue) {
  const { state, api, toast } = ctx;
  if (isExamMode(state)) return;
  if (!question || !api?.setMistakeReason) return;
  const prev = question.mistakeReason || null;
  const next = prev === reasonValue ? null : reasonValue;
  question.mistakeReason = next;
  notifyStateChange(ctx, { refreshMain: true, refreshCompanion: false });
  let needsRerender = false;
  try {
    const res = await api.setMistakeReason(question.id, next);
    const resolved = res?.mistakeReason ?? next;
    if (resolved !== next) {
      question.mistakeReason = resolved;
      needsRerender = true;
    }
    toast?.(question.mistakeReason ? '已标记错因' : '已取消错因标记', 'info');
  } catch (err) {
    question.mistakeReason = prev;
    needsRerender = true;
    toast?.(err?.message || '标记错因失败', 'error');
  }
  if (needsRerender) {
    notifyStateChange(ctx, { refreshMain: true, refreshCompanion: false });
  }
}

async function applyStemHighlight(ctx, question, start, end, color) {
  const { api, toast } = ctx;
  if (!question || !api?.addQuestionHighlight) return;
  hideHighlightToolbar();
  try {
    window.getSelection()?.removeAllRanges();
  } catch {
    // Ignore selection clear errors
  }
  try {
    const res = await api.addQuestionHighlight(question.id, { start, end, color });
    if (Array.isArray(res?.highlights)) {
      question.highlights = res.highlights;
    }
    notifyStateChange(ctx, { refreshMain: true, refreshCompanion: false });
  } catch (err) {
    toast?.(err?.message || '添加高亮失败', 'error');
  }
}

async function toggleNeedsReview(ctx) {
  const { state, api, toast } = ctx;
  if (isExamMode(state)) return;
  const question = currentQuestion(state);
  if (!question || !api?.setQuestionReview) return;
  const prev = Boolean(question.needsReview);
  const next = !prev;
  question.needsReview = next;
  notifyStateChange(ctx, { refreshMain: true, refreshCompanion: false });
  let needsRerender = false;
  try {
    const res = await api.setQuestionReview(
      question.id,
      next,
      next ? '刷题时标记待复核' : null,
    );
    const resolved = Boolean(res?.needsReview);
    if (resolved !== next) {
      question.needsReview = resolved;
      needsRerender = true;
    }
    toast?.(question.needsReview ? '已标记为待复核' : '已取消待复核标记', 'info');
  } catch (err) {
    question.needsReview = prev;
    needsRerender = true;
    toast?.(err?.message || '更新复核状态失败', 'error');
  }
  if (needsRerender) {
    notifyStateChange(ctx, { refreshMain: true, refreshCompanion: false });
  }
}

function highlightsEqual(a, b) {
  if (!Array.isArray(a) || !Array.isArray(b) || a.length !== b.length) return false;
  return a.every((x, i) => {
    const y = b[i];
    return x && y && Number(x.start) === Number(y.start) && Number(x.end) === Number(y.end) && x.color === y.color;
  });
}

async function deleteStemHighlight(ctx, question, span) {
  const { api, toast } = ctx;
  if (!question || !span || !api?.replaceQuestionHighlights) return;
  hideHighlightToolbar();
  const prev = Array.isArray(question.highlights) ? [...question.highlights] : [];
  const next = prev.filter(
    (item) => !(Number(item.start) === Number(span.start) && Number(item.end) === Number(span.end)),
  );
  question.highlights = next;
  notifyStateChange(ctx, { refreshMain: true, refreshCompanion: false });
  let needsRerender = false;
  try {
    const res = await api.replaceQuestionHighlights(question.id, next);
    if (Array.isArray(res?.highlights) && !highlightsEqual(res.highlights, next)) {
      question.highlights = res.highlights;
      needsRerender = true;
    }
    toast?.('已删除该条高亮', 'info');
  } catch (err) {
    question.highlights = prev;
    needsRerender = true;
    toast?.(err?.message || '删除高亮失败', 'error');
  }
  if (needsRerender) {
    notifyStateChange(ctx, { refreshMain: true, refreshCompanion: false });
  }
}

async function clearStemHighlights(ctx, question) {
  const { api, toast } = ctx;
  if (!question || !api?.clearQuestionHighlights) return;
  hideHighlightToolbar();
  try {
    window.getSelection()?.removeAllRanges();
  } catch {
    // Ignore selection clear errors
  }
  const prev = Array.isArray(question.highlights) ? [...question.highlights] : [];
  question.highlights = [];
  notifyStateChange(ctx, { refreshMain: true, refreshCompanion: false });
  let needsRerender = false;
  try {
    const res = await api.clearQuestionHighlights(question.id);
    if (Array.isArray(res?.highlights) && res.highlights.length > 0) {
      question.highlights = res.highlights;
      needsRerender = true;
    }
    toast?.('已清除题干高亮', 'info');
  } catch (err) {
    question.highlights = prev;
    needsRerender = true;
    toast?.(err?.message || '清除高亮失败', 'error');
  }
  if (needsRerender) {
    notifyStateChange(ctx, { refreshMain: true, refreshCompanion: false });
  }
}

function showHighlightToolbar(ctx, question, stemEl, range, offsets, editSpan = null) {
  hideHighlightToolbar();
  bindGlobalHlDismiss();

  const touchDock = isTouchViewport();
  const rect = range ? range.getBoundingClientRect() : null;
  if (!touchDock && (!rect || (rect.width === 0 && rect.height === 0))) return;

  const hasExisting = Array.isArray(question.highlights) && question.highlights.length > 0;
  const activeColor = editSpan ? String(editSpan.color || '').toUpperCase() : '';

  const toolbar = h(
    'div',
    {
      className: `highlight-toolbar${touchDock ? ' is-touch-dock' : ''}${editSpan ? ' is-edit-mode' : ''}`,
      role: 'toolbar',
      'aria-label': editSpan ? '编辑高亮' : '题干高亮工具',
      dataset: { hlMode: editSpan ? 'edit' : 'create' },
      onMousedown: (e) => {
        // Prevent clearing selection before button click fires
        e.preventDefault();
        e.stopPropagation();
      },
      onTouchstart: (e) => {
        e.stopPropagation();
      },
    },
    editSpan ? h('span', { className: 'hl-toolbar-hint' }, '编辑高亮') : null,
    ...HIGHLIGHT_COLORS.map((c) => {
      const isCurrent = Boolean(editSpan && activeColor === c.value);
      return h('button', {
        type: 'button',
        className: `hl-dot-btn ${c.className}${isCurrent ? ' is-current' : ''}`,
        title: editSpan ? (isCurrent ? `当前为${c.label}色` : `切换为${c.label}色`) : `标为${c.label}色高亮`,
        'aria-label': editSpan ? `切换为${c.label}色高亮` : `标为${c.label}色高亮`,
        'aria-pressed': editSpan ? String(isCurrent) : null,
        onClick: () => applyStemHighlight(ctx, question, offsets.start, offsets.end, c.value),
      });
    }),
    h('span', { className: 'hl-toolbar-sep', 'aria-hidden': 'true' }),
    editSpan
      ? h(
          'button',
          {
            type: 'button',
            className: 'hl-clear-btn hl-delete-one-btn',
            title: '删除此条高亮',
            onClick: () => deleteStemHighlight(ctx, question, editSpan),
          },
          '删除',
        )
      : null,
    h(
      'button',
      {
        type: 'button',
        className: 'hl-clear-btn',
        disabled: !hasExisting,
        title: hasExisting ? '清除本题所有高亮' : '暂无高亮可清除',
        onClick: () => clearStemHighlights(ctx, question),
      },
      editSpan ? '全清' : '清除高亮',
    ),
    touchDock
      ? h(
          'button',
          {
            type: 'button',
            className: 'hl-close-btn',
            'aria-label': '关闭高亮工具栏',
            onClick: () => hideHighlightToolbar(),
          },
          icon('close', { size: 14 }),
        )
      : null,
  );

  document.body.appendChild(toolbar);
  hlToolbarEl = toolbar;

  if (touchDock) {
    // Bottom-docked toolbar avoids iPadOS/iOS native copy/lookup callout menu.
    return;
  }

  const tbRect = toolbar.getBoundingClientRect();
  const margin = 10;
  let left = rect.left + rect.width / 2 - tbRect.width / 2;
  left = Math.max(margin, Math.min(window.innerWidth - tbRect.width - margin, left));

  let top = rect.top - tbRect.height - 10;
  if (top < margin) {
    top = rect.bottom + 10;
  }
  top = Math.max(margin, Math.min(window.innerHeight - tbRect.height - margin, top));

  toolbar.style.left = `${Math.round(left)}px`;
  toolbar.style.top = `${Math.round(top)}px`;
}

function findMatchingHighlightSpan(question, start, end) {
  const list = Array.isArray(question?.highlights) ? question.highlights : [];
  if (list.length === 0) return null;
  const exact = list.find((s) => Number(s.start) === start && Number(s.end) === end);
  if (exact) return exact;
  return list.find((s) => Number(s.start) < end && Number(s.end) > start) || null;
}

function attachStemSelectionHandlers(ctx, question, stemEl) {
  if (!String(question?.stem || '').length) {
    activeStemHlTarget = null;
    return;
  }
  activeStemHlTarget = { ctx, question, stemEl };
  bindSelectionChangeListener();

  const handleSelectEnd = () => {
    window.setTimeout(() => {
      const sel = window.getSelection();
      if (!sel || sel.rangeCount === 0 || sel.isCollapsed) {
        return;
      }
      const range = sel.getRangeAt(0);
      const offsets = getStemSelectionOffsets(stemEl, range);
      if (!offsets) return;
      const stemLen = String(question?.stem || '').length;
      if (offsets.start < 0 || offsets.end > stemLen || offsets.end <= offsets.start) return;
      showHighlightToolbar(ctx, question, stemEl, range, offsets, null);
    }, 10);
  };

  const handleMarkClick = (event) => {
    const mark = event.target?.closest?.('mark[data-hl-start][data-hl-end]');
    if (!mark || !stemEl.contains(mark)) return;
    // Ignore when the user just finished dragging a text selection
    const sel = window.getSelection();
    if (sel && !sel.isCollapsed && String(sel.toString()).trim().length > 0) return;

    const start = Number(mark.dataset.hlStart);
    const end = Number(mark.dataset.hlEnd);
    if (!Number.isFinite(start) || !Number.isFinite(end) || end <= start) return;
    const matched = findMatchingHighlightSpan(question, start, end);
    if (!matched) return;

    event.stopPropagation();
    const range = document.createRange();
    try {
      range.selectNodeContents(mark);
    } catch {
      return;
    }
    showHighlightToolbar(ctx, question, stemEl, range, { start: matched.start, end: matched.end }, matched);
  };

  stemEl.addEventListener('mouseup', handleSelectEnd);
  stemEl.addEventListener('touchend', handleSelectEnd);
  stemEl.addEventListener('click', handleMarkClick);
}

function resetCurrentAttemptForRetry(ctx) {
  const state = ctx.state;
  if (isExamMode(state) && canShowExamAnswer(state)) return;
  const question = currentQuestion(state);
  if (!question || !question.state) return;
  cancelAutoAdvance(ctx, false);
  question.state.lastAttempt = null;
  state.quiz.essayRevealedByQuestion.delete(question.id);
  if (question.type === 'MULTI') {
    state.quiz.multiDraftByQuestion.delete(question.id);
  }
  if (isExamMode(state)) {
    emitExamDraftChange(ctx, 'draft', { questionId: question.id });
  }
  notifyStateChange(ctx, { refreshMain: true, refreshCompanion: true });
}

// ── Section Renderers ──────────────────────────────────────────

function renderConflictBanner(ctx) {
  const state = ctx.state;
  const conflict = state?.quiz?.examConflict;
  if (!isExamMode(state) || !conflict) return null;
  const hasLatest = Boolean(conflict.latestDraft);

  return h(
    'section',
    { className: 'exam-conflict-banner', role: 'alert' },
    h('div', { className: 'exam-conflict-icon' }, icon('alert', { size: 20 })),
    h(
      'div',
      { className: 'exam-conflict-body' },
      h('div', { className: 'exam-conflict-title' }, '草稿版本冲突，已暂停本地覆盖'),
      h(
        'div',
        { className: 'exam-conflict-desc' },
        conflict.message || (hasLatest
          ? '检测到手机端存在更新的考试草稿版本。请重新加载手机端最新进度，避免覆盖记录。'
          : '该考试草稿已在其他设备交卷或丢弃。'),
      ),
    ),
    h(
      'div',
      { className: 'exam-conflict-actions' },
      hasLatest
        ? h(
            'button',
            {
              type: 'button',
              className: 'btn btn-primary btn-sm',
              onClick: () => ctx.onReloadExamDraft?.(conflict.latestDraft),
            },
            icon('refresh', { size: 14 }),
            '加载最新草稿',
          )
        : null,
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-secondary btn-sm',
          onClick: () => ctx.onExitToExamHub?.(),
        },
        '返回模拟考试',
      ),
    ),
  );
}

function renderTopBar(ctx) {
  const state = ctx.state;
  const q = state.quiz;
  const exam = isExamMode(state);
  const isRecite = !exam && q.practiceMode === 'recite';
  const blindActive = Boolean(q.blindRecite);
  const companionOpen = typeof ctx.isCompanionOpen === 'function'
    ? ctx.isCompanionOpen()
    : (window.innerWidth < 960
      ? Boolean(state.quiz.companionOpenMobile)
      : Boolean(state.quiz.companionOpenDesktop));

  const remainingMs = exam ? computeExamRemainingMs(state) : null;
  const isCritical = remainingMs !== null && remainingMs <= 60_000;
  const isWarning = remainingMs !== null && !isCritical && remainingMs <= 300_000;

  return h(
    'header',
    { className: 'quiz-main-topbar' },
    h(
      'div',
      { className: 'quiz-topbar-left' },
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-ghost btn-sm quiz-back-btn',
          'aria-label': exam ? '暂存并退出考试' : '返回',
          onClick: () => {
            if (exam) {
              callRequestExamLeave(ctx);
            } else {
              flushSequenceSync(ctx.api);
              callBack(ctx);
            }
          },
        },
        icon('back', { size: 17 }),
        h('span', { className: 'quiz-back-label' }, exam ? '退出' : (q.bankName || '返回')),
      ),
      h(
        'span',
        { className: `quiz-mode-pill${exam ? ' is-exam' : ''}` },
        MODE_LABELS[q.mode] || q.mode,
      ),
    ),
    h(
      'div',
      { className: 'quiz-topbar-center' },
      exam
        ? (remainingMs !== null
          ? h(
              'div',
              {
                className: `exam-timer-pill${isWarning ? ' is-warning' : ''}${isCritical ? ' is-critical' : ''}`,
                role: 'timer',
                'aria-live': 'off',
                'aria-label': `剩余时间 ${formatExamCountdown(remainingMs)}`,
              },
              icon('timer', { size: 15 }),
              h('span', { className: 'exam-timer-text' }, formatExamCountdown(remainingMs)),
            )
          : null)
        : h(
            'div',
            { className: 'segmented-control', role: 'group', 'aria-label': '练习模式' },
            h(
              'button',
              {
                type: 'button',
                className: `seg-btn${!isRecite ? ' is-active' : ''}`,
                'aria-pressed': String(!isRecite),
                onClick: () => {
                  if (isRecite) toggleReciteMode(ctx);
                },
              },
              '答题',
            ),
            h(
              'button',
              {
                type: 'button',
                className: `seg-btn${isRecite ? ' is-active' : ''}`,
                'aria-pressed': String(isRecite),
                onClick: () => {
                  if (!isRecite) toggleReciteMode(ctx);
                },
              },
              '背题',
            ),
          ),
      !exam && isRecite
        ? h(
            'button',
            {
              type: 'button',
              className: `blind-chip${blindActive ? ' is-active' : ''}`,
              'aria-pressed': String(blindActive),
              title: '开启后默认遮罩正确答案与解析，按 Space 或点击翻开',
              onClick: () => toggleBlindRecite(ctx),
            },
            icon(blindActive ? 'eyeOff' : 'eye', { size: 14 }),
            '默背',
          )
        : null,
    ),
    h(
      'div',
      { className: 'quiz-topbar-right' },
      exam
        ? h(
            'button',
            {
              type: 'button',
              className: 'btn btn-primary btn-sm exam-submit-top-btn',
              disabled: Boolean(q.examSubmitting),
              onClick: () => callRequestExamSubmit(ctx),
            },
            q.examSubmitting ? '交卷中…' : '交卷',
          )
        : null,
      h(
        'button',
        {
          type: 'button',
          className: `icon-btn icon-btn--sm quiz-scratchpad-toggle${ctx.isScratchpadOpen?.() ? ' is-active' : ''}`,
          'aria-label': ctx.isScratchpadOpen?.() ? '收起草稿纸' : '打开草稿纸',
          title: '悬浮草稿纸 (支持 Apple Pencil)',
          'aria-pressed': String(Boolean(ctx.isScratchpadOpen?.())),
          onClick: () => ctx.onToggleScratchpad?.(),
        },
        icon('penTool', { size: 17 }),
      ),
      h(
        'button',
        {
          type: 'button',
          className: 'icon-btn icon-btn--sm quiz-help-btn',
          'aria-label': '快捷键说明',
          title: '快捷键说明 (?)',
          onClick: () => callToggleHelp(ctx),
        },
        icon('keyboard', { size: 17 }),
      ),
      h(
        'button',
        {
          type: 'button',
          className: `icon-btn icon-btn--sm quiz-companion-toggle${companionOpen ? ' is-active' : ''}`,
          'aria-label': companionOpen ? '收起伴学栏' : '展开伴学栏',
          title: '展开 / 折叠伴学栏 (G)',
          'aria-pressed': String(companionOpen),
          onClick: () => callToggleCompanion(ctx),
        },
        icon('panelRight', { size: 17 }),
      ),
    ),
  );
}

function renderRecentHistory(history) {
  if (!Array.isArray(history) || history.length === 0) return null;
  const recent = history.slice(-5);
  const desc = recent.map((ok) => (ok ? '对' : '错')).join('、');
  return h(
    'span',
    {
      className: 'recent-history-dots',
      title: `近 ${recent.length} 次作答：${desc}`,
      'aria-label': `近 ${recent.length} 次作答：${desc}`,
    },
    ...recent.map((ok) =>
      h('i', { className: `history-dot ${ok ? 'is-correct' : 'is-wrong'}`, 'aria-hidden': 'true' }),
    ),
  );
}

function renderXPairHeader(ctx, question) {
  const state = ctx.state;
  const group = question.group || {};
  const gid = getGroupId(question) ?? `xpair-${question.id}`;
  const siblings = resolveXPairSiblings(state, question);
  const currentIdx = state.quiz.currentIndex;

  let posInGroup = siblings.findIndex((s) => s.questionId === question.id || s.index === currentIdx);
  if (posInGroup < 0) {
    posInGroup = Math.max(0, (Number(group.groupOrder) || 1) - 1);
  }
  const totalInGroup = Number(group.totalInGroup) > 0
    ? Number(group.totalInGroup)
    : Math.max(siblings.length, posInGroup + 1, 1);

  const sharedStem = typeof group.sharedStem === 'string' ? group.sharedStem.trim() : '';
  const stemCollapsed = ctx.state.quiz.groupCollapsedById.has(gid);

  const showResult = !isExamMode(state) || canShowExamAnswer(state);
  const siblingsRow = siblings.length > 0
    ? h(
        'div',
        { className: 'xpair-siblings', role: 'navigation', 'aria-label': '同组小题跳转' },
        ...siblings.map((sib, i) => {
          const isActive = sib.index === currentIdx || sib.questionId === question.id;
          const attempt = sib.question?.state?.lastAttempt || null;
          const classes = ['xpair-sibling-pill'];
          if (isActive) classes.push('is-active');
          if (attempt) {
            if (showResult) {
              classes.push(attempt.isCorrect ? 'is-correct' : 'is-wrong');
            } else {
              classes.push('is-answered');
            }
          }
          const statusDesc = attempt
            ? (showResult ? (attempt.isCorrect ? '答对' : '答错') : '已作答')
            : '未作答';
          const pillNum = sib.order || i + 1;
          return h(
            'button',
            {
              type: 'button',
              className: classes.join(' '),
              'aria-current': isActive ? 'true' : null,
              'aria-label': `第 ${pillNum} 小题，${statusDesc}`,
              title: `第 ${pillNum} 小题 · ${statusDesc}`,
              onClick: () => goToIndex(ctx, sib.index),
            },
            String(pillNum),
          );
        }),
      )
    : null;

  return h(
    'section',
    { className: 'xpair-header', 'aria-label': 'X型配对题组信息' },
    h(
      'div',
      { className: 'xpair-header-top' },
      h('span', { className: 'xpair-badge' }, 'X型配对 · 共用备选答案'),
      h('span', { className: 'xpair-position' }, `第 ${posInGroup + 1} / ${totalInGroup} 小题`),
    ),
    siblingsRow,
    sharedStem
      ? h(
          'button',
          {
            type: 'button',
            className: 'xpair-stem-toggle',
            'aria-expanded': String(!stemCollapsed),
            onClick: () => {
              if (stemCollapsed) ctx.state.quiz.groupCollapsedById.delete(gid);
              else ctx.state.quiz.groupCollapsedById.add(gid);
              notifyStateChange(ctx, { refreshMain: true, refreshCompanion: false });
            },
          },
          h('span', null, stemCollapsed ? '展开共用题干' : '收起共用题干'),
          icon('chevronDown', { size: 14, className: `material-chevron${stemCollapsed ? ' is-rotated' : ''}` }),
        )
      : null,
    sharedStem && !stemCollapsed
      ? h('div', { className: 'xpair-shared-stem pre-wrap' }, sharedStem)
      : null,
  );
}

function renderMaterialGroup(ctx, question) {
  const group = question.group;
  if (!group || !group.sharedStem) return null;
  const gid = getGroupId(question) ?? `g-${question.id}`;
  const collapsed = ctx.state.quiz.groupCollapsedById.has(gid);
  const gType = group.groupType || group.type;
  const label = gType === 'SHARED_OPTIONS' ? '共用备选答案' : '公共材料';
  const orderBadge = group.groupOrder ? `第 ${group.groupOrder} 小题` : null;

  return h(
    'section',
    { className: `material-card${collapsed ? ' is-collapsed' : ''}` },
    h(
      'button',
      {
        type: 'button',
        className: 'material-head',
        'aria-expanded': String(!collapsed),
        onClick: () => {
          if (collapsed) ctx.state.quiz.groupCollapsedById.delete(gid);
          else ctx.state.quiz.groupCollapsedById.add(gid);
          notifyStateChange(ctx, { refreshMain: true, refreshCompanion: false });
        },
      },
      h(
        'div',
        { className: 'material-title-wrap' },
        h('span', { className: 'material-badge' }, label),
        orderBadge ? h('span', { className: 'material-order' }, orderBadge) : null,
      ),
      icon('chevronDown', { size: 16, className: `material-chevron${collapsed ? ' is-rotated' : ''}` }),
    ),
    collapsed ? null : h('div', { className: 'material-body pre-wrap' }, group.sharedStem),
  );
}

function renderImages(ctx, question) {
  if (!Array.isArray(question.images) || question.images.length === 0) return null;
  const safeItems = question.images
    .map((img) => ({
      url: resolveSafeImageUrl(img?.fileName, img?.url),
      fileName: img?.fileName || '题图',
    }))
    .filter((item) => Boolean(item.url));

  if (safeItems.length === 0) return null;

  return h(
    'div',
    { className: `question-images count-${Math.min(safeItems.length, 3)}` },
    ...safeItems.map((item) =>
      h(
        'button',
        {
          type: 'button',
          className: 'question-image-btn',
          'aria-label': '点击放大查看题图',
          onClick: () => callOpenLightbox(ctx, item),
        },
        h('img', {
          src: item.url,
          alt: '题目配图',
          loading: 'lazy',
          decoding: 'async',
        }),
        h('span', { className: 'image-zoom-hint', 'aria-hidden': 'true' }, icon('zoomIn', { size: 15 })),
      ),
    ),
  );
}

function renderOptions(ctx, question) {
  const state = ctx.state;
  const options = getEffectiveOptions(question);
  const attempt = question.state?.lastAttempt || null;
  const exam = isExamMode(state);
  const showAns = canShowExamAnswer(state);
  const isRecite = !exam && state.quiz.practiceMode === 'recite';
  const blindMasked = isBlindMasked(state, question);
  const reveal = (!exam || showAns) && (Boolean(attempt) || isRecite) && !blindMasked;
  const eliminated = getEliminatedSet(state, question.id);
  const multiDraft = getMultiDraftSet(state, question.id);

  const correctSet = new Set();
  if (question.type === 'JUDGE') {
    const norm = normalizeJudgeValue(question.answer);
    if (norm) correctSet.add(norm);
  } else {
    for (const ch of normalizeLetters(question.answer)) correctSet.add(ch);
  }

  const userSet = new Set();
  if (attempt) {
    if (question.type === 'JUDGE') {
      const norm = normalizeJudgeValue(attempt.answer);
      if (norm) userSet.add(norm);
    } else {
      for (const ch of normalizeLetters(attempt.answer)) userSet.add(ch);
    }
  }

  const list = h(
    'div',
    { className: `options-list${question.type === 'JUDGE' ? ' is-judge' : ''}` },
    ...options.map((opt, idx) => {
      const isCorrect = correctSet.has(opt.label);
      const isPicked = attempt
        ? (question.type === 'MULTI' && !reveal && multiDraft.size > 0 ? multiDraft.has(opt.label) : userSet.has(opt.label))
        : multiDraft.has(opt.label);
      const isElim = eliminated.has(opt.label);

      const classes = ['option-row'];
      if (isPicked && !reveal && !blindMasked) classes.push('is-selected');
      if (isElim && !reveal && !isRecite) classes.push('is-eliminated');
      if (reveal) {
        if (isCorrect) {
          classes.push(attempt && !isPicked && question.type === 'MULTI' ? 'is-missed' : 'is-correct');
        } else if (attempt && isPicked) {
          classes.push('is-wrong');
        }
      }

      const canEliminate = !reveal && !isRecite && question.type !== 'JUDGE';
      const isDisabled = reveal || isRecite || isQuestionSubmitting(state, question.id);

      return h(
        'div',
        { className: classes.join(' '), dataset: { optionIndex: String(idx) } },
        h(
          'button',
          {
            type: 'button',
            className: 'option-main',
            disabled: isDisabled,
            'aria-pressed': String(isPicked),
            onClick: () => handleOptionClick(ctx, idx),
          },
          h('span', { className: 'option-badge' }, opt.badge),
          h('span', { className: 'option-text pre-wrap' }, opt.text),
          reveal && isCorrect
            ? h('span', { className: 'option-status-icon is-correct' }, icon('check', { size: 17 }))
            : reveal && attempt && isPicked && !isCorrect
              ? h('span', { className: 'option-status-icon is-wrong' }, icon('close', { size: 17 }))
              : null,
        ),
        canEliminate
          ? h(
              'button',
              {
                type: 'button',
                className: `option-elim-btn${isElim ? ' is-active' : ''}`,
                title: isElim ? `恢复选项 ${opt.badge} (Shift+${opt.badge})` : `排除选项 ${opt.badge} (Shift+${opt.badge})`,
                'aria-label': isElim ? `恢复选项 ${opt.badge}` : `排除选项 ${opt.badge}`,
                onClick: (e) => {
                  e.stopPropagation();
                  toggleEliminateIndex(ctx, idx);
                },
              },
              icon('slash', { size: 15 }),
            )
          : null,
      );
    }),
  );

  const actions = [];
  if (question.type === 'MULTI' && !reveal && !isRecite) {
    actions.push(
      h(
        'div',
        { className: 'question-action-row' },
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-primary btn-lg btn-multi-confirm',
            disabled: isQuestionSubmitting(state, question.id) || multiDraft.size === 0,
            onClick: () => submitMulti(ctx, question),
          },
          isQuestionSubmitting(state, question.id)
            ? '提交中…'
            : `确认答案${multiDraft.size > 0 ? ` (${Array.from(multiDraft).sort().join('')})` : ''}`,
        ),
      ),
    );
  }

  return h('div', { className: 'options-block' }, list, ...actions);
}

function renderFill(ctx, question) {
  const state = ctx.state;
  const attempt = question.state?.lastAttempt || null;
  const exam = isExamMode(state);
  const showAns = canShowExamAnswer(state);
  const isRecite = !exam && state.quiz.practiceMode === 'recite';
  const reveal = (!exam || showAns) && (Boolean(attempt) || isRecite);
  const draft = getFillDraft(state, question);
  const count = draft.length;

  const inputs = draft.map((val, idx) => {
    const input = h('input', {
      type: 'text',
      className: 'fill-input',
      placeholder: count > 1 ? `第 ${idx + 1} 空` : '输入答案',
      value: val,
      disabled: reveal || isQuestionSubmitting(state, question.id),
      autocomplete: 'off',
      autocapitalize: 'off',
      spellcheck: 'false',
      onInput: (e) => {
        draft[idx] = e.target.value;
        if (exam && !showAns && question.state?.lastAttempt) {
          question.state.lastAttempt = null;
          const submitBtn = e.target.closest('.fill-block')?.querySelector('.question-action-row .btn-primary');
          if (submitBtn && !isQuestionSubmitting(state, question.id)) {
            submitBtn.textContent = '保存本题答案';
          }
          notifyStateChange(ctx, { refreshMain: false, refreshCompanion: true });
        }
        scheduleQuizSnapshotSave(state.quiz);
        if (exam) {
          emitExamDraftChange(ctx, 'input', { questionId: question.id });
        }
      },
      onKeydown: (e) => {
        if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
          e.preventDefault();
          if (idx < count - 1) {
            const nextEl = e.target.closest('.fill-list')?.querySelectorAll('.fill-input')[idx + 1];
            if (nextEl) nextEl.focus();
          } else {
            submitFill(ctx, question);
          }
        }
      },
    });
    return h(
      'label',
      { className: 'fill-row' },
      count > 1 ? h('span', { className: 'fill-index' }, `${idx + 1}`) : null,
      input,
    );
  });

  return h(
    'div',
    { className: 'fill-block' },
    h('div', { className: 'fill-list' }, ...inputs),
    !reveal
      ? h(
          'div',
          { className: 'question-action-row' },
          h(
            'button',
            {
              type: 'button',
              className: 'btn btn-primary btn-lg',
              disabled: isQuestionSubmitting(state, question.id),
              onClick: () => submitFill(ctx, question),
            },
            isQuestionSubmitting(state, question.id)
              ? '提交中…'
              : exam && attempt
                ? '更新本题答案'
                : exam
                  ? '保存本题答案'
                  : '提交答案',
          ),
        )
      : null,
  );
}

function renderEssay(ctx, question) {
  const state = ctx.state;
  const attempt = question.state?.lastAttempt || null;
  const exam = isExamMode(state);
  const isRecite = !exam && state.quiz.practiceMode === 'recite';
  const revealed = Boolean(attempt) || isRecite || state.quiz.essayRevealedByQuestion.has(question.id);
  const draftText = getEssayDraft(state, question);

  const textarea = h('textarea', {
    className: 'essay-textarea',
    rows: 4,
    placeholder: exam ? '输入本题作答内容，可点击下方查看参考答案进行自评' : '可先写下要点或作答思路（选填）',
    value: draftText,
    disabled: isQuestionSubmitting(state, question.id),
    onInput: (e) => {
      state.quiz.essayDraftByQuestion.set(question.id, e.target.value);
      scheduleQuizSnapshotSave(state.quiz);
      if (exam) {
        emitExamDraftChange(ctx, 'input', { questionId: question.id });
      }
    },
  });

  const controls = [];
  if (!revealed) {
    controls.push(
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-primary btn-lg',
          onClick: () => revealEssay(ctx, question),
        },
        icon('eye', { size: 17 }),
        exam ? '查看参考答案并自评' : '查看参考答案',
      ),
    );
  } else if (!isRecite && (!attempt || (exam && !canShowExamAnswer(state)))) {
    controls.push(
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-success btn-lg',
          disabled: isQuestionSubmitting(state, question.id),
          onClick: () => gradeEssay(ctx, question, true),
        },
        icon('checkCircle', { size: 17 }),
        attempt?.isCorrect === true ? '已自评：答对了' : '答对了',
      ),
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-danger btn-lg',
          disabled: isQuestionSubmitting(state, question.id),
          onClick: () => gradeEssay(ctx, question, false),
        },
        icon('xCircle', { size: 17 }),
        attempt?.isCorrect === false ? '已自评：需加强' : '需加强',
      ),
    );
  }

  return h(
    'div',
    { className: 'essay-block' },
    textarea,
    controls.length > 0 ? h('div', { className: 'question-action-row' }, ...controls) : null,
  );
}

function renderBlindMask(ctx) {
  return h(
    'section',
    { className: 'blind-recite-mask' },
    h('div', { className: 'blind-mask-icon' }, icon('eyeOff', { size: 22 })),
    h('div', { className: 'blind-mask-title' }, '默背模式 · 答案与解析已遮罩'),
    h('p', { className: 'blind-mask-hint' }, '先在心里回忆要点与答案，再点击或按 Space 翻开核对'),
    h(
      'button',
      {
        type: 'button',
        className: 'btn btn-primary btn-lg',
        onClick: () => revealBlindRecite(ctx),
      },
      icon('eye', { size: 17 }),
      '翻开答案',
    ),
  );
}

function renderMistakeReasonBar(ctx, question) {
  const current = question.mistakeReason || null;
  return h(
    'div',
    { className: 'mistake-reason-bar', role: 'group', 'aria-label': '标记错因' },
    h('span', { className: 'mistake-reason-label' }, '错因'),
    ...MISTAKE_REASONS.map((item) => {
      const active = current === item.value;
      return h(
        'button',
        {
          type: 'button',
          className: `mistake-reason-chip${active ? ' is-active' : ''}`,
          'aria-pressed': String(active),
          onClick: () => updateMistakeReason(ctx, question, item.value),
        },
        item.label,
      );
    }),
  );
}

function renderExplanation(ctx, question) {
  const state = ctx.state;
  const attempt = question.state?.lastAttempt || null;
  const exam = isExamMode(state);
  const showAns = canShowExamAnswer(state);
  const isRecite = !exam && state.quiz.practiceMode === 'recite';
  const essayRevealed = question.type === 'ESSAY' && state.quiz.essayRevealedByQuestion.has(question.id);

  if (!exam && isBlindMasked(state, question)) {
    return renderBlindMask(ctx);
  }

  // In EXAM mode without showAnswerAfterAnswer:
  // - Never reveal objective answers/explanations (show neutral saved notice once answered)
  // - Allow ESSAY reference answer to show ONLY when user clicked "查看参考答案并自评"
  if (exam && !showAns) {
    if (question.type === 'ESSAY' && (essayRevealed || attempt)) {
      const correctDisplay = formatAnswerDisplay(question, question.answer);
      return h(
        'section',
        { className: 'explanation-card is-neutral' },
        h(
          'div',
          { className: 'explanation-head' },
          h(
            'div',
            { className: 'explanation-title' },
            icon('book', { size: 18 }),
            h('span', null, '参考答案（自评依据）'),
          ),
        ),
        h(
          'div',
          { className: 'answer-summary-grid' },
          h(
            'div',
            { className: 'answer-summary-item' },
            h('span', { className: 'answer-summary-label' }, '参考答案'),
            h('span', { className: 'answer-summary-value is-correct pre-wrap' }, correctDisplay || '（未录入答案）'),
          ),
        ),
        attempt
          ? h(
              'div',
              { className: 'explanation-body' },
              h('div', { className: 'explanation-label' }, attempt.isCorrect ? '当前自评：答对了' : '当前自评：需加强'),
            )
          : null,
      );
    }
    if (attempt) {
      return h(
        'section',
        { className: 'explanation-card is-neutral' },
        h(
          'div',
          { className: 'explanation-head' },
          h(
            'div',
            { className: 'explanation-title' },
            icon('checkCircle', { size: 18 }),
            h('span', null, '已保存本题作答，交卷后统一判分'),
          ),
        ),
      );
    }
    return null;
  }

  if (!attempt && !isRecite && !essayRevealed) return null;

  const correctDisplay = formatAnswerDisplay(question, question.answer);
  const userDisplay = attempt ? formatAnswerDisplay(question, attempt.answer) : '';
  const isCorrect = attempt ? Boolean(attempt.isCorrect) : null;

  const toneClass = attempt
    ? (isCorrect ? 'is-correct' : 'is-wrong')
    : 'is-neutral';

  const autoBanner = (!exam && pendingAutoAdvanceMeta && isCorrect)
    ? h(
        'div',
        { className: 'auto-advance-strip' },
        h(
          'div',
          { className: 'auto-advance-bar' },
          h('div', {
            className: 'auto-advance-fill',
            style: { animationDuration: `${pendingAutoAdvanceMeta.delayMs}ms` },
          }),
        ),
        h(
          'div',
          { className: 'auto-advance-meta' },
          h('span', null, '即将切至下一题'),
          h(
            'button',
            {
              type: 'button',
              className: 'text-btn',
              onClick: () => cancelAutoAdvance(ctx, true),
            },
            '留在本题',
          ),
        ),
      )
    : null;

  const headerTitle = attempt
    ? (isCorrect ? '回答正确' : '回答有误')
    : '参考答案与解析';

  const metaChips = [];
  if (question.knowledgePoint) {
    metaChips.push(h('span', { className: 'meta-pill is-kp' }, question.knowledgePoint));
  }
  for (const tag of parseTags(question.tags)) {
    metaChips.push(h('span', { className: 'meta-pill' }, `#${tag}`));
  }

  const answerRow = h(
    'div',
    { className: 'answer-summary-grid' },
    h(
      'div',
      { className: 'answer-summary-item' },
      h('span', { className: 'answer-summary-label' }, '正确答案'),
      h('span', { className: 'answer-summary-value is-correct pre-wrap' }, correctDisplay || '（未录入答案）'),
    ),
    attempt && question.type !== 'ESSAY'
      ? h(
          'div',
          { className: 'answer-summary-item' },
          h('span', { className: 'answer-summary-label' }, '你的作答'),
          h(
            'span',
            { className: `answer-summary-value ${isCorrect ? 'is-correct' : 'is-wrong'} pre-wrap` },
            userDisplay || '—',
          ),
        )
      : null,
  );

  const canResolveWrong = !exam && Boolean(question.state?.isWrongPending);
  const showMistakeReasons = !exam && Boolean(attempt && !isCorrect && !isRecite);

  return h(
    'section',
    { className: `explanation-card ${toneClass}` },
    autoBanner,
    h(
      'div',
      { className: 'explanation-head' },
      h(
        'div',
        { className: 'explanation-title' },
        icon(attempt ? (isCorrect ? 'checkCircle' : 'xCircle') : 'book', { size: 18 }),
        h('span', null, headerTitle),
      ),
      h(
        'div',
        { className: 'explanation-head-actions' },
        canResolveWrong
          ? h(
              'button',
              {
                type: 'button',
                className: 'chip-action',
                onClick: () => resolveWrong(ctx),
              },
              icon('check', { size: 14 }),
              '移出错题',
            )
          : null,
        !exam && attempt && !isRecite
          ? h(
              'button',
              {
                type: 'button',
                className: 'chip-action',
                onClick: () => resetCurrentAttemptForRetry(ctx),
              },
              icon('refresh', { size: 14 }),
              '重做',
            )
          : null,
      ),
    ),
    showMistakeReasons ? renderMistakeReasonBar(ctx, question) : null,
    answerRow,
    question.explanation
      ? h(
          'div',
          { className: 'explanation-body' },
          h('div', { className: 'explanation-label' }, '解析'),
          h('div', { className: 'explanation-text' }, renderMarkdown(question.explanation)),
        )
      : null,
    metaChips.length > 0 ? h('div', { className: 'explanation-tags' }, ...metaChips) : null,
  );
}

function toggleMaterialCollapse(ctx) {
  const question = currentQuestion(ctx?.state);
  if (!question || !question.group) return;
  const displayType = getQuestionDisplayType(question);
  const sharedStem = typeof question.group.sharedStem === 'string' ? question.group.sharedStem.trim() : '';
  if (!sharedStem) return;
  const gid = getGroupId(question) ?? (displayType === 'X_PAIR' ? `xpair-${question.id}` : `g-${question.id}`);
  const collapsedSet = ctx.state.quiz.groupCollapsedById;
  if (collapsedSet.has(gid)) {
    collapsedSet.delete(gid);
  } else {
    collapsedSet.add(gid);
  }
  notifyStateChange(ctx, { refreshMain: true, refreshCompanion: false });
}

function jumpGroupSibling(ctx, delta) {
  const state = ctx?.state;
  const question = currentQuestion(state);
  if (!question || !question.group) return;
  const siblings = resolveXPairSiblings(state, question);
  if (siblings.length <= 1) return;
  const currentIdx = state.quiz.currentIndex;
  const pos = siblings.findIndex((s) => s.questionId === question.id || s.index === currentIdx);
  if (pos < 0) return;
  const nextPos = pos + delta;
  if (nextPos < 0 || nextPos >= siblings.length) return;
  goToIndex(ctx, siblings[nextPos].index);
}

function buildActions(ctx) {
  return {
    getCurrentQuestion: () => currentQuestion(ctx.state),
    cancelAutoAdvance: (shouldRender = false) => cancelAutoAdvance(ctx, shouldRender),
    flushSequenceSync: () => flushSequenceSync(ctx.api),
    flush: () => flushSequenceSync(ctx.api),
    goToIndex: (index, opts) => goToIndex(ctx, index, opts),
    prev: () => goToIndex(ctx, ctx.state.quiz.currentIndex - 1),
    onPrev: () => goToIndex(ctx, ctx.state.quiz.currentIndex - 1),
    next: () => goToIndex(ctx, ctx.state.quiz.currentIndex + 1),
    onNext: () => goToIndex(ctx, ctx.state.quiz.currentIndex + 1),
    prevInGroup: () => jumpGroupSibling(ctx, -1),
    onPrevInGroup: () => jumpGroupSibling(ctx, -1),
    nextInGroup: () => jumpGroupSibling(ctx, 1),
    onNextInGroup: () => jumpGroupSibling(ctx, 1),
    toggleMaterialCollapse: () => toggleMaterialCollapse(ctx),
    onToggleMaterial: () => toggleMaterialCollapse(ctx),
    handleOptionClick: (idx) => handleOptionClick(ctx, idx),
    onSelectOption: (idx) => handleOptionClick(ctx, idx),
    handleJudgeShortcut: (val) => handleJudgeShortcut(ctx, val),
    onJudgeShortcut: (val) => handleJudgeShortcut(ctx, val),
    toggleEliminateIndex: (idx) => toggleEliminateIndex(ctx, idx),
    onToggleEliminate: (idx) => toggleEliminateIndex(ctx, idx),
    handlePrimaryEnter: () => handlePrimaryEnter(ctx),
    onPrimaryEnter: () => handlePrimaryEnter(ctx),
    handleForceSubmit: () => handleForceSubmit(ctx),
    onForceSubmit: () => handleForceSubmit(ctx),
    toggleReciteMode: () => toggleReciteMode(ctx),
    toggleBlindRecite: () => toggleBlindRecite(ctx),
    revealBlindRecite: () => revealBlindRecite(ctx),
    handleSpaceShortcut: () => handleSpaceShortcut(ctx),
    onSpace: () => handleSpaceShortcut(ctx),
    toggleFavorite: () => toggleFavorite(ctx),
    onFavorite: () => toggleFavorite(ctx),
    toggleFlag: () => toggleFlag(ctx),
    onFlag: () => toggleFlag(ctx),
    toggleNeedsReview: () => toggleNeedsReview(ctx),
    toggleMastered: () => toggleMastered(ctx),
    onMaster: () => toggleMastered(ctx),
    clearHighlightToolbar: () => hideHighlightToolbar(),
  };
}

/**
 * Render the main quiz column into `root` without touching the companion panel DOM.
 * Returns quiz action handlers for keyboard shortcuts & host coordination.
 * @param {HTMLElement} root
 * @param {any} ctx
 */
export function renderQuizMain(root, ctx) {
  if (!root || !ctx?.state) return null;
  activeCtx = ctx;
  const state = ctx.state;
  const exam = isExamMode(state);

  // Hide stale floating highlight bar on full re-render
  hideHighlightToolbar();

  const actions = buildActions(ctx);
  if (typeof ctx.onRegisterHandlers === 'function') {
    ctx.onRegisterHandlers(actions);
  }
  const topBar = ctx.hideTopbar ? null : renderTopBar(ctx);
  const question = currentQuestion(state);

  if (exam) {
    ensureExamTimerRunning(ctx);
  } else {
    stopExamTimer();
  }

  if (!question) {
    const emptyWrap = h(
      'div',
      { className: 'quiz-main-inner' },
      h(
        'div',
        { className: 'empty-card' },
        h('div', { className: 'empty-title' }, '当前条件下没有题目'),
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-primary',
            onClick: () => (exam ? ctx.onExitToExamHub?.() : callBack(ctx)),
          },
          exam ? '返回模拟考试' : '返回学习工作台',
        ),
      ),
    );
    patchRoot(root, [topBar, emptyWrap].filter(Boolean));
    return actions;
  }

  const total = state.quiz.questions.length;
  const idx = state.quiz.currentIndex;
  ctx.onQuestionShown?.(question.id);
  const st = question.state || {};
  const displayType = getQuestionDisplayType(question);
  const isXPair = displayType === 'X_PAIR';
  const typeLabel = TYPE_SHORT_LABELS[displayType] || displayType;
  const hasNote = Boolean(st.note && String(st.note).trim());
  const hasAi = Boolean(question.hasAiExplanation);
  const aiAllowed = canUseAiForQuestion(state, question);
  const flagged = exam && isQuestionFlagged(state, question.id);
  const needsReview = Boolean(question.needsReview);
  const pointsVal = Number(question.points);

  // Meta bar with recent 5 attempts trajectory & lightweight companion triggers
  const metaBar = h(
    'div',
    { className: 'q-meta-bar' },
    h(
      'div',
      { className: 'q-meta-left' },
      h(
        'span',
        { className: `type-badge type-${String(question.type).toLowerCase()}${isXPair ? ' type-badge-xpair' : ''}` },
        typeLabel,
      ),
      h('span', { className: 'q-index' }, `${idx + 1} / ${total}`),
      exam && Number.isFinite(pointsVal) && pointsVal > 0
        ? h('span', { className: 'status-pill' }, `${formatScore(pointsVal)} 分`)
        : null,
      question.sourceNumber
        ? h('span', { className: 'q-source-num' }, `#${question.sourceNumber}`)
        : null,
      !exam ? renderRecentHistory(question.recentHistory) : null,
      flagged ? h('span', { className: 'status-pill is-flagged' }, '已标疑') : null,
      needsReview ? h('span', { className: 'status-pill is-review' }, '待复核') : null,
      st.lastAttempt?.pendingSync ? h('span', { className: 'status-pill is-warn' }, '待同步') : null,
      !exam && st.isMastered ? h('span', { className: 'status-pill is-master' }, '已斩') : null,
      !exam && st.isWrongPending ? h('span', { className: 'status-pill is-wrong' }, '错题本') : null,
    ),
    h(
      'div',
      { className: 'q-meta-actions' },
      exam
        ? h(
            'button',
            {
              type: 'button',
              className: `tool-btn${flagged ? ' is-flagged' : ''}`,
              dataset: { quizAction: 'flag' },
              title: flagged ? '取消标疑 (F)' : '标疑待复查 (F)',
              'aria-pressed': String(Boolean(flagged)),
              onClick: () => toggleFlag(ctx),
            },
            icon('flag', { size: 16, filled: Boolean(flagged) }),
            h('span', { className: 'tool-label' }, flagged ? '已标疑' : '标疑'),
          )
        : null,
      !exam
        ? h(
            'button',
            {
              type: 'button',
              className: `tool-btn${needsReview ? ' is-review' : ''}`,
              dataset: { quizAction: 'review' },
              title: needsReview ? '取消待复核标记' : '标记题目为待复核',
              'aria-pressed': String(needsReview),
              onClick: () => toggleNeedsReview(ctx),
            },
            icon('alert', { size: 16 }),
            h('span', { className: 'tool-label' }, needsReview ? '已标复核' : '待复核'),
          )
        : null,
      h(
        'button',
        {
          type: 'button',
          className: `tool-btn${st.isFavorite ? ' is-fav' : ''}`,
          dataset: { quizAction: 'favorite' },
          title: st.isFavorite ? '取消收藏 (S)' : '收藏本题 (S)',
          'aria-pressed': String(Boolean(st.isFavorite)),
          onClick: () => toggleFavorite(ctx),
        },
        icon('star', { size: 16, filled: Boolean(st.isFavorite) }),
        h('span', { className: 'tool-label' }, st.isFavorite ? '已收藏' : '收藏'),
      ),
      aiAllowed
        ? h(
            'button',
            {
              type: 'button',
              className: `tool-btn${hasAi ? ' is-ai-cached' : ''}`,
              dataset: { quizAction: 'ai' },
              title: '打开 AI 助教 (A)',
              onClick: () => callOpenAi(ctx),
            },
            icon('sparkles', { size: 16 }),
            h('span', { className: 'tool-label' }, 'AI'),
          )
        : null,
      h(
        'button',
        {
          type: 'button',
          className: `tool-btn${hasNote ? ' is-active' : ''}`,
          dataset: { quizAction: 'note' },
          title: '打开笔记 (N)',
          onClick: () => callFocusNote(ctx),
        },
        icon('note', { size: 16 }),
        h('span', { className: 'tool-label' }, hasNote ? '有笔记' : '笔记'),
      ),
      !exam
        ? h(
            'button',
            {
              type: 'button',
              className: `tool-btn${st.isMastered ? ' is-master' : ''}`,
              title: st.isMastered ? '恢复本题 (X)' : '斩题 (X)',
              'aria-pressed': String(Boolean(st.isMastered)),
              onClick: () => toggleMastered(ctx),
            },
            icon('scissors', { size: 16 }),
            h('span', { className: 'tool-label' }, st.isMastered ? '恢复' : '斩题'),
          )
        : null,
    ),
  );

  const conflictBanner = renderConflictBanner(ctx);

  const materialCard = isXPair
    ? renderXPairHeader(ctx, question)
    : renderMaterialGroup(ctx, question);

  // Highlightable stem using pure DOM safe renderer
  const stemEl = h(
    'h1',
    { className: 'q-stem q-stem--highlightable pre-wrap' },
    renderHighlightedText(question.stem || '（题干为空）', question.highlights || [], ''),
  );
  attachStemSelectionHandlers(ctx, question, stemEl);

  const stemHintRow = Array.isArray(question.highlights) && question.highlights.length > 0
    ? h(
        'div',
        { className: 'q-highlight-meta' },
        h('span', { className: 'q-hl-badge' }, icon('highlight', { size: 12 }), `已高亮 ${question.highlights.length} 处`),
        h(
          'button',
          {
            type: 'button',
            className: 'text-btn q-hl-clear-link',
            onClick: () => clearStemHighlights(ctx, question),
          },
          '清除',
        ),
      )
    : null;

  const imagesEl = renderImages(ctx, question);

  let interactionEl = null;
  if (question.type === 'FILL') {
    interactionEl = renderFill(ctx, question);
  } else if (question.type === 'ESSAY') {
    interactionEl = renderEssay(ctx, question);
  } else {
    interactionEl = renderOptions(ctx, question);
  }

  const explanationEl = renderExplanation(ctx, question);

  // Lightweight note badge (no inline textarea drawer in V2 — redirects to companion panel)
  const noteBadgeEl = hasNote
    ? h(
        'button',
        {
          type: 'button',
          className: 'saved-note-preview',
          title: '点击在右侧伴学栏编辑笔记',
          onClick: () => callFocusNote(ctx),
        },
        h('span', { className: 'saved-note-icon' }, icon('note', { size: 15 })),
        h('span', { className: 'saved-note-text pre-wrap' }, st.note),
        h('span', { className: 'saved-note-jump' }, '编辑'),
      )
    : null;

  const isLast = idx >= total - 1;
  const navBar = h(
    'div',
    { className: 'q-nav-bar' },
    h(
      'button',
      {
        type: 'button',
        className: 'btn btn-secondary',
        disabled: idx === 0,
        onClick: () => goToIndex(ctx, idx - 1),
      },
      icon('back', { size: 16 }),
      '上一题',
    ),
    exam && !isLast
      ? h(
          'button',
          {
            type: 'button',
            className: 'btn btn-secondary exam-nav-submit-btn',
            disabled: Boolean(state.quiz.examSubmitting),
            onClick: () => callRequestExamSubmit(ctx),
          },
          icon('clipboardCheck', { size: 15 }),
          state.quiz.examSubmitting ? '交卷中…' : '交卷',
        )
      : h('span', { className: 'q-nav-mode' }, MODE_LABELS[state.quiz.mode] || state.quiz.mode),
    exam && isLast
      ? h(
          'button',
          {
            type: 'button',
            className: 'btn btn-primary exam-nav-submit-btn',
            disabled: Boolean(state.quiz.examSubmitting),
            onClick: () => callRequestExamSubmit(ctx),
          },
          icon('clipboardCheck', { size: 15 }),
          state.quiz.examSubmitting ? '交卷中…' : '完成并交卷',
        )
      : h(
          'button',
          {
            type: 'button',
            className: !isLast ? 'btn btn-primary' : 'btn btn-secondary',
            disabled: isLast,
            onClick: () => goToIndex(ctx, idx + 1),
          },
          !isLast ? '下一题' : '已到末题',
          icon('next', { size: 16 }),
        ),
  );

  // Compact mobile bottom toolbar (visible < 960px via CSS)
  const mobileBar = h(
    'div',
    { className: 'quiz-mobile-bar' },
    h(
      'button',
      {
        type: 'button',
        className: 'mobile-bar-btn',
        disabled: idx === 0,
        onClick: () => goToIndex(ctx, idx - 1),
      },
      icon('back', { size: 18 }),
      h('span', null, '上一题'),
    ),
    h(
      'button',
      {
        type: 'button',
        className: 'mobile-bar-btn',
        onClick: () => callOpenSheetMobile(ctx),
      },
      icon('grid', { size: 17 }),
      h('span', null, `${idx + 1}/${total}`),
    ),
    exam
      ? h(
          'button',
          {
            type: 'button',
            className: `mobile-bar-btn${flagged ? ' is-flagged' : ''}`,
            dataset: { quizAction: 'flag' },
            onClick: () => toggleFlag(ctx),
          },
          icon('flag', { size: 17, filled: Boolean(flagged) }),
          h('span', null, flagged ? '已标疑' : '标疑'),
        )
      : h(
          'button',
          {
            type: 'button',
            className: `mobile-bar-btn${hasAi ? ' is-accent' : ''}`,
            onClick: () => callOpenAi(ctx),
          },
          icon('sparkles', { size: 17 }),
          h('span', null, 'AI'),
        ),
    exam
      ? h(
          'button',
          {
            type: 'button',
            className: 'mobile-bar-btn is-primary',
            disabled: Boolean(state.quiz.examSubmitting),
            onClick: () => callRequestExamSubmit(ctx),
          },
          icon('clipboardCheck', { size: 17 }),
          h('span', null, '交卷'),
        )
      : h(
          'button',
          {
            type: 'button',
            className: `mobile-bar-btn${hasNote ? ' is-accent' : ''}`,
            onClick: () => callFocusNote(ctx),
          },
          icon('note', { size: 17 }),
          h('span', null, '笔记'),
        ),
    h(
      'button',
      {
        type: 'button',
        className: `mobile-bar-btn${!isLast ? ' is-primary' : ''}`,
        disabled: isLast,
        onClick: () => goToIndex(ctx, idx + 1),
      },
      icon('next', { size: 18 }),
      h('span', null, '下一题'),
    ),
  );

  const card = h(
    'article',
    { className: 'question-card' },
    metaBar,
    materialCard,
    stemEl,
    stemHintRow,
    imagesEl,
    interactionEl,
  );

  const inner = h('div', { className: 'quiz-main-inner' });
  inner.append(...[conflictBanner, card, explanationEl, noteBadgeEl, navBar].filter(Boolean));

  patchRoot(root, [topBar, inner, mobileBar].filter(Boolean));
  return actions;
}

export function getQuizActions() {
  return activeCtx ? buildActions(activeCtx) : null;
}
