/**
 * Right-side 360px persistent companion panel (desktop/iPad landscape >= 960px)
 * and bottom drawer (mobile/iPad portrait < 960px).
 *
 * Houses 3 independent, persistent tab containers (DOM is toggled via hidden/is-active,
 * NEVER destroyed across tab switches, option selections, or answer submissions):
 *   1. sheet — Question-type-grouped answer sheet with progress/accuracy strip
 *   2. ai    — AI explanation cache, 90s generator, preset & free-form multi-turn follow-up
 *   3. note  — Quick-tag chips + persistent note textarea with Ctrl/Cmd+S & inline clear confirm
 */

import {
  h,
  icon,
  clearChildren,
  AI_FOLLOWUP_PRESETS,
  NOTE_QUICK_TAGS,
  getAiThread,
  saveAiThread,
} from './state.js';
import { renderAnswerSheet } from './sheet.js';
import { renderMarkdown } from './markdown.js';
import { patchChildren } from './dom-patch.js';

const DESKTOP_MEDIA = '(min-width: 960px)';

async function copyPlainText(text) {
  const value = String(text ?? '');
  if (!value) return false;
  try {
    if (navigator.clipboard && typeof navigator.clipboard.writeText === 'function') {
      await navigator.clipboard.writeText(value);
      return true;
    }
  } catch {
    // Fallback below
  }
  try {
    const helper = document.createElement('textarea');
    helper.value = value;
    helper.setAttribute('readonly', 'true');
    helper.style.position = 'fixed';
    helper.style.opacity = '0';
    helper.style.left = '-9999px';
    document.body.appendChild(helper);
    helper.select();
    const ok = document.execCommand('copy');
    document.body.removeChild(helper);
    return ok;
  } catch {
    return false;
  }
}

function formatTimeElapsed(sec) {
  const s = Math.max(0, Math.floor(sec));
  return `${s}s`;
}

/**
 * @param {{
 *   state?: any,
 *   api: any,
 *   toast?: (msg: string, tone?: 'info' | 'success' | 'error') => void,
 *   onSelectIndex?: (index: number) => void,
 *   onFilterChange?: (filterId: string) => void,
 *   onTabChange?: (tab: 'sheet' | 'ai' | 'note') => void,
 *   onOpenChange?: (open: boolean, isDesktop: boolean) => void,
 *   onNoteSaved?: (questionId: number, note: string) => void,
 *   onAiCached?: (questionId: number, hasExplanation: boolean) => void,
 * }} ctx
 */
export function createCompanionController(ctx = {}) {
  const state = ctx.state || null;
  const api = ctx.api;
  const toast = typeof ctx.toast === 'function' ? ctx.toast : () => {};

  let callbacks = {
    onSelectIndex: ctx.onSelectIndex || ctx.onJumpQuestion || null,
    onFilterChange: ctx.onFilterChange || ctx.onSheetFilterChange || null,
    onTabChange: ctx.onTabChange || null,
    onOpenChange: ctx.onOpenChange || null,
    onClose: ctx.onClose || null,
    onNoteSaved: ctx.onNoteSaved || null,
    onAiCached: ctx.onAiCached || null,
    onSubmitExam: ctx.onSubmitExam || null,
  };

  let mountEl = null;
  let rootEl = null;
  let backdropEl = null;
  let edgeHandleEl = null;
  let edgeHandleCountEl = null;
  let tabButtons = {};
  let collapseBtn = null;
  let sheetPane = null;
  let aiPane = null;
  let notePane = null;

  // Sheet state cache
  let lastOptions = {
    questions: [],
    currentIndex: 0,
    filter: 'all',
    isExam: false,
    showAnswerAfterAnswer: false,
    flaggedIds: null,
    examSubmitting: false,
    canUseAi: true,
  };

  // Current active question reference
  let activeQuestion = null;
  let activeTab = 'sheet'; // 'sheet' | 'ai' | 'note'
  let openDesktop = true;
  let openMobile = false;

  const mq = typeof window !== 'undefined' && typeof window.matchMedia === 'function'
    ? window.matchMedia(DESKTOP_MEDIA)
    : null;
  let isDesktop = mq ? mq.matches : true;

  // ── AI Tab State (persists independently) ──
  let aiScrollEl = null;
  let aiStatusEl = null;
  let aiPresetsEl = null;
  let aiThreadEl = null;
  let aiInputEl = null;
  let aiSendBtn = null;
  let aiClearBtn = null;

  let currentAiQuestionId = null;
  let aiFetchToken = 0;
  let aiState = {
    status: 'idle', // 'idle' | 'loading' | 'unconfigured' | 'empty' | 'generating' | 'ready' | 'error'
    configured: null,
    configError: null,
    cached: null, // { content, model, provider, updatedAt, stale }
    errorMessage: '',
    genElapsedSec: 0,
    followUpLoading: false,
    followUpFailed: null, // { preset, prompt, presetLabel, message }
    messages: [],
  };
  let aiElapsedTimer = null;
  // Cache fetched AI explanation payloads in memory by questionId for instant re-entry
  const aiPayloadCache = new Map();
  // Track in-flight generation by questionId so switching away doesn't lose result
  const aiGeneratingIds = new Set();

  // ── Note Tab State (persists independently) ──
  let noteTextareaEl = null;
  let noteCountEl = null;
  let noteStatusEl = null;
  let noteSaveBtn = null;
  let noteClearWrap = null;

  let currentNoteQuestionId = null;
  let noteSavedValue = '';
  let noteStatus = 'saved'; // 'saved' | 'dirty' | 'saving' | 'error'
  let noteSaving = false;
  let noteClearConfirming = false;
  let noteClearConfirmTimer = null;
  const noteDraftsByQuestion = new Map(); // questionId -> unsaved draft string

  function isCurrentlyOpen() {
    return isDesktop ? openDesktop : openMobile;
  }

  function stopAiElapsedTimer() {
    if (aiElapsedTimer !== null) {
      window.clearInterval(aiElapsedTimer);
      aiElapsedTimer = null;
    }
  }

  function startAiElapsedTimer() {
    stopAiElapsedTimer();
    aiState.genElapsedSec = 0;
    aiElapsedTimer = window.setInterval(() => {
      if (aiState.status !== 'generating') {
        stopAiElapsedTimer();
        return;
      }
      aiState.genElapsedSec += 1;
      const counterEl = aiStatusEl?.querySelector('.ai-elapsed-text');
      if (counterEl) {
        counterEl.textContent = `已等待 ${formatTimeElapsed(aiState.genElapsedSec)}（最长约 90s）`;
      }
    }, 1000);
  }

  function updateEdgeHandleCounter() {
    if (!edgeHandleCountEl) return;
    const total = Array.isArray(lastOptions.questions) ? lastOptions.questions.length : 0;
    const cur = total > 0
      ? Math.max(1, Math.min(total, Number(lastOptions.currentIndex ?? 0) + 1))
      : 0;
    edgeHandleCountEl.textContent = `${cur}/${total}`;
  }

  function syncOpenClasses() {
    if (!rootEl || !backdropEl) return;
    rootEl.classList.toggle('is-mobile-drawer', !isDesktop);
    rootEl.classList.toggle('is-desktop-panel', isDesktop);

    const open = isCurrentlyOpen();
    rootEl.classList.toggle('is-open', open);
    rootEl.classList.toggle('is-collapsed', isDesktop && !open);
    rootEl.setAttribute('aria-hidden', String(!open));

    backdropEl.hidden = isDesktop || !open;
    backdropEl.classList.toggle('is-open', !isDesktop && open);

    if (edgeHandleEl) {
      const showHandle = isDesktop && !openDesktop;
      edgeHandleEl.hidden = !showHandle;
      updateEdgeHandleCounter();
    }

    if (collapseBtn) {
      collapseBtn.setAttribute('aria-label', isDesktop ? '收起伴学栏' : '关闭伴学栏');
      collapseBtn.title = isDesktop ? '收起伴学栏 (G)' : '关闭 (Esc)';
      patchChildren(collapseBtn, [icon(isDesktop ? 'panelRight' : 'close', { size: 17 })]);
    }
  }

  function isAiAllowed() {
    if (!lastOptions.isExam) return true;
    return Boolean(lastOptions.canUseAi);
  }

  function syncTabUi() {
    const aiAllowed = isAiAllowed();
    if (!aiAllowed && activeTab === 'ai') {
      activeTab = 'sheet';
      if (state?.quiz) state.quiz.activePanelTab = 'sheet';
    }

    for (const [id, btn] of Object.entries(tabButtons)) {
      if (id === 'ai') {
        btn.hidden = !aiAllowed;
        btn.disabled = !aiAllowed;
      }
      const active = id === activeTab;
      btn.classList.toggle('is-active', active);
      btn.setAttribute('aria-selected', String(active));
    }

    if (sheetPane) {
      const show = activeTab === 'sheet';
      sheetPane.hidden = !show;
      sheetPane.classList.toggle('is-active', show);
    }
    if (aiPane) {
      const show = aiAllowed && activeTab === 'ai';
      aiPane.hidden = !show;
      aiPane.classList.toggle('is-active', show);
    }
    if (notePane) {
      const show = activeTab === 'note';
      notePane.hidden = !show;
      notePane.classList.toggle('is-active', show);
    }

    updateTabDots();
  }

  function updateTabDots() {
    const aiBtn = tabButtons.ai;
    if (aiBtn) {
      const dot = aiBtn.querySelector('.companion-tab-dot');
      const hasAi = isAiAllowed() && Boolean(activeQuestion?.hasAiExplanation || (currentAiQuestionId === activeQuestion?.id && aiState.cached));
      if (dot) dot.hidden = !hasAi;
    }
    const noteBtn = tabButtons.note;
    if (noteBtn) {
      const dot = noteBtn.querySelector('.companion-tab-dot');
      const hasNote = Boolean(
        (currentNoteQuestionId === activeQuestion?.id && noteTextareaEl && noteTextareaEl.value.trim())
        || (activeQuestion?.state?.note && String(activeQuestion.state.note).trim()),
      );
      if (dot) dot.hidden = !hasNote;
    }
  }

  function setTab(tab) {
    let next = ['sheet', 'ai', 'note'].includes(tab) ? tab : 'sheet';
    if (next === 'ai' && !isAiAllowed()) {
      next = 'sheet';
    }
    activeTab = next;
    if (state?.quiz) state.quiz.activePanelTab = next;
    syncTabUi();
    if (next === 'ai' && activeQuestion && currentAiQuestionId !== activeQuestion.id) {
      loadAiForQuestion(activeQuestion);
    } else if (next === 'ai' && activeQuestion && aiState.status === 'idle') {
      loadAiForQuestion(activeQuestion);
    }
    if (next === 'sheet') {
      renderSheet();
    }
    if (typeof callbacks.onTabChange === 'function') {
      callbacks.onTabChange(next);
    }
  }

  function setOpen(open) {
    const flag = Boolean(open);
    if (isDesktop) {
      openDesktop = flag;
      if (state?.quiz) {
        state.quiz.companionOpenDesktop = flag;
        state.quiz.sheetOpenDesktop = flag;
      }
    } else {
      openMobile = flag;
      if (state?.quiz) {
        state.quiz.companionOpenMobile = flag;
        state.quiz.sheetOpenMobile = flag;
      }
    }
    syncOpenClasses();
    if (flag && activeTab === 'ai' && activeQuestion && aiState.status === 'idle') {
      loadAiForQuestion(activeQuestion);
    }
    if (flag && activeTab === 'sheet') {
      renderSheet();
    }
    if (typeof callbacks.onOpenChange === 'function') {
      callbacks.onOpenChange(flag, isDesktop);
    }
  }

  function requestClose() {
    setOpen(false);
    if (typeof callbacks.onClose === 'function') {
      callbacks.onClose();
    }
  }

  function focusNote() {
    setOpen(true);
    setTab('note');
    window.requestAnimationFrame(() => {
      if (noteTextareaEl && !noteTextareaEl.disabled) {
        noteTextareaEl.focus();
        const end = noteTextareaEl.value.length;
        try {
          noteTextareaEl.setSelectionRange(end, end);
        } catch {
          // Ignore focus selection errors on unusual browsers
        }
      }
    });
  }

  // ── Sheet Pane ─────────────────────────────────────────────────

  function renderSheet() {
    if (!sheetPane) return;
    updateEdgeHandleCounter();
    renderAnswerSheet(sheetPane, {
      state,
      questions: lastOptions.questions || [],
      currentIndex: lastOptions.currentIndex || 0,
      filter: lastOptions.filter || 'all',
      isDrawer: !isDesktop,
      showHeader: false,
      isExam: Boolean(lastOptions.isExam),
      showAnswerAfterAnswer: Boolean(lastOptions.showAnswerAfterAnswer),
      flaggedIds: lastOptions.flaggedIds || null,
      examSubmitting: Boolean(lastOptions.examSubmitting),
      onSelectIndex: (idx) => {
        if (!isDesktop) setOpen(false);
        callbacks.onSelectIndex?.(idx);
      },
      onFilterChange: (filterId) => {
        lastOptions.filter = filterId;
        renderSheet();
        callbacks.onFilterChange?.(filterId);
      },
      onSubmitExam: typeof callbacks.onSubmitExam === 'function'
        ? () => {
            if (!isDesktop) setOpen(false);
            callbacks.onSubmitExam();
          }
        : undefined,
    });
  }

  // ── AI Pane ────────────────────────────────────────────────────

  function buildAiPane() {
    aiStatusEl = h('div', { className: 'ai-status-area' });
    aiPresetsEl = h(
      'div',
      { className: 'ai-presets-row', role: 'group', 'aria-label': '快捷追问' },
      ...AI_FOLLOWUP_PRESETS.map((preset) =>
        h(
          'button',
          {
            type: 'button',
            className: 'ai-preset-chip',
            dataset: { presetId: preset.id },
            onClick: () => sendFollowUp({ preset: preset.id, prompt: preset.prompt, presetLabel: preset.label }),
          },
          preset.label,
        ),
      ),
    );
    aiThreadEl = h('div', { className: 'ai-thread-list' });

    aiScrollEl = h('div', { className: 'ai-scroll' }, aiStatusEl, aiPresetsEl, aiThreadEl);

    aiInputEl = h('textarea', {
      className: 'ai-composer-input',
      rows: 1,
      placeholder: '围绕本题继续追问 AI…（Enter 发送）',
      onInput: () => autoResizeAiInput(),
      onKeydown: (e) => {
        if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
          e.preventDefault();
          const text = aiInputEl.value.trim();
          if (text) {
            aiInputEl.value = '';
            autoResizeAiInput();
            sendFollowUp({ preset: null, prompt: text, presetLabel: null });
          }
        }
      },
    });

    aiSendBtn = h(
      'button',
      {
        type: 'button',
        className: 'btn btn-primary btn-sm ai-send-btn',
        'aria-label': '发送追问',
        onClick: () => {
          const text = aiInputEl.value.trim();
          if (!text) return;
          aiInputEl.value = '';
          autoResizeAiInput();
          sendFollowUp({ preset: null, prompt: text, presetLabel: null });
        },
      },
      icon('send', { size: 15 }),
    );

    aiClearBtn = h(
      'button',
      {
        type: 'button',
        className: 'btn btn-ghost btn-xs ai-clear-thread-btn',
        hidden: true,
        onClick: () => {
          if (!currentAiQuestionId) return;
          aiState.messages = [];
          aiState.followUpFailed = null;
          saveAiThread(currentAiQuestionId, []);
          renderAiThread();
          syncAiControlsDisabled();
        },
      },
      icon('trash', { size: 13 }),
      '清空对话',
    );

    const composer = h(
      'div',
      { className: 'ai-composer' },
      h('div', { className: 'ai-composer-box' }, aiInputEl, aiSendBtn),
      h(
        'div',
        { className: 'ai-composer-hint' },
        h('span', null, 'Enter 发送 · Shift+Enter 换行'),
        aiClearBtn,
      ),
    );

    return h('div', { className: 'companion-pane companion-pane-ai', hidden: true }, aiScrollEl, composer);
  }

  function autoResizeAiInput() {
    if (!aiInputEl) return;
    aiInputEl.style.height = 'auto';
    const next = Math.min(110, Math.max(36, aiInputEl.scrollHeight));
    aiInputEl.style.height = `${next}px`;
  }

  function syncAiControlsDisabled() {
    const canAsk = aiState.configured === true && !aiState.followUpLoading && aiState.status !== 'generating';
    if (aiPresetsEl) {
      aiPresetsEl.hidden = aiState.configured !== true;
      aiPresetsEl.querySelectorAll('button').forEach((btn) => {
        btn.disabled = !canAsk;
      });
    }
    if (aiInputEl) {
      aiInputEl.disabled = aiState.configured !== true || aiState.followUpLoading;
      if (aiState.configured === false) {
        aiInputEl.placeholder = '请先在手机端配置 AI 服务';
      } else {
        aiInputEl.placeholder = '围绕本题继续追问 AI…（Enter 发送）';
      }
    }
    if (aiSendBtn) {
      aiSendBtn.disabled = !canAsk;
    }
    if (aiClearBtn) {
      aiClearBtn.hidden = aiState.messages.length === 0;
    }
  }

  function makeAiActionButtons(tagLabel, content) {
    return h(
      'div',
      { className: 'ai-card-actions' },
      h(
        'button',
        {
          type: 'button',
          className: 'chip-action chip-action--xs',
          title: '追加写入本题笔记',
          onClick: () => appendNoteFromAi(tagLabel, content),
        },
        icon('note', { size: 13 }),
        '存入笔记',
      ),
      h(
        'button',
        {
          type: 'button',
          className: 'chip-action chip-action--xs',
          title: '复制内容',
          onClick: async () => {
            const ok = await copyPlainText(content);
            toast(ok ? '已复制到剪贴板' : '复制失败，请手动选取', ok ? 'success' : 'error');
          },
        },
        icon('copy', { size: 13 }),
        '复制',
      ),
    );
  }

  function renderAiStatus() {
    if (!aiStatusEl) return;
    const setStatus = (node) => patchChildren(aiStatusEl, node ? [node] : []);

    if (!activeQuestion) {
      setStatus(h('div', { className: 'companion-empty' }, '暂无当前题目'));
      return;
    }

    if (aiState.status === 'idle' || aiState.status === 'loading') {
      setStatus(
        h(
          'div',
          { className: 'ai-loading-card' },
          h('span', { className: 'ai-spinner', 'aria-hidden': 'true' }),
          h('span', null, '正在读取手机端 AI 解析缓存…'),
        ),
      );
      return;
    }

    if (aiState.status === 'unconfigured') {
      setStatus(
        h(
          'div',
          { className: 'ai-guide-card' },
          h('div', { className: 'ai-guide-icon' }, icon('sparkles', { size: 22 })),
          h('div', { className: 'ai-guide-title' }, '尚未配置 AI 服务'),
          h(
            'p',
            { className: 'ai-guide-desc' },
            aiState.configError || '请在手机端「我的 → AI 服务」填写 API Key 与模型配置后，即可在电脑端一键生成深度解析与追问。',
          ),
          h(
            'button',
            {
              type: 'button',
              className: 'btn btn-secondary btn-sm',
              onClick: () => loadAiForQuestion(activeQuestion, { force: true }),
            },
            icon('refresh', { size: 14 }),
            '重新检测',
          ),
        ),
      );
      return;
    }

    if (aiState.status === 'generating') {
      setStatus(
        h(
          'div',
          { className: 'ai-generating-card' },
          h('div', { className: 'ai-generating-head' },
            h('span', { className: 'ai-spinner', 'aria-hidden': 'true' }),
            h('strong', null, 'AI 正在深度解析本题…'),
          ),
          h('div', { className: 'ai-elapsed-text' }, `已等待 ${formatTimeElapsed(aiState.genElapsedSec)}（最长约 90s）`),
          h('div', { className: 'ai-progress-shimmer', 'aria-hidden': 'true' }),
        ),
      );
      return;
    }

    if (aiState.status === 'error') {
      setStatus(
        h(
          'div',
          { className: 'ai-error-card' },
          h('div', { className: 'ai-error-title' }, icon('alert', { size: 16 }), h('span', null, aiState.errorMessage || 'AI 请求失败')),
          h(
            'div',
            { className: 'ai-error-actions' },
            h(
              'button',
              {
                type: 'button',
                className: 'btn btn-primary btn-sm',
                onClick: () => triggerGenerateExplanation(),
              },
              icon('refresh', { size: 14 }),
              '重试生成',
            ),
            h(
              'button',
              {
                type: 'button',
                className: 'btn btn-ghost btn-sm',
                onClick: () => loadAiForQuestion(activeQuestion, { force: true }),
              },
              '刷新缓存',
            ),
          ),
        ),
      );
      return;
    }

    if (aiState.status === 'empty') {
      setStatus(
        h(
          'div',
          { className: 'ai-empty-card' },
          h('div', { className: 'ai-empty-title' }, '本题暂无 AI 深度解析'),
          h('p', { className: 'ai-empty-desc' }, '点击生成后将同步保存至手机端缓存，后续可直接查看。'),
          h(
            'button',
            {
              type: 'button',
              className: 'btn btn-primary ai-generate-btn',
              onClick: () => triggerGenerateExplanation(),
            },
            icon('sparkles', { size: 16 }),
            '生成 AI 深度解析',
          ),
        ),
      );
      return;
    }

    if (aiState.status === 'ready' && aiState.cached) {
      const cached = aiState.cached;
      const metaParts = [];
      if (cached.provider) metaParts.push(cached.provider);
      if (cached.model) metaParts.push(cached.model);

      setStatus(
        h(
          'section',
          { className: 'ai-explanation-card' },
          h(
            'div',
            { className: 'ai-card-head' },
            h(
              'div',
              { className: 'ai-card-title-wrap' },
              h('span', { className: 'ai-badge' }, icon('sparkles', { size: 13 }), 'AI 解析'),
              cached.stale ? h('span', { className: 'ai-stale-pill' }, '题干已变更') : null,
            ),
            makeAiActionButtons('【AI 解析】', cached.content),
          ),
          h('div', { className: 'ai-card-content' }, renderMarkdown(cached.content || '')),
          metaParts.length > 0 || cached.stale
            ? h(
                'div',
                { className: 'ai-card-foot' },
                metaParts.length > 0 ? h('span', { className: 'ai-model-tag' }, metaParts.join(' · ')) : null,
                h(
                  'button',
                  {
                    type: 'button',
                    className: 'text-btn ai-regen-btn',
                    onClick: () => triggerGenerateExplanation(),
                  },
                  icon('refresh', { size: 12 }),
                  '重新生成',
                ),
              )
            : null,
        ),
      );
    }
    setStatus(null);
  }

  function renderAiThread() {
    if (!aiThreadEl) return;
    const nodes = [];

    if (aiState.messages.length === 0 && !aiState.followUpLoading && !aiState.followUpFailed) {
      patchChildren(aiThreadEl, nodes);
      return;
    }

    for (const msg of aiState.messages) {
      const isUser = msg.role === 'USER';
      if (isUser) {
        nodes.push(
          h(
            'div',
            { className: 'ai-msg is-user' },
            msg.presetLabel ? h('span', { className: 'ai-msg-preset' }, msg.presetLabel) : null,
            h('div', { className: 'ai-bubble is-user pre-wrap' }, msg.content),
          ),
        );
      } else {
        nodes.push(
          h(
            'div',
            { className: 'ai-msg is-assistant' },
            h(
              'div',
              { className: 'ai-bubble is-assistant' },
              h(
                'div',
                { className: 'ai-bubble-head' },
                h('span', { className: 'ai-bubble-role' }, 'AI 助教'),
                makeAiActionButtons('【AI 追问】', msg.content),
              ),
              h('div', { className: 'ai-bubble-body' }, renderMarkdown(msg.content || '')),
            ),
          ),
        );
      }
    }

    if (aiState.followUpLoading) {
      nodes.push(
        h(
          'div',
          { className: 'ai-msg is-assistant' },
          h(
            'div',
            { className: 'ai-bubble is-assistant is-thinking' },
            h('span', { className: 'ai-dot' }),
            h('span', { className: 'ai-dot' }),
            h('span', { className: 'ai-dot' }),
            h('span', { className: 'ai-thinking-text' }, '思考中…'),
          ),
        ),
      );
    }

    if (aiState.followUpFailed) {
      const failed = aiState.followUpFailed;
      nodes.push(
        h(
          'div',
          { className: 'ai-followup-error' },
          h('span', null, failed.message || '追问失败'),
          h(
            'button',
            {
              type: 'button',
              className: 'chip-action chip-action--xs',
              onClick: () => {
                aiState.followUpFailed = null;
                sendFollowUp({
                  preset: failed.preset,
                  prompt: failed.prompt,
                  presetLabel: failed.presetLabel,
                  isRetry: true,
                });
              },
            },
            '重试',
          ),
        ),
      );
    }

    patchChildren(aiThreadEl, nodes);

    window.requestAnimationFrame(() => {
      if (aiScrollEl) {
        aiScrollEl.scrollTop = aiScrollEl.scrollHeight;
      }
    });
  }

  async function loadAiForQuestion(question, opts = {}) {
    if (!question || !api?.getAiExplanation) return;
    const qid = question.id;
    currentAiQuestionId = qid;
    aiFetchToken += 1;
    const token = aiFetchToken;

    stopAiElapsedTimer();
    aiState.messages = getAiThread(qid);
    aiState.followUpFailed = null;
    aiState.followUpLoading = false;
    aiState.errorMessage = '';

    if (aiGeneratingIds.has(qid)) {
      aiState.status = 'generating';
      aiState.configured = true;
      startAiElapsedTimer();
      renderAiStatus();
      renderAiThread();
      syncAiControlsDisabled();
      return;
    }

    if (!opts.force && aiPayloadCache.has(qid)) {
      applyAiPayload(qid, aiPayloadCache.get(qid));
      renderAiStatus();
      renderAiThread();
      syncAiControlsDisabled();
      updateTabDots();
      return;
    }

    aiState.status = 'loading';
    aiState.configured = null;
    aiState.configError = null;
    aiState.cached = null;
    renderAiStatus();
    renderAiThread();
    syncAiControlsDisabled();

    try {
      const res = await api.getAiExplanation(qid);
      aiPayloadCache.set(qid, res);
      if (res?.cached?.content) {
        question.hasAiExplanation = true;
        callbacks.onAiCached?.(qid, true);
      }
      if (token !== aiFetchToken || currentAiQuestionId !== qid) return;
      applyAiPayload(qid, res);
    } catch (err) {
      if (token !== aiFetchToken || currentAiQuestionId !== qid) return;
      if (err && err.status === 412) {
        aiState.status = 'unconfigured';
        aiState.configured = false;
        aiState.configError = err.message || '';
      } else {
        aiState.status = 'error';
        aiState.errorMessage = err?.message || '读取 AI 解析失败';
      }
    } finally {
      if (token === aiFetchToken && currentAiQuestionId === qid) {
        renderAiStatus();
        renderAiThread();
        syncAiControlsDisabled();
        updateTabDots();
      }
    }
  }

  function applyAiPayload(qid, res) {
    if (!res || res.configured === false) {
      aiState.status = 'unconfigured';
      aiState.configured = false;
      aiState.configError = res?.configError || '';
      aiState.cached = null;
      return;
    }
    aiState.configured = true;
    aiState.configError = null;
    if (res.cached && typeof res.cached.content === 'string' && res.cached.content.trim()) {
      aiState.cached = {
        content: res.cached.content,
        model: res.cached.model || '',
        provider: res.cached.provider || '',
        updatedAt: res.cached.updatedAt || 0,
        stale: Boolean(res.cached.stale),
      };
      aiState.status = 'ready';
      callbacks.onAiCached?.(qid, true);
    } else {
      aiState.cached = null;
      aiState.status = 'empty';
    }
  }

  async function triggerGenerateExplanation() {
    if (!activeQuestion || !api?.generateAiExplanation) return;
    const qid = activeQuestion.id;
    if (aiGeneratingIds.has(qid)) return;

    aiGeneratingIds.add(qid);
    const token = aiFetchToken;
    aiState.status = 'generating';
    aiState.errorMessage = '';
    startAiElapsedTimer();
    renderAiStatus();
    syncAiControlsDisabled();

    try {
      const res = await api.generateAiExplanation(qid);
      aiPayloadCache.set(qid, res);
      if (res?.cached?.content) {
        callbacks.onAiCached?.(qid, true);
        if (activeQuestion && activeQuestion.id === qid) {
          activeQuestion.hasAiExplanation = true;
        }
      }
      if (currentAiQuestionId === qid && token === aiFetchToken) {
        stopAiElapsedTimer();
        applyAiPayload(qid, res);
        toast('AI 深度解析已生成并缓存', 'success');
      } else {
        toast('后台 AI 解析已完成', 'success');
      }
    } catch (err) {
      if (currentAiQuestionId === qid && token === aiFetchToken) {
        stopAiElapsedTimer();
        if (err && err.status === 412) {
          aiState.status = 'unconfigured';
          aiState.configured = false;
          aiState.configError = err.message || '';
        } else {
          aiState.status = 'error';
          aiState.errorMessage = err?.message || '生成 AI 解析失败，请重试';
        }
      } else {
        toast(err?.message || '后台 AI 解析失败', 'error');
      }
    } finally {
      aiGeneratingIds.delete(qid);
      if (currentAiQuestionId === qid) {
        renderAiStatus();
        syncAiControlsDisabled();
        updateTabDots();
      }
    }
  }

  async function sendFollowUp({ preset = null, prompt = '', presetLabel = null, isRetry = false }) {
    if (!activeQuestion || !api?.askAiFollowUp) return;
    if (aiState.configured !== true || aiState.followUpLoading) return;

    const cleanPrompt = String(prompt || '').trim();
    if (!cleanPrompt && !preset) return;

    const qid = activeQuestion.id;
    const baseExplanation = aiState.cached?.content || null;
    const lastMsg = aiState.messages[aiState.messages.length - 1];
    const historySource = (isRetry && lastMsg && lastMsg.role === 'USER' && String(lastMsg.content || '').trim() === cleanPrompt)
      ? aiState.messages.slice(0, -1)
      : aiState.messages;
    const historyForApi = historySource.map((m) => ({
      role: m.role === 'ASSISTANT' ? 'ASSISTANT' : 'USER',
      content: m.content,
    }));

    if (!isRetry) {
      aiState.messages.push({
        role: 'USER',
        content: cleanPrompt,
        presetLabel: presetLabel || null,
        createdAt: Date.now(),
      });
      saveAiThread(qid, aiState.messages);
    }

    aiState.followUpLoading = true;
    aiState.followUpFailed = null;
    renderAiThread();
    syncAiControlsDisabled();

    try {
      const res = await api.askAiFollowUp(qid, {
        preset: preset || null,
        prompt: cleanPrompt || null,
        baseExplanation,
        history: historyForApi,
      });
      const reply = String(res?.reply || '').trim();
      const targetThread = currentAiQuestionId === qid ? aiState.messages : getAiThread(qid);
      targetThread.push({
        role: 'ASSISTANT',
        content: reply || '（AI 未返回内容）',
        presetLabel: null,
        createdAt: Date.now(),
      });
      saveAiThread(qid, targetThread);
      if (currentAiQuestionId === qid) {
        aiState.messages = targetThread;
      }
    } catch (err) {
      if (currentAiQuestionId === qid) {
        if (err && err.status === 412) {
          aiState.status = 'unconfigured';
          aiState.configured = false;
          aiState.configError = err.message || '';
          renderAiStatus();
        } else {
          aiState.followUpFailed = {
            preset,
            prompt: cleanPrompt,
            presetLabel,
            message: err?.message || '追问请求失败，请重试',
          };
        }
      }
    } finally {
      if (currentAiQuestionId === qid) {
        aiState.followUpLoading = false;
        renderAiThread();
        syncAiControlsDisabled();
      }
    }
  }

  // ── Note Pane ──────────────────────────────────────────────────

  function cancelClearConfirm() {
    if (noteClearConfirmTimer !== null) {
      window.clearTimeout(noteClearConfirmTimer);
      noteClearConfirmTimer = null;
    }
    noteClearConfirming = false;
    renderNoteClearButton();
  }

  function renderNoteClearButton() {
    if (!noteClearWrap) return;
    const hasContent = Boolean(noteTextareaEl && noteTextareaEl.value.length > 0);
    if (!hasContent) {
      patchChildren(noteClearWrap, []);
      return;
    }

    if (!noteClearConfirming) {
      patchChildren(noteClearWrap, [
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-ghost btn-sm',
            disabled: noteSaving,
            onClick: () => {
              noteClearConfirming = true;
              renderNoteClearButton();
              if (noteClearConfirmTimer !== null) window.clearTimeout(noteClearConfirmTimer);
              noteClearConfirmTimer = window.setTimeout(() => {
                noteClearConfirming = false;
                noteClearConfirmTimer = null;
                renderNoteClearButton();
              }, 4000);
            },
          },
          '清空',
        ),
      ]);
      return;
    }

    patchChildren(noteClearWrap, [
      h(
        'div',
        { className: 'note-clear-confirm' },
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-danger btn-xs',
            disabled: noteSaving,
            onClick: () => {
              cancelClearConfirm();
              if (noteTextareaEl) noteTextareaEl.value = '';
              updateNoteMeta();
              saveCurrentNote({ allowEmpty: true });
            },
          },
          '确认清空',
        ),
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-ghost btn-xs',
            disabled: noteSaving,
            onClick: () => cancelClearConfirm(),
          },
          '取消',
        ),
      ),
    ]);
  }

  function updateNoteMeta() {
    if (!noteTextareaEl) return;
    const len = noteTextareaEl.value.length;
    if (noteCountEl) {
      noteCountEl.textContent = `${len} 字`;
    }
    if (noteStatusEl) {
      noteStatusEl.className = `note-status-pill is-${noteStatus}`;
      const labelMap = {
        saved: '已保存',
        dirty: '未保存',
        saving: '保存中…',
        error: '保存失败',
      };
      noteStatusEl.textContent = labelMap[noteStatus] || '已保存';
    }
    if (noteSaveBtn) {
      noteSaveBtn.disabled = noteSaving || !activeQuestion;
      noteSaveBtn.textContent = noteSaving ? '保存中…' : '保存';
    }
    renderNoteClearButton();
    updateTabDots();
  }

  function insertQuickTagAtCursor(tag) {
    if (!noteTextareaEl || !activeQuestion) return;
    const start = typeof noteTextareaEl.selectionStart === 'number'
      ? noteTextareaEl.selectionStart
      : noteTextareaEl.value.length;
    const end = typeof noteTextareaEl.selectionEnd === 'number'
      ? noteTextareaEl.selectionEnd
      : start;
    const val = noteTextareaEl.value;
    const before = val.slice(0, start);
    const after = val.slice(end);
    const needsLeadingSpace = before.length > 0 && !/\s$/.test(before);
    const needsTrailingSpace = after.length > 0 && !/^\s/.test(after);
    const inserted = `${needsLeadingSpace ? ' ' : ''}${tag}${needsTrailingSpace ? ' ' : ' '}`;
    const nextVal = `${before}${inserted}${after}`;
    noteTextareaEl.value = nextVal;
    const nextPos = before.length + inserted.length;
    noteTextareaEl.focus();
    try {
      noteTextareaEl.setSelectionRange(nextPos, nextPos);
    } catch {
      // Ignore selection error
    }
    handleNoteInput();
  }

  function handleNoteInput() {
    if (!noteTextareaEl || currentNoteQuestionId === null) return;
    const val = noteTextareaEl.value;
    const dirty = val !== noteSavedValue;
    if (dirty) {
      noteDraftsByQuestion.set(currentNoteQuestionId, val);
      noteStatus = 'dirty';
    } else {
      noteDraftsByQuestion.delete(currentNoteQuestionId);
      noteStatus = 'saved';
    }
    updateNoteMeta();
  }

  function buildNotePane() {
    const tagRow = h(
      'div',
      { className: 'note-quick-tags', role: 'group', 'aria-label': '快捷标签' },
      ...NOTE_QUICK_TAGS.map((tag) =>
        h(
          'button',
          {
            type: 'button',
            className: 'note-tag-chip',
            onClick: () => insertQuickTagAtCursor(tag),
          },
          tag,
        ),
      ),
    );

    noteTextareaEl = h('textarea', {
      id: 'companion-note-input',
      className: 'note-textarea-full',
      placeholder: '记下本题易混点、解题思路或口诀…\n点击上方标签可快速插入到光标处，Ctrl/⌘+S 随时保存。',
      onInput: () => handleNoteInput(),
    });

    noteCountEl = h('span', { className: 'note-char-count' }, '0 字');
    noteStatusEl = h('span', { className: 'note-status-pill is-saved' }, '已保存');
    noteClearWrap = h('div', { className: 'note-clear-wrap' });
    noteSaveBtn = h(
      'button',
      {
        type: 'button',
        className: 'btn btn-primary btn-sm',
        onClick: () => saveCurrentNote(),
      },
      '保存',
    );

    const footer = h(
      'div',
      { className: 'note-footer' },
      h('div', { className: 'note-footer-meta' }, noteCountEl, noteStatusEl),
      h('div', { className: 'note-footer-actions' }, noteClearWrap, noteSaveBtn),
    );

    return h('div', { className: 'companion-pane companion-pane-note', hidden: true }, tagRow, noteTextareaEl, footer);
  }

  async function saveCurrentNote() {
    if (!activeQuestion || !noteTextareaEl || noteSaving || !api?.saveNote) return;
    const qid = activeQuestion.id;
    const content = noteTextareaEl.value.trim();

    noteSaving = true;
    noteStatus = 'saving';
    updateNoteMeta();

    try {
      const res = await api.saveNote(qid, content);
      const saved = typeof res?.note === 'string' ? res.note : content;
      if (activeQuestion && activeQuestion.id === qid) {
        if (!activeQuestion.state) activeQuestion.state = {};
        activeQuestion.state.note = saved;
      }
      if (currentNoteQuestionId === qid && noteTextareaEl) {
        noteSavedValue = saved;
        if (noteTextareaEl.value.trim() === content) {
          noteTextareaEl.value = saved;
          noteDraftsByQuestion.delete(qid);
          noteStatus = 'saved';
        } else {
          // User kept typing while save was in flight: preserve newer text as dirty draft
          noteDraftsByQuestion.set(qid, noteTextareaEl.value);
          noteStatus = 'dirty';
        }
      } else {
        const draft = noteDraftsByQuestion.get(qid);
        if (draft === undefined || String(draft).trim() === content) {
          noteDraftsByQuestion.delete(qid);
        }
      }
      callbacks.onNoteSaved?.(qid, saved);
      toast(saved ? '笔记已保存' : '笔记已清空', 'success');
    } catch (err) {
      if (currentNoteQuestionId === qid) {
        noteStatus = 'error';
      }
      toast(err?.message || '保存笔记失败', 'error');
    } finally {
      noteSaving = false;
      updateNoteMeta();
    }
  }

  /**
   * Append AI explanation or follow-up content into the current question's note,
   * preserving any existing note text, saving to backend, and refreshing the Note tab.
   * Guarded by the shared noteSaving mutex and dirty-input comparison so concurrent
   * edits by the user are never overwritten.
   * @param {string} tagLabel e.g. '【AI 解析】' or '【AI 追问】'
   * @param {string} content
   */
  async function appendNoteFromAi(tagLabel, content) {
    if (!activeQuestion || !noteTextareaEl || noteSaving || !api?.saveNote) return;
    const clean = String(content || '').trim();
    if (!clean) return;

    const qid = activeQuestion.id;
    const baseText = currentNoteQuestionId === qid
      ? noteTextareaEl.value.trim()
      : String(noteDraftsByQuestion.get(qid) ?? activeQuestion.state?.note ?? '').trim();

    const appendedBlock = `${tagLabel}\n${clean}`;
    const nextValue = baseText ? `${baseText}\n\n${appendedBlock}` : appendedBlock;

    noteSaving = true;
    noteDraftsByQuestion.set(qid, nextValue);
    if (currentNoteQuestionId === qid) {
      noteTextareaEl.value = nextValue;
      noteStatus = 'saving';
    }
    updateNoteMeta();

    try {
      const res = await api.saveNote(qid, nextValue);
      const saved = typeof res?.note === 'string' ? res.note : nextValue;
      if (activeQuestion && activeQuestion.id === qid) {
        if (!activeQuestion.state) activeQuestion.state = {};
        activeQuestion.state.note = saved;
      }
      if (currentNoteQuestionId === qid && noteTextareaEl) {
        noteSavedValue = saved;
        if (noteTextareaEl.value.trim() === nextValue) {
          noteTextareaEl.value = saved;
          noteDraftsByQuestion.delete(qid);
          noteStatus = 'saved';
        } else {
          // User edited note while append request was in flight: keep new input intact
          noteDraftsByQuestion.set(qid, noteTextareaEl.value);
          noteStatus = 'dirty';
        }
      } else {
        const draft = noteDraftsByQuestion.get(qid);
        if (draft === undefined || String(draft).trim() === nextValue) {
          noteDraftsByQuestion.delete(qid);
        }
      }
      callbacks.onNoteSaved?.(qid, saved);
      toast(`已追加存入笔记（${tagLabel}）`, 'success');
    } catch (err) {
      if (currentNoteQuestionId === qid) {
        noteStatus = 'error';
      }
      toast(err?.message || '存入笔记失败', 'error');
    } finally {
      noteSaving = false;
      updateNoteMeta();
    }
  }

  function syncNoteForQuestion(question) {
    if (!noteTextareaEl) return;
    const nextId = question ? question.id : null;
    const remoteNote = String(question?.state?.note ?? '');

    if (nextId === currentNoteQuestionId) {
      // Never clobber unsaved edits while re-rendering the same question
      if (noteStatus !== 'dirty' && !noteSaving && remoteNote !== noteSavedValue) {
        noteSavedValue = remoteNote;
        noteTextareaEl.value = remoteNote;
        updateNoteMeta();
      } else {
        updateTabDots();
      }
      return;
    }

    // Save dirty text of previous question into draft map so switching back keeps it
    if (currentNoteQuestionId !== null && noteTextareaEl.value !== noteSavedValue) {
      noteDraftsByQuestion.set(currentNoteQuestionId, noteTextareaEl.value);
    }

    cancelClearConfirm();
    currentNoteQuestionId = nextId;
    noteSavedValue = remoteNote;
    noteTextareaEl.disabled = nextId === null;

    if (nextId !== null && noteDraftsByQuestion.has(nextId)) {
      noteTextareaEl.value = noteDraftsByQuestion.get(nextId);
      noteStatus = noteTextareaEl.value === noteSavedValue ? 'saved' : 'dirty';
    } else {
      noteTextareaEl.value = remoteNote;
      noteStatus = 'saved';
    }
    updateNoteMeta();
  }

  function syncQuestion(question) {
    activeQuestion = question || null;
    syncNoteForQuestion(activeQuestion);

    const nextId = activeQuestion ? activeQuestion.id : null;
    if (nextId !== currentAiQuestionId) {
      stopAiElapsedTimer();
      aiFetchToken += 1;
      if (nextId === null) {
        currentAiQuestionId = null;
        aiState.status = 'idle';
        aiState.messages = [];
        renderAiStatus();
        renderAiThread();
        syncAiControlsDisabled();
      } else {
        // Load immediately if AI tab is visible (or preload lazily when opened)
        if (activeTab === 'ai') {
          loadAiForQuestion(activeQuestion);
        } else {
          // Reset marker so switching to AI tab will fetch cleanly, without destroying textarea/dom
          currentAiQuestionId = null;
          aiState.status = 'idle';
          aiState.cached = null;
          aiState.configured = null;
          aiState.messages = getAiThread(nextId);
          renderAiStatus();
          renderAiThread();
          syncAiControlsDisabled();
        }
      }
    }
    updateTabDots();
  }

  function buildRootDom() {
    backdropEl = h('div', {
      className: 'companion-backdrop',
      hidden: true,
      onClick: () => requestClose(),
    });

    tabButtons = {
      sheet: h(
        'button',
        {
          type: 'button',
          role: 'tab',
          className: 'companion-tab-btn',
          'aria-selected': 'true',
          onClick: () => setTab('sheet'),
        },
        icon('grid', { size: 15 }),
        h('span', null, '答题卡'),
      ),
      ai: h(
        'button',
        {
          type: 'button',
          role: 'tab',
          className: 'companion-tab-btn',
          'aria-selected': 'false',
          onClick: () => setTab('ai'),
        },
        icon('sparkles', { size: 15 }),
        h('span', null, 'AI 助教'),
        h('span', { className: 'companion-tab-dot is-ai', hidden: true, 'aria-hidden': 'true' }),
      ),
      note: h(
        'button',
        {
          type: 'button',
          role: 'tab',
          className: 'companion-tab-btn',
          'aria-selected': 'false',
          onClick: () => setTab('note'),
        },
        icon('note', { size: 15 }),
        h('span', null, '笔记'),
        h('span', { className: 'companion-tab-dot is-note', hidden: true, 'aria-hidden': 'true' }),
      ),
    };

    collapseBtn = h(
      'button',
      {
        type: 'button',
        className: 'icon-btn icon-btn--sm companion-close-btn',
        'aria-label': '折叠伴学栏',
        onClick: () => requestClose(),
      },
      icon('panelRight', { size: 17 }),
    );

    const head = h(
      'div',
      { className: 'companion-head' },
      h(
        'div',
        { className: 'companion-tabs', role: 'tablist', 'aria-label': '伴学栏' },
        tabButtons.sheet,
        tabButtons.ai,
        tabButtons.note,
      ),
      collapseBtn,
    );

    sheetPane = h('div', { className: 'companion-pane companion-pane-sheet' });
    aiPane = buildAiPane();
    notePane = buildNotePane();

    const body = h('div', { className: 'companion-body' }, sheetPane, aiPane, notePane);

    rootEl = h('aside', { className: 'companion-panel companion-rail', 'aria-label': '伴学栏' }, head, body);

    edgeHandleCountEl = h('span', { className: 'companion-edge-count' }, '0/0');
    edgeHandleEl = h(
      'button',
      {
        type: 'button',
        className: 'companion-edge-handle',
        title: '展开伴学栏 (G)',
        'aria-label': '展开伴学栏与答题卡',
        hidden: true,
        onClick: () => setOpen(true),
      },
      icon('grid', { size: 15 }),
      edgeHandleCountEl,
      h('span', { className: 'companion-edge-label' }, '答题卡'),
    );
  }

  function handleMediaChange(ev) {
    isDesktop = ev.matches;
    syncOpenClasses();
    if (activeTab === 'sheet') {
      renderSheet();
    }
    if (typeof callbacks.onOpenChange === 'function') {
      callbacks.onOpenChange(isCurrentlyOpen(), isDesktop);
    }
  }

  function mount(container) {
    if (!container) return;
    if (mountEl === container && rootEl && container.contains(rootEl)) {
      syncOpenClasses();
      syncTabUi();
      return;
    }
    mountEl = container;
    if (!rootEl) {
      buildRootDom();
    }
    clearChildren(container);
    container.append(backdropEl, rootEl);
    if (edgeHandleEl && edgeHandleEl.parentNode !== document.body) {
      document.body.appendChild(edgeHandleEl);
    }

    if (mq) {
      isDesktop = mq.matches;
      if (typeof mq.addEventListener === 'function') {
        mq.addEventListener('change', handleMediaChange);
      } else if (typeof mq.addListener === 'function') {
        mq.addListener(handleMediaChange);
      }
    }

    if (state?.quiz) {
      activeTab = ['sheet', 'ai', 'note'].includes(state.quiz.activePanelTab)
        ? state.quiz.activePanelTab
        : activeTab;
      if (typeof state.quiz.companionOpenDesktop === 'boolean') {
        openDesktop = state.quiz.companionOpenDesktop;
      }
      if (typeof state.quiz.companionOpenMobile === 'boolean') {
        openMobile = state.quiz.companionOpenMobile;
      }
    }

    syncOpenClasses();
    syncTabUi();
    renderSheet();
    if (activeQuestion) {
      syncQuestion(activeQuestion);
    }
  }

  function update(options = {}) {
    if (typeof options.onSelectIndex === 'function') callbacks.onSelectIndex = options.onSelectIndex;
    if (typeof options.onJumpQuestion === 'function') callbacks.onSelectIndex = options.onJumpQuestion;
    if (typeof options.onFilterChange === 'function') callbacks.onFilterChange = options.onFilterChange;
    if (typeof options.onSheetFilterChange === 'function') callbacks.onFilterChange = options.onSheetFilterChange;
    if (typeof options.onTabChange === 'function') callbacks.onTabChange = options.onTabChange;
    if (typeof options.onOpenChange === 'function') callbacks.onOpenChange = options.onOpenChange;
    if (typeof options.onClose === 'function') callbacks.onClose = options.onClose;
    if (typeof options.onNoteSaved === 'function') callbacks.onNoteSaved = options.onNoteSaved;
    if (typeof options.onAiCached === 'function') callbacks.onAiCached = options.onAiCached;
    if (typeof options.onSubmitExam === 'function') callbacks.onSubmitExam = options.onSubmitExam;

    if (Array.isArray(options.questions)) lastOptions.questions = options.questions;
    if (typeof options.currentIndex === 'number') lastOptions.currentIndex = options.currentIndex;
    if (typeof options.sheetFilter === 'string') lastOptions.filter = options.sheetFilter;
    else if (typeof options.filter === 'string') lastOptions.filter = options.filter;
    if (typeof options.isExam === 'boolean') lastOptions.isExam = options.isExam;
    if (typeof options.showAnswerAfterAnswer === 'boolean') lastOptions.showAnswerAfterAnswer = options.showAnswerAfterAnswer;
    if ('flaggedIds' in options) lastOptions.flaggedIds = options.flaggedIds || null;
    if (typeof options.examSubmitting === 'boolean') lastOptions.examSubmitting = options.examSubmitting;
    if (typeof options.canUseAi === 'boolean') lastOptions.canUseAi = options.canUseAi;

    if (options.activeTab && ['sheet', 'ai', 'note'].includes(options.activeTab) && options.activeTab !== activeTab) {
      activeTab = (options.activeTab === 'ai' && !isAiAllowed()) ? 'sheet' : options.activeTab;
    }
    syncTabUi();
    const nextOpen = typeof options.isOpen === 'boolean'
      ? options.isOpen
      : typeof options.open === 'boolean'
        ? options.open
        : undefined;
    if (typeof nextOpen === 'boolean') {
      if (isDesktop) openDesktop = nextOpen;
      else openMobile = nextOpen;
      syncOpenClasses();
    }

    updateEdgeHandleCounter();
    renderSheet();

    if ('currentQuestion' in options) {
      syncQuestion(options.currentQuestion);
    } else if ('question' in options) {
      syncQuestion(options.question);
    } else if (Array.isArray(options.questions)) {
      const q = options.questions[lastOptions.currentIndex] || null;
      syncQuestion(q);
    }
  }

  function destroy() {
    stopAiElapsedTimer();
    cancelClearConfirm();
    if (mq) {
      if (typeof mq.removeEventListener === 'function') {
        mq.removeEventListener('change', handleMediaChange);
      } else if (typeof mq.removeListener === 'function') {
        mq.removeListener(handleMediaChange);
      }
    }
    if (mountEl) {
      clearChildren(mountEl);
      mountEl = null;
    }
    if (edgeHandleEl && edgeHandleEl.parentNode) {
      edgeHandleEl.parentNode.removeChild(edgeHandleEl);
    }
    rootEl = null;
    backdropEl = null;
    edgeHandleEl = null;
    edgeHandleCountEl = null;
    tabButtons = {};
    collapseBtn = null;
    sheetPane = null;
    aiPane = null;
    notePane = null;
    aiScrollEl = null;
    aiStatusEl = null;
    aiPresetsEl = null;
    aiThreadEl = null;
    aiInputEl = null;
    aiSendBtn = null;
    aiClearBtn = null;
    noteTextareaEl = null;
    noteCountEl = null;
    noteStatusEl = null;
    noteSaveBtn = null;
    noteClearWrap = null;
    currentAiQuestionId = null;
    currentNoteQuestionId = null;
  }

  return {
    mount,
    update,
    setTab,
    focusNote,
    saveCurrentNote,
    saveNote: saveCurrentNote,
    syncQuestion,
    setOpen,
    isOpen: isCurrentlyOpen,
    getTab: () => activeTab,
    appendNoteFromAi,
    destroy,
  };
}
