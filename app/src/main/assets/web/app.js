/**
 * Linti LAN Web App entry point.
 * Coordinates routing (pair / workbench / quiz), theme & font preferences
 * (localStorage only), heartbeat disconnect detection, and overlays.
 */

import { createApiClient } from './api.js';
import {
  createInitialState,
  saveTheme,
  saveFontSize,
  THEMES,
  THEME_LABELS,
  FONT_SIZES,
  FONT_LABELS,
  TYPE_ORDER,
  TYPE_SHORT_LABELS,
  MODE_LABELS,
  h,
  icon,
  clearChildren,
} from './state.js';
import { renderAnswerSheet } from './sheet.js';
import { createQuizController } from './quiz.js';
import { attachShortcuts, SHORTCUT_GROUPS } from './shortcuts.js';

const HEARTBEAT_INTERVAL_MS = 30_000;
const COUNT_OPTIONS = [10, 20, 30, 50, 0]; // 0 = all

const appRoot = document.getElementById('app');
const overlayRoot = document.getElementById('overlay-root');
const toastRoot = document.getElementById('toast-root');

const state = createInitialState();

// Apply stored theme and font size immediately on boot.
document.documentElement.setAttribute('data-theme', state.theme);
document.documentElement.setAttribute('data-font', state.fontSize);

let lockTimer = null;
let heartbeatTimer = null;
let toastSeq = 0;

function toast(message, tone = 'info') {
  const id = ++toastSeq;
  const el = h(
    'div',
    {
      className: `toast${tone === 'error' ? ' is-error' : tone === 'success' ? ' is-success' : ''}`,
      dataset: { id: String(id) },
    },
    message,
  );
  toastRoot.appendChild(el);
  window.setTimeout(() => {
    if (el.parentNode) el.parentNode.removeChild(el);
  }, 2400);
}

const api = createApiClient({
  onUnauthorized: () => {
    if (state.view !== 'pair') {
      quizCtrl.flushSequenceSync();
      quizCtrl.cancelAutoAdvance(false);
      state.view = 'pair';
      state.pairPin = '';
      state.pairError = '会话已失效，请重新输入配对码';
      state.shortcutsOpen = false;
      state.lightboxImage = null;
      render();
    }
  },
  onConnectionChange: (connected) => {
    if (state.connected !== connected) {
      state.connected = connected;
      renderDisconnectBannerOnly();
    }
  },
});

const quizCtrl = createQuizController({
  state,
  api,
  toast,
  onRender: () => {
    if (state.view === 'quiz') {
      renderQuizContentOnly();
    }
  },
  onOpenLightbox: (img) => {
    state.lightboxImage = img;
    renderOverlays();
  },
  onRefreshSheet: () => {
    if (state.view === 'quiz') {
      renderSheetPanelsOnly();
    }
  },
});

function setTheme(theme) {
  if (!THEMES.includes(theme)) return;
  state.theme = theme;
  state.themeInitialized = true;
  saveTheme(theme);
  updateThemeControlsState();
}

function cycleFontSize() {
  const idx = FONT_SIZES.indexOf(state.fontSize);
  const next = FONT_SIZES[(idx + 1) % FONT_SIZES.length];
  state.fontSize = next;
  saveFontSize(next);
  toast(`字号：${FONT_LABELS[next]}`, 'info');
  updateFontButtonsState();
}

function updateThemeControlsState() {
  document.querySelectorAll('[data-theme-pick]').forEach((btn) => {
    const active = btn.getAttribute('data-theme-pick') === state.theme;
    btn.classList.toggle('is-active', active);
    btn.setAttribute('aria-pressed', String(active));
  });
}

function updateFontButtonsState() {
  document.querySelectorAll('[data-action="cycle-font"]').forEach((btn) => {
    btn.setAttribute('title', `字号：${FONT_LABELS[state.fontSize]}（点击切换）`);
  });
}

function applyServerPreferences(prefs) {
  if (!prefs || typeof prefs !== 'object') return;
  state.preferences = {
    ...state.preferences,
    autoAdvanceOnCorrect: prefs.autoAdvanceOnCorrect !== false,
    autoAdvanceDelayMs: Number(prefs.autoAdvanceDelayMs) || 1200,
    eyeCarePaperMode: Boolean(prefs.eyeCarePaperMode),
    masteryThreshold: Number(prefs.masteryThreshold) || 2,
    skipMasteredInPractice: prefs.skipMasteredInPractice !== false,
    shufflePracticeOptions: Boolean(prefs.shufflePracticeOptions),
  };
  state.config.skipMastered = state.preferences.skipMasteredInPractice;
  state.config.shuffleOptions = state.preferences.shufflePracticeOptions;

  // Initialize theme from phone preference only if browser has never set one locally.
  if (!state.themeInitialized) {
    state.theme = state.preferences.eyeCarePaperMode ? 'paper' : 'light';
    state.themeInitialized = true;
    saveTheme(state.theme);
  }
}

function renderThemeDots() {
  return h(
    'div',
    { className: 'theme-pill-group', role: 'group', 'aria-label': '主题切换' },
    ...THEMES.map((t) =>
      h(
        'button',
        {
          type: 'button',
          className: `theme-dot-btn${state.theme === t ? ' is-active' : ''}`,
          'data-theme-pick': t,
          title: THEME_LABELS[t],
          'aria-label': `切换到${THEME_LABELS[t]}主题`,
          'aria-pressed': String(state.theme === t),
          onClick: () => setTheme(t),
        },
        h('span', { className: `theme-dot is-${t}` }),
      ),
    ),
  );
}

function renderFontButton() {
  return h(
    'button',
    {
      type: 'button',
      className: 'font-btn',
      'data-action': 'cycle-font',
      title: `字号：${FONT_LABELS[state.fontSize]}（点击切换）`,
      'aria-label': '切换阅读字号',
      onClick: () => cycleFontSize(),
    },
    'Aa',
  );
}

function renderDisconnectBannerOnly() {
  const existing = document.getElementById('disconnect-banner');
  if (state.connected) {
    if (existing) existing.remove();
    return;
  }
  if (existing) return;
  const banner = h(
    'div',
    { id: 'disconnect-banner', className: 'disconnect-banner', role: 'alert' },
    icon('wifiOff', { size: 16 }),
    h('span', null, '与手机连接已断开'),
    h(
      'button',
      {
        type: 'button',
        className: 'banner-retry',
        onClick: async () => {
          await checkHeartbeat(false);
          if (state.connected && state.view === 'workbench') {
            loadWorkbench();
          }
        },
      },
      '重试连接',
    ),
  );
  appRoot.prepend(banner);
}

async function checkHeartbeat(silent = true) {
  try {
    const res = await api.getAuthStatus({ silentConnection: false });
    state.connected = true;
    if (res && typeof res.appVersion === 'string') {
      state.appVersion = res.appVersion;
    }
    renderDisconnectBannerOnly();
    if (res && !res.authenticated && state.view !== 'pair' && state.view !== 'boot') {
      quizCtrl.flushSequenceSync();
      state.view = 'pair';
      state.pairError = '连接会话已重置，请重新配对';
      render();
    } else if (!silent && res?.authenticated) {
      toast('已恢复连接', 'success');
    }
  } catch {
    state.connected = false;
    renderDisconnectBannerOnly();
  }
}

function startHeartbeat() {
  if (heartbeatTimer !== null) return;
  heartbeatTimer = window.setInterval(() => {
    if (document.visibilityState === 'hidden') return;
    checkHeartbeat(true);
  }, HEARTBEAT_INTERVAL_MS);
}

function startLockCountdown(retryAfterSeconds) {
  stopLockCountdown();
  const secs = Math.max(1, Number(retryAfterSeconds) || 60);
  state.pairLockUntil = Date.now() + secs * 1000;
  lockTimer = window.setInterval(() => {
    const left = Math.ceil((state.pairLockUntil - Date.now()) / 1000);
    if (left <= 0) {
      stopLockCountdown();
      state.pairLockUntil = 0;
      state.pairError = '';
      render();
    } else {
      const countdownEl = document.getElementById('pair-lock-text');
      if (countdownEl) {
        countdownEl.textContent = `尝试次数过多，请 ${left} 秒后再试`;
      }
      const btn = document.getElementById('pair-submit-btn');
      if (btn) btn.textContent = `已锁定 (${left}s)`;
    }
  }, 500);
}

function stopLockCountdown() {
  if (lockTimer !== null) {
    window.clearInterval(lockTimer);
    lockTimer = null;
  }
}

async function submitPairPin() {
  if (state.pairSubmitting) return;
  if (state.pairLockUntil > Date.now()) return;
  const pin = state.pairPin.replace(/\D/g, '').slice(0, 6);
  if (pin.length !== 6) {
    state.pairError = '请输入完整的 6 位数字配对码';
    render();
    return;
  }

  state.pairSubmitting = true;
  state.pairError = '';
  render();

  try {
    await api.pair(pin);
    stopLockCountdown();
    state.pairLockUntil = 0;
    state.pairPin = '';
    const status = await api.getAuthStatus();
    if (status?.preferences) applyServerPreferences(status.preferences);
    if (status?.appVersion) state.appVersion = status.appVersion;
    state.view = 'workbench';
    render();
    await loadWorkbench();
  } catch (err) {
    if (err.status === 429) {
      const retry = Number(err.data?.retryAfterSeconds) || 60;
      state.pairError = `尝试次数过多，请 ${retry} 秒后再试`;
      startLockCountdown(retry);
    } else if (err.status === 401) {
      const remain = err.data?.remainingAttempts;
      state.pairError = typeof remain === 'number'
        ? `配对码不正确，还可尝试 ${remain} 次`
        : (err.message || '配对码不正确');
      state.pairPin = '';
    } else {
      state.pairError = err.message || '配对失败，请重试';
    }
  } finally {
    state.pairSubmitting = false;
    render();
    window.requestAnimationFrame(() => {
      const input = document.getElementById('pin-input');
      if (input && state.view === 'pair' && state.pairLockUntil <= Date.now()) {
        input.focus();
      }
    });
  }
}

async function logout() {
  quizCtrl.flushSequenceSync();
  quizCtrl.cancelAutoAdvance(false);
  try {
    await api.logout();
  } catch {
    // Ignore logout network error and still drop to pair view.
  }
  state.banks = [];
  state.bankMeta = null;
  state.activeBankId = null;
  state.quiz.questions = [];
  state.view = 'pair';
  state.pairPin = '';
  state.pairError = '';
  render();
}

async function loadWorkbench(keepBankId = null) {
  state.workbenchLoading = true;
  state.workbenchError = '';
  render();

  try {
    const res = await api.getBanks();
    state.banks = Array.isArray(res?.banks) ? res.banks : [];
    const preferredId = keepBankId ?? state.activeBankId ?? res?.activeBankId ?? state.banks[0]?.id ?? null;
    const exists = state.banks.some((b) => b.id === preferredId);
    state.activeBankId = exists ? preferredId : (state.banks[0]?.id ?? null);

    if (state.activeBankId !== null) {
      await loadBankMeta(state.activeBankId, false);
    } else {
      state.bankMeta = null;
    }
  } catch (err) {
    if (err.status !== 401) {
      state.workbenchError = err.message || '加载题库失败';
    }
  } finally {
    state.workbenchLoading = false;
    render();
  }
}

async function loadBankMeta(bankId, shouldRender = true) {
  try {
    const meta = await api.getBankMeta(bankId);
    state.bankMeta = meta || null;
    state.config.chapterId = null;
    state.config.tag = '';
    state.config.types = [];
  } catch (err) {
    if (err.status !== 401) {
      toast(err.message || '加载筛选信息失败', 'error');
    }
    state.bankMeta = null;
  }
  if (shouldRender) render();
}

async function startPractice(modeOverride = null) {
  const mode = modeOverride || state.selectedMode;
  const bankId = state.activeBankId;
  if (bankId === null) {
    toast('请先选择题库', 'info');
    return;
  }

  const params = {
    mode,
    bankId,
    skipMastered: state.config.skipMastered,
    shuffleOptions: state.config.shuffleOptions,
  };

  if (mode === 'CHAPTER') {
    if (state.config.chapterId === null) {
      toast('请先选择一个章节', 'info');
      return;
    }
    params.chapterId = state.config.chapterId;
  } else if (mode === 'TOPIC') {
    if (state.config.types.length > 0) params.types = state.config.types;
    if (state.config.tag) params.tag = state.config.tag;
    if (state.config.chapterId !== null) params.chapterId = state.config.chapterId;
    if (state.config.count > 0) params.count = state.config.count;
  } else if (mode === 'RANDOM') {
    if (state.config.count > 0) params.count = state.config.count;
  }

  try {
    toast('正在加载题目…', 'info');
    const res = await api.getPracticeQuestions(params);
    const questions = Array.isArray(res?.questions) ? res.questions : [];
    if (questions.length === 0) {
      toast('该模式下暂无可练题目', 'info');
      return;
    }

    const activeBank = state.banks.find((b) => b.id === bankId);
    const startIdx = mode === 'SEQUENCE'
      ? Math.max(0, Math.min(questions.length - 1, Number(res.startIndex) || 0))
      : 0;

    state.quiz = {
      ...state.quiz,
      bankId: res.bankId ?? bankId,
      bankName: activeBank?.name || '',
      mode: res.mode || mode,
      roundStartedAt: Number(res.roundStartedAt) || Date.now(),
      questions,
      currentIndex: startIdx,
      practiceMode: 'answer',
      sheetFilter: 'all',
      sheetOpenMobile: false,
      noteOpen: false,
      noteSaving: false,
      submittingId: null,
      eliminatedByQuestion: new Map(),
      multiDraftByQuestion: new Map(),
      fillDraftByQuestion: new Map(),
      essayDraftByQuestion: new Map(),
      essayRevealedByQuestion: new Set(),
      groupCollapsedById: new Set(),
    };
    state.view = 'quiz';
    render();
    window.scrollTo({ top: 0, behavior: 'auto' });
  } catch (err) {
    if (err.status !== 401) {
      toast(err.message || '加载题目失败', 'error');
    }
  }
}

function returnToWorkbench() {
  quizCtrl.flushSequenceSync();
  quizCtrl.cancelAutoAdvance(false);
  state.quiz.sheetOpenMobile = false;
  state.shortcutsOpen = false;
  state.lightboxImage = null;
  state.view = 'workbench';
  render();
  loadWorkbench(state.activeBankId);
}

/* ── Views ───────────────────────────────────────────────────── */

function renderBoot() {
  appRoot.appendChild(
    h(
      'div',
      { className: 'boot-screen' },
      h('div', { className: 'boot-spinner', 'aria-hidden': 'true' }),
      h('div', { className: 'boot-label' }, '临题'),
    ),
  );
}

function renderPair() {
  const lockedLeft = state.pairLockUntil > Date.now()
    ? Math.ceil((state.pairLockUntil - Date.now()) / 1000)
    : 0;
  const isLocked = lockedLeft > 0;
  const pin = state.pairPin;

  const pinInput = h('input', {
    id: 'pin-input',
    type: 'text',
    inputmode: 'numeric',
    pattern: '[0-9]*',
    maxlength: '6',
    autocomplete: 'one-time-code',
    className: 'pin-real-input',
    value: pin,
    disabled: isLocked || state.pairSubmitting,
    'aria-label': '6 位数字配对码',
    onInput: (e) => {
      const cleaned = String(e.target.value || '').replace(/\D/g, '').slice(0, 6);
      state.pairPin = cleaned;
      e.target.value = cleaned;
      updatePinSlots();
      if (cleaned.length === 6 && !state.pairSubmitting && state.pairLockUntil <= Date.now()) {
        submitPairPin();
      }
    },
    onKeydown: (e) => {
      if (e.key === 'Enter' && !e.isComposing) {
        e.preventDefault();
        submitPairPin();
      }
    },
  });

  function updatePinSlots() {
    const slots = document.querySelectorAll('.pin-slot');
    slots.forEach((slot, i) => {
      const ch = state.pairPin[i] || '';
      slot.textContent = ch;
      slot.classList.toggle('is-filled', Boolean(ch));
      slot.classList.toggle('is-active', i === Math.min(state.pairPin.length, 5));
    });
  }

  const slotsEl = h(
    'div',
    { className: 'pin-slots', 'aria-hidden': 'true' },
    ...[0, 1, 2, 3, 4, 5].map((i) =>
      h(
        'div',
        {
          className: `pin-slot${pin[i] ? ' is-filled' : ''}${i === Math.min(pin.length, 5) ? ' is-active' : ''}`,
        },
        pin[i] || '',
      ),
    ),
  );

  const errorBanner = state.pairError
    ? h(
        'div',
        { className: 'pair-error', role: 'alert' },
        icon('alert', { size: 16 }),
        h('span', { id: 'pair-lock-text' }, state.pairError),
      )
    : null;

  appRoot.appendChild(
    h(
      'div',
      { className: 'pair-page' },
      h(
        'div',
        { className: 'pair-top' },
        h(
          'div',
          { className: 'topbar-brand' },
          h('span', { className: 'brand-mark' }, '临'),
          h('span', null, '临题'),
        ),
        renderThemeDots(),
      ),
      h(
        'div',
        { className: 'pair-center' },
        h(
          'div',
          { className: 'pair-card' },
          h(
            'div',
            { className: 'pair-hero' },
            h('span', { className: 'pair-hero-badge' }, icon('lock', { size: 13 }), '局域网连接'),
            h('h1', { className: 'pair-title' }, '输入 6 位配对码'),
            h('p', { className: 'pair-subtitle' }, '在手机端「电脑 / 平板刷题」查看当前配对码'),
          ),
          h(
            'form',
            {
              className: 'pair-form',
              onSubmit: (e) => {
                e.preventDefault();
                submitPairPin();
              },
            },
            h('div', { className: 'pin-box-wrap' }, slotsEl, pinInput),
            errorBanner,
            h(
              'button',
              {
                id: 'pair-submit-btn',
                type: 'submit',
                className: 'btn btn-primary btn-lg pair-submit-btn',
                disabled: isLocked || state.pairSubmitting || pin.length !== 6,
              },
              isLocked
                ? `已锁定 (${lockedLeft}s)`
                : state.pairSubmitting
                  ? '正在验证…'
                  : '连接题库',
            ),
          ),
        ),
      ),
    ),
  );

  window.requestAnimationFrame(() => {
    if (!isLocked) pinInput.focus();
  });
}

function renderWorkbench() {
  const activeBank = state.banks.find((b) => b.id === state.activeBankId) || null;
  const meta = state.bankMeta;

  const topbar = h(
    'header',
    { className: 'topbar' },
    h(
      'div',
      { className: 'topbar-left' },
      h(
        'div',
        { className: 'topbar-brand' },
        h('span', { className: 'brand-mark' }, '临'),
        h('span', null, '临题'),
      ),
      state.appVersion
        ? h('span', { className: 'topbar-mode-pill' }, `v${state.appVersion}`)
        : null,
    ),
    h(
      'div',
      { className: 'topbar-right' },
      renderThemeDots(),
      renderFontButton(),
      h(
        'button',
        {
          type: 'button',
          className: 'icon-btn',
          title: '刷新题库',
          'aria-label': '刷新题库',
          onClick: () => loadWorkbench(state.activeBankId),
        },
        icon('refresh', { size: 17 }),
      ),
      h(
        'button',
        {
          type: 'button',
          className: 'icon-btn',
          title: '退出配对',
          'aria-label': '退出配对',
          onClick: () => logout(),
        },
        icon('logout', { size: 17 }),
      ),
    ),
  );

  const main = h('main', { className: 'workbench-main' });

  if (state.workbenchLoading && state.banks.length === 0) {
    main.appendChild(
      h('div', { className: 'empty-card' }, h('div', { className: 'boot-spinner' })),
    );
    appRoot.append(topbar, main);
    return;
  }

  if (state.workbenchError && state.banks.length === 0) {
    main.appendChild(
      h(
        'div',
        { className: 'empty-card' },
        h('div', { className: 'empty-title' }, state.workbenchError),
        h(
          'button',
          { type: 'button', className: 'btn btn-primary', onClick: () => loadWorkbench() },
          '重试',
        ),
      ),
    );
    appRoot.append(topbar, main);
    return;
  }

  if (!activeBank) {
    main.appendChild(
      h(
        'div',
        { className: 'empty-card' },
        h('div', { className: 'empty-title' }, '手机端还没有可用题库'),
      ),
    );
    appRoot.append(topbar, main);
    return;
  }

  // Hero card
  const total = Number(activeBank.totalCount) || 0;
  const answered = Number(activeBank.answeredCount) || 0;
  const wrong = Number(activeBank.wrongCount) || 0;
  const mastered = Number(activeBank.masteredCount) || 0;
  const pct = total > 0 ? Math.min(100, Math.round((answered / total) * 100)) : 0;
  const seqIdx = Number(activeBank.sequenceIndex) || 0;

  main.appendChild(
    h(
      'section',
      { className: 'hero-card' },
      h(
        'div',
        null,
        h('div', { className: 'hero-eyebrow' }, '当前题库'),
        h('h1', { className: 'hero-title' }, activeBank.name),
        h(
          'div',
          { className: 'hero-stats' },
          h(
            'div',
            { className: 'hero-stat' },
            h('span', { className: 'hero-stat-value is-accent' }, `${pct}%`),
            h('span', { className: 'hero-stat-label' }, `已练 ${answered}/${total}`),
          ),
          h(
            'div',
            { className: 'hero-stat' },
            h('span', { className: 'hero-stat-value' }, wrong),
            h('span', { className: 'hero-stat-label' }, '错题'),
          ),
          h(
            'div',
            { className: 'hero-stat' },
            h('span', { className: 'hero-stat-value' }, mastered),
            h('span', { className: 'hero-stat-label' }, '已斩'),
          ),
        ),
        h(
          'div',
          { className: 'hero-progress', 'aria-hidden': 'true' },
          h('div', { className: 'hero-progress-fill', style: { width: `${pct}%` } }),
        ),
      ),
      h(
        'button',
        {
          type: 'button',
          className: 'hero-cta',
          disabled: total === 0,
          onClick: () => startPractice('SEQUENCE'),
        },
        icon('play', { size: 17, filled: true }),
        seqIdx > 0 && seqIdx < total ? `继续第 ${seqIdx + 1} 题` : '开始顺序练习',
      ),
    ),
  );

  // Bank selector (only show grid if >= 2 banks)
  if (state.banks.length > 1) {
    main.appendChild(
      h(
        'section',
        { className: 'section-block' },
        h('h2', { className: 'section-title' }, `题库切换 (${state.banks.length})`),
        h(
          'div',
          { className: 'bank-grid' },
          ...state.banks.map((bank) => {
            const bt = Number(bank.totalCount) || 0;
            const ba = Number(bank.answeredCount) || 0;
            const bp = bt > 0 ? Math.min(100, Math.round((ba / bt) * 100)) : 0;
            return h(
              'button',
              {
                type: 'button',
                className: `bank-card${bank.id === state.activeBankId ? ' is-active' : ''}`,
                onClick: () => {
                  if (bank.id === state.activeBankId) return;
                  state.activeBankId = bank.id;
                  loadBankMeta(bank.id, true);
                },
              },
              h('div', { className: 'bank-card-name' }, bank.name),
              h(
                'div',
                { className: 'bank-card-meta' },
                h('span', null, `${ba}/${bt} 题`),
                h('span', null, `${bp}%`),
              ),
              h(
                'div',
                { className: 'bank-card-bar' },
                h('div', { className: 'bank-card-bar-fill', style: { width: `${bp}%` } }),
              ),
            );
          }),
        ),
      ),
    );
  }

  // Practice Modes
  const modeDefs = [
    { id: 'SEQUENCE', name: MODE_LABELS.SEQUENCE, ic: 'listOrdered', stat: seqIdx > 0 ? `上次第 ${seqIdx + 1} 题` : `共 ${total} 题` },
    { id: 'RANDOM', name: MODE_LABELS.RANDOM, ic: 'shuffle', stat: '打乱抽题' },
    { id: 'CHAPTER', name: MODE_LABELS.CHAPTER, ic: 'layers', stat: `${(meta?.chapters || []).length} 个章节` },
    { id: 'TOPIC', name: MODE_LABELS.TOPIC, ic: 'target', stat: '按题型 / 标签' },
    { id: 'WRONG', name: MODE_LABELS.WRONG, ic: 'alert', stat: `${meta?.wrongCount ?? wrong} 道错题` },
    { id: 'FAVORITE', name: MODE_LABELS.FAVORITE, ic: 'star', stat: `${meta?.favoriteCount ?? 0} 道收藏` },
  ];

  main.appendChild(
    h(
      'section',
      { className: 'section-block' },
      h('h2', { className: 'section-title' }, '练习模式'),
      h(
        'div',
        { className: 'mode-grid' },
        ...modeDefs.map((m) =>
          h(
            'button',
            {
              type: 'button',
              className: `mode-card${state.selectedMode === m.id ? ' is-active' : ''}`,
              onClick: () => {
                state.selectedMode = m.id;
                if (m.id === 'CHAPTER' && state.config.chapterId === null && Array.isArray(meta?.chapters) && meta.chapters.length > 0) {
                  state.config.chapterId = meta.chapters[0].id;
                }
                render();
              },
            },
            h('span', { className: 'mode-icon' }, icon(m.ic, { size: 18 })),
            h(
              'span',
              { className: 'mode-info' },
              h('div', { className: 'mode-name' }, m.name),
              h('div', { className: 'mode-stat' }, m.stat),
            ),
          ),
        ),
      ),
    ),
  );

  // Mode config panel
  const configRows = [];
  const mode = state.selectedMode;

  if (mode === 'CHAPTER' || mode === 'TOPIC') {
    const chapters = Array.isArray(meta?.chapters) ? meta.chapters : [];
    if (chapters.length > 0) {
      configRows.push(
        h(
          'div',
          { className: 'config-row' },
          h('div', { className: 'config-label' }, mode === 'CHAPTER' ? '选择章节' : '章节（可选）'),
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
                      render();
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
                    render();
                  },
                },
                ch.name,
                h('span', { className: 'chip-count' }, ch.count),
              ),
            ),
          ),
        ),
      );
    }
  }

  if (mode === 'TOPIC') {
    const typeCounts = meta?.typeCounts || {};
    const availableTypes = TYPE_ORDER.filter((t) => (Number(typeCounts[t]) || 0) > 0);
    if (availableTypes.length > 0) {
      configRows.push(
        h(
          'div',
          { className: 'config-row' },
          h('div', { className: 'config-label' }, '题型（可多选，留空全选）'),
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
                  onClick: () => {
                    if (selected) {
                      state.config.types = state.config.types.filter((x) => x !== t);
                    } else {
                      state.config.types = [...state.config.types, t];
                    }
                    render();
                  },
                },
                TYPE_SHORT_LABELS[t] || t,
                h('span', { className: 'chip-count' }, typeCounts[t]),
              );
            }),
          ),
        ),
      );
    }

    const tags = Array.isArray(meta?.tags) ? meta.tags : [];
    if (tags.length > 0) {
      configRows.push(
        h(
          'div',
          { className: 'config-row' },
          h('div', { className: 'config-label' }, '知识点标签（可选）'),
          h(
            'div',
            { className: 'chip-group' },
            h(
              'button',
              {
                type: 'button',
                className: `filter-chip${state.config.tag === '' ? ' is-active' : ''}`,
                onClick: () => {
                  state.config.tag = '';
                  render();
                },
              },
              '不限',
            ),
            ...tags.map((tg) =>
              h(
                'button',
                {
                  type: 'button',
                  className: `filter-chip${state.config.tag === tg.name ? ' is-active' : ''}`,
                  onClick: () => {
                    state.config.tag = state.config.tag === tg.name ? '' : tg.name;
                    render();
                  },
                },
                `#${tg.name}`,
                h('span', { className: 'chip-count' }, tg.count),
              ),
            ),
          ),
        ),
      );
    }
  }

  if (mode === 'RANDOM' || mode === 'TOPIC') {
    configRows.push(
      h(
        'div',
        { className: 'config-row' },
        h('div', { className: 'config-label' }, '题量'),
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
                  render();
                },
              },
              cnt === 0 ? '全部' : `${cnt} 题`,
            ),
          ),
        ),
      ),
    );
  }

  const footer = h(
    'div',
    { className: 'config-footer' },
    h(
      'div',
      { className: 'switch-row' },
      h(
        'label',
        { className: 'toggle' },
        h('input', {
          type: 'checkbox',
          checked: state.config.skipMastered,
          onChange: (e) => {
            state.config.skipMastered = e.target.checked;
          },
        }),
        h('span', { className: 'toggle-track' }, h('span', { className: 'toggle-thumb' })),
        h('span', null, '跳过已斩'),
      ),
      h(
        'label',
        { className: 'toggle' },
        h('input', {
          type: 'checkbox',
          checked: state.config.shuffleOptions,
          onChange: (e) => {
            state.config.shuffleOptions = e.target.checked;
          },
        }),
        h('span', { className: 'toggle-track' }, h('span', { className: 'toggle-thumb' })),
        h('span', null, '选项乱序'),
      ),
    ),
    h(
      'button',
      {
        type: 'button',
        className: 'btn btn-primary btn-lg',
        onClick: () => startPractice(mode),
      },
      icon('play', { size: 16, filled: true }),
      `开始${MODE_LABELS[mode] || '练习'}`,
    ),
  );

  main.appendChild(h('section', { className: 'config-panel' }, ...configRows, footer));
  appRoot.append(topbar, main);
}

function renderQuiz() {
  const q = state.quiz;
  const topbar = h(
    'header',
    { className: 'topbar' },
    h(
      'div',
      { className: 'topbar-left' },
      h(
        'button',
        {
          type: 'button',
          className: 'icon-btn',
          'data-action': 'back-workbench',
          title: '返回工作台',
          'aria-label': '返回工作台',
          onClick: () => returnToWorkbench(),
        },
        icon('back', { size: 20 }),
      ),
      h(
        'div',
        { className: 'topbar-title-group' },
        h('span', { className: 'topbar-bank' }, q.bankName || '临题'),
        h('span', { className: 'topbar-mode-pill' }, MODE_LABELS[q.mode] || q.mode),
      ),
    ),
    h(
      'div',
      { className: 'topbar-right' },
      h(
        'div',
        { className: 'segmented', role: 'group', 'aria-label': '作答模式' },
        h(
          'button',
          {
            type: 'button',
            className: `segmented-btn${q.practiceMode === 'answer' ? ' is-active' : ''}`,
            'data-practice-mode': 'answer',
            onClick: () => {
              if (state.quiz.practiceMode !== 'answer') quizCtrl.toggleReciteMode();
            },
          },
          '答题',
        ),
        h(
          'button',
          {
            type: 'button',
            className: `segmented-btn${q.practiceMode === 'recite' ? ' is-active' : ''}`,
            'data-practice-mode': 'recite',
            onClick: () => {
              if (state.quiz.practiceMode !== 'recite') quizCtrl.toggleReciteMode();
            },
          },
          '背题',
        ),
      ),
      h('span', { className: 'desktop-only' }, renderThemeDots()),
      renderFontButton(),
      h(
        'button',
        {
          type: 'button',
          className: 'icon-btn desktop-only',
          title: '快捷键 (?)',
          'aria-label': '打开快捷键说明',
          onClick: () => {
            state.shortcutsOpen = !state.shortcutsOpen;
            renderOverlays();
          },
        },
        icon('keyboard', { size: 18 }),
      ),
      h(
        'button',
        {
          type: 'button',
          className: `icon-btn desktop-only${q.sheetOpenDesktop ? ' is-active' : ''}`,
          'data-action': 'toggle-sheet',
          title: '答题卡 (G)',
          'aria-label': '切换答题卡',
          onClick: () => toggleSheet(),
        },
        icon('grid', { size: 18 }),
      ),
    ),
  );

  const quizMain = h('main', { id: 'quiz-main', className: 'quiz-main' });
  const sheetRail = h('aside', { id: 'sheet-rail', className: 'sheet-rail', 'aria-label': '答题卡' });

  const workspace = h(
    'div',
    {
      id: 'quiz-workspace',
      className: `quiz-workspace${q.sheetOpenDesktop ? '' : ' is-sheet-collapsed'}`,
    },
    quizMain,
    q.sheetOpenDesktop ? sheetRail : null,
  );

  const mobileBar = h('nav', { id: 'mobile-bottom-bar', className: 'mobile-bottom-bar mobile-only', 'aria-label': '刷题操作栏' });

  appRoot.append(topbar, workspace, mobileBar);

  renderQuizContentOnly();
  renderSheetPanelsOnly();
}

function renderQuizContentOnly() {
  const quizMain = document.getElementById('quiz-main');
  if (quizMain) {
    quizCtrl.renderQuestionView(quizMain);
  }
  // Sync segmented mode buttons
  document.querySelectorAll('[data-practice-mode]').forEach((btn) => {
    btn.classList.toggle('is-active', btn.getAttribute('data-practice-mode') === state.quiz.practiceMode);
  });
  renderMobileBottomBar();
}

function renderMobileBottomBar() {
  const bar = document.getElementById('mobile-bottom-bar');
  if (!bar) return;
  clearChildren(bar);

  const total = state.quiz.questions.length;
  const idx = state.quiz.currentIndex;
  const question = quizCtrl.currentQuestion();
  const st = question?.state || {};

  bar.append(
    h(
      'button',
      {
        type: 'button',
        className: 'mobile-bar-btn',
        disabled: idx <= 0,
        onClick: () => quizCtrl.prev(),
      },
      icon('back', { size: 19 }),
      '上题',
    ),
    h(
      'button',
      {
        type: 'button',
        className: 'mobile-bar-btn',
        onClick: () => {
          state.quiz.sheetOpenMobile = true;
          renderSheetPanelsOnly();
        },
      },
      icon('grid', { size: 19 }),
      `${idx + 1}/${total}`,
    ),
    h(
      'button',
      {
        type: 'button',
        className: `mobile-bar-btn${st.isFavorite ? ' is-fav' : ''}`,
        onClick: () => quizCtrl.toggleFavorite(),
      },
      icon('star', { size: 19, filled: Boolean(st.isFavorite) }),
      '收藏',
    ),
    h(
      'button',
      {
        type: 'button',
        className: `mobile-bar-btn${state.quiz.noteOpen || st.note ? ' is-active' : ''}`,
        onClick: () => quizCtrl.toggleNoteDrawer(),
      },
      icon('note', { size: 19 }),
      '笔记',
    ),
    h(
      'button',
      {
        type: 'button',
        className: `mobile-bar-btn${st.isMastered ? ' is-active' : ''}`,
        onClick: () => quizCtrl.toggleMastered(),
      },
      icon('scissors', { size: 19 }),
      st.isMastered ? '恢复' : '斩题',
    ),
    h(
      'button',
      {
        type: 'button',
        className: 'mobile-bar-btn',
        disabled: idx >= total - 1,
        onClick: () => quizCtrl.next(),
      },
      icon('next', { size: 19 }),
      '下题',
    ),
  );
}

function renderSheetPanelsOnly() {
  const workspace = document.getElementById('quiz-workspace');
  if (!workspace) return;

  workspace.classList.toggle('is-sheet-collapsed', !state.quiz.sheetOpenDesktop);
  const toggleBtn = document.querySelector('[data-action="toggle-sheet"]');
  if (toggleBtn) toggleBtn.classList.toggle('is-active', Boolean(state.quiz.sheetOpenDesktop));
  let rail = document.getElementById('sheet-rail');
  if (state.quiz.sheetOpenDesktop) {
    if (!rail) {
      rail = h('aside', { id: 'sheet-rail', className: 'sheet-rail', 'aria-label': '答题卡' });
      workspace.appendChild(rail);
    }
    renderAnswerSheet(rail, {
      questions: state.quiz.questions,
      currentIndex: state.quiz.currentIndex,
      filter: state.quiz.sheetFilter,
      isDrawer: false,
      onSelectIndex: (index) => quizCtrl.goToIndex(index),
      onFilterChange: (filterId) => {
        state.quiz.sheetFilter = filterId;
        renderSheetPanelsOnly();
      },
      onClose: () => {
        state.quiz.sheetOpenDesktop = false;
        renderSheetPanelsOnly();
      },
    });
  } else if (rail) {
    rail.remove();
  }

  renderOverlays();
}

function toggleSheet() {
  if (window.innerWidth >= 960) {
    state.quiz.sheetOpenDesktop = !state.quiz.sheetOpenDesktop;
  } else {
    state.quiz.sheetOpenMobile = !state.quiz.sheetOpenMobile;
  }
  renderSheetPanelsOnly();
}

function renderOverlays() {
  clearChildren(overlayRoot);

  // Mobile sheet drawer
  if (state.view === 'quiz' && state.quiz.sheetOpenMobile) {
    const panel = h('div', { className: 'drawer-panel', role: 'dialog', 'aria-modal': 'true', 'aria-label': '答题卡' });
    renderAnswerSheet(panel, {
      questions: state.quiz.questions,
      currentIndex: state.quiz.currentIndex,
      filter: state.quiz.sheetFilter,
      isDrawer: true,
      onSelectIndex: (index) => quizCtrl.goToIndex(index),
      onFilterChange: (filterId) => {
        state.quiz.sheetFilter = filterId;
        renderSheetPanelsOnly();
      },
      onClose: () => {
        state.quiz.sheetOpenMobile = false;
        renderOverlays();
      },
    });
    overlayRoot.appendChild(
      h(
        'div',
        {
          className: 'drawer-backdrop',
          onClick: (e) => {
            if (e.target === e.currentTarget) {
              state.quiz.sheetOpenMobile = false;
              renderOverlays();
            }
          },
        },
        panel,
      ),
    );
  }

  // Shortcuts cheat sheet modal
  if (state.shortcutsOpen) {
    overlayRoot.appendChild(
      h(
        'div',
        {
          className: 'modal-backdrop',
          onClick: (e) => {
            if (e.target === e.currentTarget) {
              state.shortcutsOpen = false;
              renderOverlays();
            }
          },
        },
        h(
          'div',
          { className: 'modal-card', role: 'dialog', 'aria-modal': 'true', 'aria-label': '键盘快捷键' },
          h(
            'div',
            { className: 'modal-head' },
            h('h2', { className: 'modal-title' }, '键盘快捷键'),
            h(
              'button',
              {
                type: 'button',
                className: 'icon-btn icon-btn--sm',
                'aria-label': '关闭快捷键说明',
                onClick: () => {
                  state.shortcutsOpen = false;
                  renderOverlays();
                },
              },
              icon('close', { size: 18 }),
            ),
          ),
          h(
            'div',
            { className: 'shortcut-grid' },
            ...SHORTCUT_GROUPS.map((group) =>
              h(
                'section',
                null,
                h('div', { className: 'shortcut-group-title' }, group.title),
                ...group.items.map((item) =>
                  h(
                    'div',
                    { className: 'shortcut-row' },
                    h(
                      'span',
                      { className: 'shortcut-keys' },
                      ...item.keys.map((k) => h('kbd', null, k)),
                    ),
                    h('span', { className: 'shortcut-desc' }, item.desc),
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }

  // Image lightbox
  if (state.lightboxImage && state.lightboxImage.url) {
    overlayRoot.appendChild(
      h(
        'div',
        {
          className: 'lightbox-backdrop',
          role: 'dialog',
          'aria-modal': 'true',
          'aria-label': '题图预览',
          onClick: (e) => {
            if (e.target === e.currentTarget) {
              state.lightboxImage = null;
              renderOverlays();
            }
          },
        },
        h(
          'button',
          {
            type: 'button',
            className: 'lightbox-close',
            'aria-label': '关闭图片预览',
            onClick: () => {
              state.lightboxImage = null;
              renderOverlays();
            },
          },
          icon('close', { size: 22 }),
        ),
        h('img', {
          src: state.lightboxImage.url,
          alt: '题目配图放大预览',
          className: 'lightbox-img',
        }),
      ),
    );
  }
}

function render() {
  clearChildren(appRoot);
  if (state.view === 'boot') {
    renderBoot();
  } else if (state.view === 'pair') {
    renderPair();
  } else if (state.view === 'workbench') {
    renderWorkbench();
  } else if (state.view === 'quiz') {
    renderQuiz();
  }
  renderDisconnectBannerOnly();
  renderOverlays();
}

// Keyboard shortcuts
attachShortcuts(() => ({
  isQuizActive: state.view === 'quiz',
  isJudgeQuestion: quizCtrl.currentQuestion()?.type === 'JUDGE',
  hasOverlay: Boolean(state.shortcutsOpen || state.lightboxImage || state.quiz.sheetOpenMobile),
  onEscape: () => {
    if (state.lightboxImage) {
      state.lightboxImage = null;
      renderOverlays();
      return true;
    }
    if (state.shortcutsOpen) {
      state.shortcutsOpen = false;
      renderOverlays();
      return true;
    }
    if (state.quiz.sheetOpenMobile) {
      state.quiz.sheetOpenMobile = false;
      renderOverlays();
      return true;
    }
    if (state.view === 'quiz' && state.quiz.noteOpen) {
      state.quiz.noteOpen = false;
      renderQuizContentOnly();
      return true;
    }
    return false;
  },
  onToggleHelp: () => {
    state.shortcutsOpen = !state.shortcutsOpen;
    renderOverlays();
  },
  onForceSubmit: () => quizCtrl.handleForceSubmit(),
  onSelectOption: (idx) => quizCtrl.handleOptionClick(idx),
  onToggleEliminate: (idx) => quizCtrl.toggleEliminateIndex(idx),
  onJudgeShortcut: (val) => quizCtrl.handleJudgeShortcut(val),
  onPrimaryEnter: () => quizCtrl.handlePrimaryEnter(),
  onPrev: () => quizCtrl.prev(),
  onNext: () => quizCtrl.next(),
  onSpace: () => quizCtrl.handleSpaceShortcut(),
  onFavorite: () => quizCtrl.toggleFavorite(),
  onNote: () => quizCtrl.toggleNoteDrawer(),
  onMaster: () => quizCtrl.toggleMastered(),
  onToggleSheet: () => toggleSheet(),
}));

// Flush pending sequence sync when hiding/leaving page
window.addEventListener('pagehide', () => quizCtrl.flushSequenceSync());
document.addEventListener('visibilitychange', () => {
  if (document.visibilityState === 'hidden') {
    quizCtrl.flushSequenceSync();
  } else if (state.view !== 'boot') {
    checkHeartbeat(true);
  }
});

// Bootstrap
async function bootstrap() {
  render();
  startHeartbeat();
  try {
    const status = await api.getAuthStatus();
    if (status?.appVersion) state.appVersion = status.appVersion;
    if (status?.authenticated) {
      if (status.preferences) applyServerPreferences(status.preferences);
      state.view = 'workbench';
      render();
      await loadWorkbench();
    } else {
      state.view = 'pair';
      render();
    }
  } catch (err) {
    state.connected = false;
    state.view = 'pair';
    state.pairError = err.message || '无法连接手机服务';
    render();
  }
}

bootstrap();
