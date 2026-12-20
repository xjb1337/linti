/**
 * Quiz renderer and interaction controller supporting all 5 question types,
 * material groups, option elimination, recite mode, auto-advance,
 * inline notes, image lightbox, and debounced sequence position sync.
 */

import { generateSubmissionId, resolveSafeImageUrl } from './api.js';
import {
  h,
  icon,
  clearChildren,
  TYPE_SHORT_LABELS,
  MODE_LABELS,
  encodeEssayAnswer,
  stripEssayPrefix,
  normalizeJudgeValue,
  formatAnswerDisplay,
} from './state.js';

const DEFAULT_JUDGE_OPTIONS = [
  { label: 'true', badge: 'T', text: '正确' },
  { label: 'false', badge: 'F', text: '错误' },
];

function normalizeLetters(raw) {
  return String(raw ?? '')
    .toUpperCase()
    .replace(/[^A-H]/g, '')
    .split('')
    .filter((ch, idx, arr) => arr.indexOf(ch) === idx)
    .sort()
    .join('');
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
  // Fall back to counting blank placeholders in stem if acceptedAnswers isn't structured.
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

/**
 * Create the quiz interaction controller bound to app state and API.
 * @param {{
 *   state: any,
 *   api: any,
 *   toast: (msg: string, tone?: 'info' | 'success' | 'error') => void,
 *   onRender: () => void,
 *   onOpenLightbox: (img: { url: string, fileName: string }) => void,
 *   onRefreshSheet: () => void,
 * }} deps
 */
export function createQuizController(deps) {
  const { state, api, toast, onRender, onOpenLightbox, onRefreshSheet } = deps;

  let autoAdvanceTimer = null;
  let seqSyncTimer = null;
  let pendingSeqSync = null; // { bankId, index }
  let pendingAutoAdvanceMeta = null; // { delayMs }

  function currentQuestion() {
    const q = state.quiz;
    if (!q.questions || q.questions.length === 0) return null;
    return q.questions[q.currentIndex] || null;
  }

  function cancelAutoAdvance(shouldRender = false) {
    if (autoAdvanceTimer !== null) {
      window.clearTimeout(autoAdvanceTimer);
      autoAdvanceTimer = null;
    }
    const hadPending = pendingAutoAdvanceMeta !== null;
    pendingAutoAdvanceMeta = null;
    if (shouldRender && hadPending) {
      onRender();
    }
  }

  function scheduleAutoAdvance() {
    cancelAutoAdvance(false);
    const prefs = state.preferences || {};
    if (!prefs.autoAdvanceOnCorrect) return;
    if (state.quiz.practiceMode === 'recite') return;
    if (state.quiz.currentIndex >= state.quiz.questions.length - 1) return;

    const delayMs = Math.max(400, Number(prefs.autoAdvanceDelayMs) || 1200);
    pendingAutoAdvanceMeta = { delayMs };
    autoAdvanceTimer = window.setTimeout(() => {
      autoAdvanceTimer = null;
      pendingAutoAdvanceMeta = null;
      if (state.view === 'quiz' && state.quiz.currentIndex < state.quiz.questions.length - 1) {
        goToIndex(state.quiz.currentIndex + 1);
      }
    }, delayMs);
  }

  function scheduleSequenceSync(bankId, index) {
    if (state.quiz.mode !== 'SEQUENCE' || !bankId) return;
    pendingSeqSync = { bankId, index };
    if (seqSyncTimer !== null) {
      window.clearTimeout(seqSyncTimer);
    }
    seqSyncTimer = window.setTimeout(() => {
      flushSequenceSync();
    }, 420);
  }

  function flushSequenceSync() {
    if (seqSyncTimer !== null) {
      window.clearTimeout(seqSyncTimer);
      seqSyncTimer = null;
    }
    if (!pendingSeqSync) return;
    const { bankId, index } = pendingSeqSync;
    pendingSeqSync = null;
    api.saveSequencePosition(bankId, index).catch(() => {
      // Non-blocking background sync.
    });
  }

  function goToIndex(index, opts = {}) {
    const total = state.quiz.questions.length;
    if (total === 0) return;
    const target = Math.max(0, Math.min(total - 1, index));
    if (target === state.quiz.currentIndex && !opts.force) return;
    cancelAutoAdvance(false);
    state.quiz.currentIndex = target;
    state.quiz.noteOpen = false;
    state.quiz.sheetOpenMobile = false;
    scheduleSequenceSync(state.quiz.bankId, target);
    onRender();
    window.scrollTo({ top: 0, behavior: 'auto' });
  }

  function getEliminatedSet(questionId) {
    let set = state.quiz.eliminatedByQuestion.get(questionId);
    if (!set) {
      set = new Set();
      state.quiz.eliminatedByQuestion.set(questionId, set);
    }
    return set;
  }

  function getMultiDraftSet(questionId) {
    let set = state.quiz.multiDraftByQuestion.get(questionId);
    if (!set) {
      set = new Set();
      state.quiz.multiDraftByQuestion.set(questionId, set);
    }
    return set;
  }

  function getFillDraft(question) {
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

  function getEssayDraft(question) {
    if (!state.quiz.essayDraftByQuestion.has(question.id)) {
      const initial = question.state?.lastAttempt?.answer
        ? stripEssayPrefix(question.state.lastAttempt.answer)
        : '';
      state.quiz.essayDraftByQuestion.set(question.id, initial);
    }
    return state.quiz.essayDraftByQuestion.get(question.id) || '';
  }

  async function submitAnswer(question, rawAnswer, opts = {}) {
    if (!question || state.quiz.submittingId !== null) return;
    if (state.quiz.practiceMode === 'recite') return;

    cancelAutoAdvance(false);
    const submissionId = generateSubmissionId();
    state.quiz.submittingId = question.id;
    onRender();

    try {
      const res = await api.submitAnswer({
        submissionId,
        bankId: state.quiz.bankId || question.bankId,
        questionId: question.id,
        mode: state.quiz.mode,
        answer: rawAnswer,
        currentIndex: state.quiz.currentIndex,
        roundStartedAt: state.quiz.roundStartedAt,
        answerViewed: Boolean(opts.answerViewed),
      });

      if (!question.state) question.state = {};
      question.state.lastAttempt = {
        answer: rawAnswer,
        isCorrect: Boolean(res.isCorrect),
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

      if (opts.allowAutoAdvance && res.isCorrect && (question.type === 'SINGLE' || question.type === 'JUDGE')) {
        scheduleAutoAdvance();
      }
    } catch (err) {
      toast(err.message || '提交失败，请重试', 'error');
    } finally {
      state.quiz.submittingId = null;
      onRender();
      onRefreshSheet();
    }
  }

  function handleOptionClick(optionIndex) {
    const question = currentQuestion();
    if (!question) return;
    if (state.quiz.practiceMode === 'recite') return;
    if (question.state?.lastAttempt) return;
    if (question.type !== 'SINGLE' && question.type !== 'MULTI' && question.type !== 'JUDGE') return;

    const options = getEffectiveOptions(question);
    const opt = options[optionIndex];
    if (!opt) return;

    const eliminated = getEliminatedSet(question.id);
    if (eliminated.has(opt.label)) {
      eliminated.delete(opt.label);
    }

    if (question.type === 'SINGLE' || question.type === 'JUDGE') {
      submitAnswer(question, opt.label, { allowAutoAdvance: true });
      return;
    }

    // MULTI toggles selection
    const draft = getMultiDraftSet(question.id);
    if (draft.has(opt.label)) {
      draft.delete(opt.label);
    } else {
      draft.add(opt.label);
    }
    onRender();
  }

  function handleJudgeShortcut(value) {
    const question = currentQuestion();
    if (!question || question.type !== 'JUDGE') return;
    if (state.quiz.practiceMode === 'recite' || question.state?.lastAttempt) return;
    submitAnswer(question, value, { allowAutoAdvance: true });
  }

  function toggleEliminateIndex(optionIndex) {
    const question = currentQuestion();
    if (!question) return;
    if (question.type !== 'SINGLE' && question.type !== 'MULTI' && question.type !== 'JUDGE') return;
    const options = getEffectiveOptions(question);
    const opt = options[optionIndex];
    if (!opt) return;

    const eliminated = getEliminatedSet(question.id);
    if (eliminated.has(opt.label)) {
      eliminated.delete(opt.label);
    } else {
      eliminated.add(opt.label);
      if (question.type === 'MULTI') {
        getMultiDraftSet(question.id).delete(opt.label);
      }
    }
    onRender();
  }

  function submitMulti(question) {
    const draft = getMultiDraftSet(question.id);
    if (draft.size === 0) {
      toast('请至少选择一个选项', 'info');
      return;
    }
    const answer = Array.from(draft).sort().join('');
    submitAnswer(question, answer, { allowAutoAdvance: false });
  }

  function submitFill(question) {
    const draft = getFillDraft(question);
    const hasAny = draft.some((v) => v.trim().length > 0);
    if (!hasAny) {
      toast('请输入答案后再提交', 'info');
      return;
    }
    const joined = draft.length === 1
      ? draft[0].trim()
      : draft.map((v) => v.trim()).join('；');
    submitAnswer(question, joined, { allowAutoAdvance: false });
  }

  function revealEssay(question) {
    state.quiz.essayRevealedByQuestion.add(question.id);
    onRender();
  }

  function gradeEssay(question, isCorrect) {
    const draftText = getEssayDraft(question);
    const encoded = encodeEssayAnswer(draftText, isCorrect);
    submitAnswer(question, encoded, { allowAutoAdvance: false, answerViewed: true });
  }

  function handlePrimaryEnter() {
    const question = currentQuestion();
    if (!question) return;
    if (state.quiz.practiceMode === 'recite') {
      goToIndex(state.quiz.currentIndex + 1);
      return;
    }
    if (question.state?.lastAttempt) {
      goToIndex(state.quiz.currentIndex + 1);
      return;
    }
    if (question.type === 'MULTI') {
      submitMulti(question);
    } else if (question.type === 'FILL') {
      submitFill(question);
    } else if (question.type === 'ESSAY' && !state.quiz.essayRevealedByQuestion.has(question.id)) {
      revealEssay(question);
    }
  }

  function handleForceSubmit() {
    const question = currentQuestion();
    if (!question) return;
    if (state.quiz.noteOpen) {
      const noteInput = document.querySelector('#quiz-note-input');
      if (noteInput && document.activeElement === noteInput) {
        saveNote(question, noteInput.value);
        return;
      }
    }
    if (question.state?.lastAttempt) {
      goToIndex(state.quiz.currentIndex + 1);
      return;
    }
    if (question.type === 'FILL') submitFill(question);
    else if (question.type === 'MULTI') submitMulti(question);
    else if (question.type === 'ESSAY' && !state.quiz.essayRevealedByQuestion.has(question.id)) revealEssay(question);
  }

  function toggleReciteMode() {
    cancelAutoAdvance(false);
    state.quiz.practiceMode = state.quiz.practiceMode === 'recite' ? 'answer' : 'recite';
    onRender();
  }

  function handleSpaceShortcut() {
    const question = currentQuestion();
    if (!question) return;
    if (
      question.type === 'ESSAY' &&
      state.quiz.practiceMode === 'answer' &&
      !question.state?.lastAttempt &&
      !state.quiz.essayRevealedByQuestion.has(question.id)
    ) {
      revealEssay(question);
      return;
    }
    toggleReciteMode();
  }

  async function toggleFavorite() {
    const question = currentQuestion();
    if (!question) return;
    const prev = Boolean(question.state?.isFavorite);
    if (!question.state) question.state = {};
    question.state.isFavorite = !prev;
    onRender();
    onRefreshSheet();
    try {
      const res = await api.toggleFavorite(question.id);
      if (typeof res?.isFavorite === 'boolean') {
        question.state.isFavorite = res.isFavorite;
      }
      toast(question.state.isFavorite ? '已加入收藏' : '已取消收藏', 'info');
    } catch (err) {
      question.state.isFavorite = prev;
      toast(err.message || '收藏操作失败', 'error');
    } finally {
      onRender();
      onRefreshSheet();
    }
  }

  async function toggleMastered() {
    const question = currentQuestion();
    if (!question) return;
    const prev = Boolean(question.state?.isMastered);
    const next = !prev;
    if (!question.state) question.state = {};
    question.state.isMastered = next;
    onRender();
    onRefreshSheet();
    try {
      const res = await api.setMastered(question.id, next);
      if (typeof res?.isMastered === 'boolean') {
        question.state.isMastered = res.isMastered;
      }
      toast(question.state.isMastered ? '已斩题，后续练习将自动跳过' : '已恢复该题', 'info');
    } catch (err) {
      question.state.isMastered = prev;
      toast(err.message || '操作失败', 'error');
    } finally {
      onRender();
      onRefreshSheet();
    }
  }

  async function resolveWrong() {
    const question = currentQuestion();
    if (!question) return;
    try {
      await api.resolveWrong(question.id);
      if (!question.state) question.state = {};
      question.state.isWrongPending = false;
      toast('已移出错题本', 'success');
      onRender();
      onRefreshSheet();
    } catch (err) {
      toast(err.message || '移出错题本失败', 'error');
    }
  }

  function toggleNoteDrawer() {
    cancelAutoAdvance(false);
    state.quiz.noteOpen = !state.quiz.noteOpen;
    onRender();
    if (state.quiz.noteOpen) {
      window.requestAnimationFrame(() => {
        const el = document.querySelector('#quiz-note-input');
        if (el) {
          el.focus();
          el.setSelectionRange(el.value.length, el.value.length);
        }
      });
    }
  }

  async function saveNote(question, content) {
    if (!question || state.quiz.noteSaving) return;
    state.quiz.noteSaving = true;
    onRender();
    try {
      const trimmed = String(content ?? '').trim();
      const res = await api.saveNote(question.id, trimmed);
      if (!question.state) question.state = {};
      question.state.note = typeof res?.note === 'string' ? res.note : trimmed;
      toast(trimmed ? '笔记已保存' : '笔记已清空', 'success');
      state.quiz.noteOpen = false;
    } catch (err) {
      toast(err.message || '保存笔记失败', 'error');
    } finally {
      state.quiz.noteSaving = false;
      onRender();
    }
  }

  function resetCurrentAttemptForRetry() {
    const question = currentQuestion();
    if (!question || !question.state) return;
    cancelAutoAdvance(false);
    question.state.lastAttempt = null;
    state.quiz.essayRevealedByQuestion.delete(question.id);
    if (question.type === 'MULTI') {
      state.quiz.multiDraftByQuestion.delete(question.id);
    }
    onRender();
    onRefreshSheet();
  }

  function renderMaterialGroup(question) {
    const group = question.group;
    if (!group || !group.sharedStem) return null;
    const gid = group.groupId ?? `g-${question.id}`;
    const collapsed = state.quiz.groupCollapsedById.has(gid);
    const label = group.groupType === 'SHARED_OPTIONS' ? '共用备选答案' : '公共材料';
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
            if (collapsed) state.quiz.groupCollapsedById.delete(gid);
            else state.quiz.groupCollapsedById.add(gid);
            onRender();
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
      collapsed
        ? null
        : h('div', { className: 'material-body pre-wrap' }, group.sharedStem),
    );
  }

  function renderImages(question) {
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
            onClick: () => onOpenLightbox(item),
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

  function renderOptions(question) {
    const options = getEffectiveOptions(question);
    const attempt = question.state?.lastAttempt || null;
    const isRecite = state.quiz.practiceMode === 'recite';
    const reveal = Boolean(attempt) || isRecite;
    const eliminated = getEliminatedSet(question.id);
    const multiDraft = getMultiDraftSet(question.id);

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
        const isPicked = attempt ? userSet.has(opt.label) : multiDraft.has(opt.label);
        const isElim = eliminated.has(opt.label);

        const classes = ['option-row'];
        if (isPicked && !reveal) classes.push('is-selected');
        if (isElim && !reveal) classes.push('is-eliminated');
        if (reveal) {
          if (isCorrect) {
            classes.push(attempt && !isPicked && question.type === 'MULTI' ? 'is-missed' : 'is-correct');
          } else if (attempt && isPicked) {
            classes.push('is-wrong');
          }
        }

        const keyHint = question.type === 'JUDGE' ? opt.badge : opt.badge;
        const canEliminate = !reveal && question.type !== 'JUDGE';

        return h(
          'div',
          { className: classes.join(' ') },
          h(
            'button',
            {
              type: 'button',
              className: 'option-main',
              disabled: reveal || state.quiz.submittingId === question.id,
              'aria-pressed': String(isPicked),
              onClick: () => handleOptionClick(idx),
            },
            h('span', { className: 'option-badge' }, keyHint),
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
                    toggleEliminateIndex(idx);
                  },
                },
                icon('slash', { size: 15 }),
              )
            : null,
        );
      }),
    );

    const actions = [];
    if (question.type === 'MULTI' && !reveal) {
      actions.push(
        h(
          'div',
          { className: 'question-action-row' },
          h(
            'button',
            {
              type: 'button',
              className: 'btn btn-primary btn-lg',
              disabled: state.quiz.submittingId === question.id || multiDraft.size === 0,
              onClick: () => submitMulti(question),
            },
            state.quiz.submittingId === question.id ? '提交中…' : `确认答案${multiDraft.size > 0 ? ` (${Array.from(multiDraft).sort().join('')})` : ''}`,
          ),
        ),
      );
    }

    return h('div', { className: 'options-block' }, list, ...actions);
  }

  function renderFill(question) {
    const attempt = question.state?.lastAttempt || null;
    const isRecite = state.quiz.practiceMode === 'recite';
    const reveal = Boolean(attempt) || isRecite;
    const draft = getFillDraft(question);
    const count = draft.length;

    const inputs = draft.map((val, idx) => {
      const input = h('input', {
        type: 'text',
        className: 'fill-input',
        placeholder: count > 1 ? `第 ${idx + 1} 空` : '输入答案',
        value: val,
        disabled: reveal || state.quiz.submittingId === question.id,
        autocomplete: 'off',
        autocapitalize: 'off',
        spellcheck: 'false',
        onInput: (e) => {
          draft[idx] = e.target.value;
        },
        onKeydown: (e) => {
          if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
            e.preventDefault();
            if (idx < count - 1) {
              const nextEl = e.target.closest('.fill-list')?.querySelectorAll('.fill-input')[idx + 1];
              if (nextEl) nextEl.focus();
            } else {
              submitFill(question);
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
                disabled: state.quiz.submittingId === question.id,
                onClick: () => submitFill(question),
              },
              state.quiz.submittingId === question.id ? '提交中…' : '提交答案',
            ),
          )
        : null,
    );
  }

  function renderEssay(question) {
    const attempt = question.state?.lastAttempt || null;
    const isRecite = state.quiz.practiceMode === 'recite';
    const revealed = Boolean(attempt) || isRecite || state.quiz.essayRevealedByQuestion.has(question.id);
    const draftText = getEssayDraft(question);

    const textarea = h('textarea', {
      className: 'essay-textarea',
      rows: 4,
      placeholder: '可先写下要点或作答思路（选填）',
      value: draftText,
      disabled: state.quiz.submittingId === question.id,
      onInput: (e) => {
        state.quiz.essayDraftByQuestion.set(question.id, e.target.value);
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
            onClick: () => revealEssay(question),
          },
          icon('eye', { size: 17 }),
          '查看参考答案',
        ),
      );
    } else if (!isRecite && !attempt) {
      controls.push(
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-success btn-lg',
            disabled: state.quiz.submittingId === question.id,
            onClick: () => gradeEssay(question, true),
          },
          icon('checkCircle', { size: 17 }),
          '答对了',
        ),
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-danger btn-lg',
            disabled: state.quiz.submittingId === question.id,
            onClick: () => gradeEssay(question, false),
          },
          icon('xCircle', { size: 17 }),
          '需加强',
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

  function renderExplanation(question) {
    const attempt = question.state?.lastAttempt || null;
    const isRecite = state.quiz.practiceMode === 'recite';
    const essayRevealed = question.type === 'ESSAY' && state.quiz.essayRevealedByQuestion.has(question.id);
    if (!attempt && !isRecite && !essayRevealed) return null;

    const correctDisplay = formatAnswerDisplay(question, question.answer);
    const userDisplay = attempt ? formatAnswerDisplay(question, attempt.answer) : '';
    const isCorrect = attempt ? Boolean(attempt.isCorrect) : null;

    const toneClass = attempt
      ? (isCorrect ? 'is-correct' : 'is-wrong')
      : 'is-neutral';

    const autoBanner = (pendingAutoAdvanceMeta && isCorrect)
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
                onClick: () => cancelAutoAdvance(true),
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

    const canResolveWrong = Boolean(question.state?.isWrongPending || state.quiz.mode === 'WRONG') && Boolean(question.state?.isWrongPending);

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
                  onClick: () => resolveWrong(),
                },
                icon('check', { size: 14 }),
                '移出错题',
              )
            : null,
          attempt && !isRecite
            ? h(
                'button',
                {
                  type: 'button',
                  className: 'chip-action',
                  onClick: () => resetCurrentAttemptForRetry(),
                },
                icon('refresh', { size: 14 }),
                '重做',
              )
            : null,
        ),
      ),
      answerRow,
      question.explanation
        ? h(
            'div',
            { className: 'explanation-body' },
            h('div', { className: 'explanation-label' }, '解析'),
            h('div', { className: 'explanation-text pre-wrap' }, question.explanation),
          )
        : null,
      metaChips.length > 0
        ? h('div', { className: 'explanation-tags' }, ...metaChips)
        : null,
    );
  }

  function renderNoteDrawer(question) {
    const existing = question.state?.note || '';
    if (!state.quiz.noteOpen) {
      if (!existing) return null;
      return h(
        'button',
        {
          type: 'button',
          className: 'saved-note-preview',
          onClick: () => toggleNoteDrawer(),
        },
        h('span', { className: 'saved-note-icon' }, icon('note', { size: 15 })),
        h('span', { className: 'saved-note-text pre-wrap' }, existing),
      );
    }

    const input = h('textarea', {
      id: 'quiz-note-input',
      className: 'note-textarea',
      rows: 3,
      placeholder: '记下易混点或解题思路…',
      value: existing,
    });

    return h(
      'section',
      { className: 'note-drawer' },
      h(
        'div',
        { className: 'note-drawer-head' },
        h('span', { className: 'note-drawer-title' }, icon('note', { size: 15 }), '个人笔记'),
        h(
          'button',
          {
            type: 'button',
            className: 'icon-btn icon-btn--sm',
            'aria-label': '关闭笔记',
            onClick: () => {
              state.quiz.noteOpen = false;
              onRender();
            },
          },
          icon('close', { size: 16 }),
        ),
      ),
      input,
      h(
        'div',
        { className: 'note-drawer-actions' },
        existing
          ? h(
              'button',
              {
                type: 'button',
                className: 'btn btn-ghost btn-sm',
                disabled: state.quiz.noteSaving,
                onClick: () => saveNote(question, ''),
              },
              '清空',
            )
          : h('span', { className: 'kbd-hint-inline' }, 'Ctrl+Enter 保存'),
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-primary btn-sm',
            disabled: state.quiz.noteSaving,
            onClick: () => saveNote(question, input.value),
          },
          state.quiz.noteSaving ? '保存中…' : '保存笔记',
        ),
      ),
    );
  }

  function renderQuestionView(container) {
    clearChildren(container);
    const question = currentQuestion();

    if (!question) {
      container.appendChild(
        h(
          'div',
          { className: 'empty-card' },
          h('div', { className: 'empty-title' }, '当前条件下没有题目'),
          h(
            'button',
            {
              type: 'button',
              className: 'btn btn-primary',
              onClick: () => {
                const backBtn = document.querySelector('[data-action="back-workbench"]');
                if (backBtn) backBtn.click();
              },
            },
            '返回工作台',
          ),
        ),
      );
      return;
    }

    const total = state.quiz.questions.length;
    const idx = state.quiz.currentIndex;
    const st = question.state || {};
    const typeLabel = TYPE_SHORT_LABELS[question.type] || question.type;

    // Question card header
    const metaBar = h(
      'div',
      { className: 'q-meta-bar' },
      h(
        'div',
        { className: 'q-meta-left' },
        h('span', { className: `type-badge type-${String(question.type).toLowerCase()}` }, typeLabel),
        h('span', { className: 'q-index' }, `${idx + 1} / ${total}`),
        question.sourceNumber
          ? h('span', { className: 'q-source-num' }, `#${question.sourceNumber}`)
          : null,
        st.isMastered ? h('span', { className: 'status-pill is-master' }, '已斩') : null,
        st.isWrongPending ? h('span', { className: 'status-pill is-wrong' }, '错题本') : null,
      ),
      h(
        'div',
        { className: 'q-meta-actions' },
        h(
          'button',
          {
            type: 'button',
            className: `tool-btn${st.isFavorite ? ' is-fav' : ''}`,
            title: st.isFavorite ? '取消收藏 (S)' : '收藏本题 (S)',
            'aria-pressed': String(Boolean(st.isFavorite)),
            onClick: () => toggleFavorite(),
          },
          icon('star', { size: 16, filled: Boolean(st.isFavorite) }),
          h('span', { className: 'tool-label' }, st.isFavorite ? '已收藏' : '收藏'),
        ),
        h(
          'button',
          {
            type: 'button',
            className: `tool-btn${state.quiz.noteOpen || st.note ? ' is-active' : ''}`,
            title: '笔记 (N)',
            'aria-pressed': String(Boolean(state.quiz.noteOpen)),
            onClick: () => toggleNoteDrawer(),
          },
          icon('note', { size: 16 }),
          h('span', { className: 'tool-label' }, st.note ? '有笔记' : '笔记'),
        ),
        h(
          'button',
          {
            type: 'button',
            className: `tool-btn${st.isMastered ? ' is-master' : ''}`,
            title: st.isMastered ? '恢复本题 (X)' : '斩题 (X)',
            'aria-pressed': String(Boolean(st.isMastered)),
            onClick: () => toggleMastered(),
          },
          icon('scissors', { size: 16 }),
          h('span', { className: 'tool-label' }, st.isMastered ? '恢复' : '斩题'),
        ),
      ),
    );

    const materialCard = renderMaterialGroup(question);
    const stemEl = h('h1', { className: 'q-stem pre-wrap' }, question.stem || '（题干为空）');
    const imagesEl = renderImages(question);

    let interactionEl = null;
    if (question.type === 'FILL') {
      interactionEl = renderFill(question);
    } else if (question.type === 'ESSAY') {
      interactionEl = renderEssay(question);
    } else {
      interactionEl = renderOptions(question);
    }

    const explanationEl = renderExplanation(question);
    const noteEl = renderNoteDrawer(question);

    // Desktop footer nav
    const navBar = h(
      'div',
      { className: 'q-nav-bar' },
      h(
        'button',
        {
          type: 'button',
          className: 'btn btn-secondary',
          disabled: idx === 0,
          onClick: () => goToIndex(idx - 1),
        },
        icon('back', { size: 16 }),
        '上一题',
      ),
      h(
        'span',
        { className: 'q-nav-mode' },
        MODE_LABELS[state.quiz.mode] || state.quiz.mode,
      ),
      h(
        'button',
        {
          type: 'button',
          className: idx < total - 1 ? 'btn btn-primary' : 'btn btn-secondary',
          disabled: idx >= total - 1,
          onClick: () => goToIndex(idx + 1),
        },
        idx < total - 1 ? '下一题' : '已到末题',
        icon('next', { size: 16 }),
      ),
    );

    const card = h(
      'article',
      { className: 'question-card' },
      metaBar,
      materialCard,
      stemEl,
      imagesEl,
      interactionEl,
    );

    container.append(...[card, explanationEl, noteEl, navBar].filter(Boolean));
  }

  return {
    currentQuestion,
    cancelAutoAdvance,
    flushSequenceSync,
    goToIndex,
    prev: () => goToIndex(state.quiz.currentIndex - 1),
    next: () => goToIndex(state.quiz.currentIndex + 1),
    handleOptionClick,
    handleJudgeShortcut,
    toggleEliminateIndex,
    handlePrimaryEnter,
    handleForceSubmit,
    toggleReciteMode,
    handleSpaceShortcut,
    toggleFavorite,
    toggleNoteDrawer,
    toggleMastered,
    renderQuestionView,
  };
}
