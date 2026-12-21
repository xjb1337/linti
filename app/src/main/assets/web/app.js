/**
 * Linti LAN Web V2 entry point & coordinator.
 *
 * Responsibilities:
 * - Auth bootstrap & theme/font initialization (localStorage only; first run inherits eyeCarePaperMode)
 * - Pairing screen (6-slot PIN input + 429 lockout countdown)
 * - Hash routing (#/study, #/bank, #/wrong, #/collections, #/quiz)
 * - F5 refresh recovery for #/quiz using sessionStorage quizSnapshot + POST /api/practice/session
 * - Parallel mounting of quiz.js main area & persistent companion.js panel (AI chat & note textarea
 *   are NEVER destroyed on option clicks, submissions, or mode switches)
 * - Gentle connection status dot + top-right translucent retry pill + recovery toast
 * - Global toast queue, shortcuts help modal, and image Lightbox
 */

import { createApiClient } from './api.js';
import {
  state,
  saveTheme,
  saveFontSize,
  toggleSidebarCollapsed,
  saveCompanionCollapsed,
  THEMES,
  THEME_LABELS,
  FONT_SIZES,
  FONT_LABELS,
  parseHashRoute,
  navigateToRoute,
  saveQuizSnapshot,
  loadQuizSnapshot,
  clearQuizSnapshot,
  h,
  icon,
  clearChildren,
} from './state.js';
import {
  renderSidebar,
  renderSidebarExpandButton,
  renderMobileShellHeader,
  renderMobileBottomNav,
  openBankPickerModal,
  renderConnectionPill,
} from './layout.js';
import { renderWorkbench } from './workbench.js';
import {
  renderBankBrowse,
  renderWrongBook,
  renderCollections,
  resetLibraryCache,
} from './library.js';
import { renderQuizMain, cleanupQuiz, getQuizActions } from './quiz.js';
import { createCompanionController } from './companion.js';
import { bindShortcuts, SHORTCUT_GROUPS } from './shortcuts.js';

const HEARTBEAT_INTERVAL_MS = 30_000;
const MOBILE_BREAKPOINT_PX = 960;

const appRoot = document.getElementById('app');
const connPillRoot = document.getElementById('conn-pill-root');
const overlayRoot = document.getElementById('overlay-root');
const toastRoot = document.getElementById('toast-root');

// Apply stored theme and font size immediately on boot.
document.documentElement.setAttribute('data-theme', state.theme);
document.documentElement.setAttribute('data-font', state.fontSize);

let lockTimer = null;
let heartbeatTimer = null;
let toastSeq = 0;
let suppressNextHashChange = false;

// Persistent quiz workspace DOM & companion controller (live for the whole #/quiz session).
let quizShellEl = null;
let quizMainHostEl = null;
let companionHostEl = null;
let companionCtrl = null;
let activeQuizHandlers = null; // Optional imperative hooks registered by quiz.js

function isMobileViewport() {
  return typeof window !== 'undefined' && window.innerWidth < MOBILE_BREAKPOINT_PX;
}

function toast(message, tone = 'info') {
  if (!toastRoot || !message) return;
  const id = ++toastSeq;
  const el = h(
    'div',
    {
      className: `toast${tone === 'error' ? ' is-error' : tone === 'success' ? ' is-success' : ''}`,
      dataset: { id: String(id) },
    },
    String(message),
  );
  toastRoot.appendChild(el);
  window.setTimeout(() => {
    if (el.parentNode) el.parentNode.removeChild(el);
  }, 2600);
}

function setTheme(theme) {
  if (!THEMES.includes(theme)) return;
  state.theme = theme;
  state.themeInitialized = true;
  saveTheme(theme);
  updateThemeControlsState();
  if (state.view === 'app' && state.route !== 'quiz') {
    refreshShellChrome();
  }
}

function setFontSize(fontSize) {
  if (!FONT_SIZES.includes(fontSize)) return;
  state.fontSize = fontSize;
  saveFontSize(fontSize);
  toast(`字号：${FONT_LABELS[fontSize]}`, 'info');
  if (state.view === 'app' && state.route !== 'quiz') {
    refreshShellChrome();
  }
}

function updateThemeControlsState() {
  document.querySelectorAll('[data-theme-pick]').forEach((btn) => {
    const active = btn.getAttribute('data-theme-pick') === state.theme;
    btn.classList.toggle('is-active', active);
    btn.setAttribute('aria-pressed', String(active));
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

  if (!state.themeInitialized) {
    state.theme = state.preferences.eyeCarePaperMode ? 'paper' : 'light';
    state.themeInitialized = true;
    saveTheme(state.theme);
  }
}

/* ── Connection & API Client ─────────────────────────────────── */

function renderConnPillSlot() {
  if (!connPillRoot) return;
  clearChildren(connPillRoot);
  connPillRoot.appendChild(
    renderConnectionPill(state.connectionStatus, () => handleManualRetry()),
  );
}

const api = createApiClient({
  onUnauthorized: () => {
    if (state.view !== 'pair') {
      teardownQuizSession();
      state.view = 'pair';
      state.pairPin = '';
      state.pairError = '会话已失效，请重新输入配对码';
      state.shortcutsOpen = false;
      state.lightboxImage = null;
      render();
    }
  },
  onConnectionChange: (status, info = {}) => {
    const prev = state.connectionStatus;
    state.connectionStatus = status;
    state.connected = status === 'connected';
    renderConnPillSlot();
    if (prev !== status && state.view === 'app' && state.route !== 'quiz') {
      refreshShellChrome();
    }
    if (status === 'connected' && info.restored) {
      toast('手机连接已恢复', 'success');
    }
  },
});

async function handleManualRetry() {
  try {
    const res = await api.retryNow();
    if (res && typeof res.appVersion === 'string') state.appVersion = res.appVersion;
    if (res && !res.authenticated && state.view !== 'pair' && state.view !== 'boot') {
      teardownQuizSession();
      state.view = 'pair';
      state.pairError = '连接会话已重置，请重新配对';
      render();
      return;
    }
    toast('已恢复连接', 'success');
    if (state.view === 'app' && state.route === 'study' && state.banks.length === 0) {
      await loadWorkbenchData();
      renderRouteContent();
    }
  } catch {
    toast('仍无法连接手机，请确认同一局域网', 'error');
  }
}

async function checkHeartbeat() {
  try {
    const res = await api.getAuthStatus({ silentConnection: false });
    if (res && typeof res.appVersion === 'string') state.appVersion = res.appVersion;
    if (res && !res.authenticated && state.view !== 'pair' && state.view !== 'boot') {
      teardownQuizSession();
      state.view = 'pair';
      state.pairError = '连接会话已重置，请重新配对';
      render();
    }
  } catch {
    // api.js tracks consecutive failures and drives backoff reconnect automatically.
  }
}

function startHeartbeat() {
  if (heartbeatTimer !== null) return;
  heartbeatTimer = window.setInterval(() => {
    if (document.visibilityState === 'hidden') return;
    checkHeartbeat();
  }, HEARTBEAT_INTERVAL_MS);
}

/* ── Pair Lockout ────────────────────────────────────────────── */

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
      if (countdownEl) countdownEl.textContent = `尝试次数过多，请 ${left} 秒后再试`;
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
  if (state.pairSubmitting || state.pairLockUntil > Date.now()) return;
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
    state.view = 'app';
    state.route = 'study';
    navigateToRouteSilently('study', true);
    render();
    await loadWorkbenchData();
    if (state.view === 'app' && state.route === 'study') renderRouteContent();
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
  teardownQuizSession();
  clearQuizSnapshot();
  resetLibraryCache();
  try {
    await api.logout();
  } catch {
    // Drop to pair view even if network request fails.
  }
  state.banks = [];
  state.bankMeta = null;
  state.activeBankId = null;
  state.summary = {
    todayAnswered: 0,
    dailyGoal: 30,
    streakDays: 0,
    totalAnswered: 0,
    accuracy: null,
    pendingWrong: 0,
  };
  state.quiz.questions = [];
  state.view = 'pair';
  state.route = 'study';
  state.pairPin = '';
  state.pairError = '';
  navigateToRouteSilently('study', true);
  render();
}

/* ── Data Loading ────────────────────────────────────────────── */

async function refreshSummary() {
  try {
    const res = await api.getSummary();
    if (res && typeof res === 'object') {
      state.summary = {
        todayAnswered: Number(res.todayAnswered ?? 0),
        dailyGoal: Number(res.dailyGoal ?? 0),
        streakDays: Number(res.streakDays ?? 0),
        totalAnswered: Number(res.totalAnswered ?? 0),
        accuracy: typeof res.accuracy === 'number' ? res.accuracy : null,
        pendingWrong: Number(res.pendingWrong ?? 0),
      };
      if (state.view === 'app') {
        refreshShellChrome();
      }
    }
  } catch {
    // Non-fatal background summary refresh.
  }
}

async function loadBankMeta(bankId, shouldRender = true) {
  if (bankId === null || bankId === undefined) {
    state.bankMeta = null;
    return;
  }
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
  if (shouldRender && state.view === 'app' && state.route !== 'quiz') {
    refreshShellChrome();
    renderRouteContent();
  }
}

async function loadWorkbenchData(keepBankId = null) {
  state.workbenchLoading = true;
  state.workbenchError = '';
  if (state.view === 'app' && state.route === 'study') renderRouteContent();

  try {
    const [banksRes, summaryRes] = await Promise.all([
      api.getBanks(),
      api.getSummary().catch(() => null),
    ]);

    state.banks = Array.isArray(banksRes?.banks) ? banksRes.banks : [];
    const preferredId = keepBankId ?? state.activeBankId ?? banksRes?.activeBankId ?? state.banks[0]?.id ?? null;
    const exists = state.banks.some((b) => String(b.id) === String(preferredId));
    state.activeBankId = exists ? preferredId : (state.banks[0]?.id ?? null);

    if (summaryRes && typeof summaryRes === 'object') {
      state.summary = {
        todayAnswered: Number(summaryRes.todayAnswered ?? 0),
        dailyGoal: Number(summaryRes.dailyGoal ?? 0),
        streakDays: Number(summaryRes.streakDays ?? 0),
        totalAnswered: Number(summaryRes.totalAnswered ?? 0),
        accuracy: typeof summaryRes.accuracy === 'number' ? summaryRes.accuracy : null,
        pendingWrong: Number(summaryRes.pendingWrong ?? 0),
      };
    }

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
    if (state.view === 'app') {
      refreshShellChrome();
      if (state.route !== 'quiz') {
        renderRouteContent();
      }
    }
  }
}

/* ── Quiz Snapshot & Session Helpers ─────────────────────────── */

function hydrateMapOfSets(obj) {
  const map = new Map();
  if (obj && typeof obj === 'object') {
    for (const [k, v] of Object.entries(obj)) {
      if (Array.isArray(v) && v.length > 0) {
        map.set(Number(k) || k, new Set(v));
      }
    }
  }
  return map;
}

function hydrateMapOfValues(obj) {
  const map = new Map();
  if (obj && typeof obj === 'object') {
    for (const [k, v] of Object.entries(obj)) {
      if (v !== undefined && v !== null && v !== '') {
        map.set(Number(k) || k, v);
      }
    }
  }
  return map;
}

function persistQuizSnapshot() {
  if (!Array.isArray(state.quiz.questions) || state.quiz.questions.length === 0) return;
  saveQuizSnapshot(state.quiz);
}

function getCurrentQuestion() {
  const act = activeQuizHandlers || (typeof getQuizActions === 'function' ? getQuizActions() : null);
  if (act && typeof act.getCurrentQuestion === 'function') {
    const q = act.getCurrentQuestion();
    if (q) return q;
  }
  const qs = state.quiz.questions;
  if (!Array.isArray(qs) || qs.length === 0) return null;
  const idx = Math.max(0, Math.min(qs.length - 1, Number(state.quiz.currentIndex) || 0));
  return qs[idx] || null;
}

function teardownQuizSession() {
  try {
    const act = activeQuizHandlers || (typeof getQuizActions === 'function' ? getQuizActions() : null);
    if (act) {
      if (typeof act.flushSequenceSync === 'function') act.flushSequenceSync();
      if (typeof act.cancelAutoAdvance === 'function') act.cancelAutoAdvance(false);
    }
    cleanupQuiz();
  } catch {
    // ignore cleanup error
  }
  if (companionCtrl && typeof companionCtrl.destroy === 'function') {
    try {
      companionCtrl.destroy();
    } catch {
      // ignore destroy error
    }
  }
  companionCtrl = null;
  quizShellEl = null;
  quizMainHostEl = null;
  companionHostEl = null;
  activeQuizHandlers = null;
}

function isCompanionOpen() {
  return isMobileViewport()
    ? Boolean(state.quiz.companionOpenMobile)
    : Boolean(state.quiz.companionOpenDesktop);
}

function syncQuizViewportLock() {
  const locked = state.view === 'app' && state.route === 'quiz' && !isMobileViewport();
  document.documentElement.classList.toggle('is-quiz-viewport-locked', locked);
  document.body.classList.toggle('is-quiz-viewport-locked', locked);
  if (appRoot) appRoot.classList.toggle('is-quiz-viewport-locked', locked);
}

function syncSidebarCollapseUi() {
  const collapsed = Boolean(state.sidebarCollapsed) && !isMobileViewport();
  const frame = appRoot?.querySelector('.app-frame');
  if (frame) frame.classList.toggle('is-sidebar-collapsed', collapsed);

  if (state.view === 'app' && state.route === 'quiz' && quizMainHostEl) {
    const existingFloat = appRoot?.querySelector('.sidebar-expand-btn.is-page-floating');
    if (existingFloat) existingFloat.remove();
    const topLeft = quizMainHostEl.querySelector('.quiz-topbar-left');
    if (topLeft) {
      const existingInBar = topLeft.querySelector('.sidebar-expand-btn');
      if (collapsed && !existingInBar) {
        topLeft.prepend(renderSidebarExpandButton({ onExpand: () => handleToggleSidebar() }));
      } else if (!collapsed && existingInBar) {
        existingInBar.remove();
      }
    }
  } else if (state.view === 'app') {
    const appMain = appRoot?.querySelector('.app-main');
    if (appMain) {
      const existingFloat = appMain.querySelector('.sidebar-expand-btn.is-page-floating');
      if (collapsed && !existingFloat) {
        appMain.prepend(renderSidebarExpandButton({
          className: 'is-page-floating',
          onExpand: () => handleToggleSidebar(),
        }));
      } else if (!collapsed && existingFloat) {
        existingFloat.remove();
      }
    }
  }
}

function handleToggleSidebar() {
  if (isMobileViewport()) return;
  toggleSidebarCollapsed();
  syncSidebarCollapseUi();
}

function renderQuizIntoHost() {
  if (!quizMainHostEl) return null;
  activeQuizHandlers = renderQuizMain(quizMainHostEl, getQuizContext());
  syncSidebarCollapseUi();
  return activeQuizHandlers;
}

function openCompanionToTab(tab, shouldFocusNote = false) {
  state.quiz.activePanelTab = tab;
  if (isMobileViewport()) {
    state.quiz.companionOpenMobile = true;
  } else {
    state.quiz.companionOpenDesktop = true;
    state.companionCollapsed = false;
    saveCompanionCollapsed(false);
  }
  if (companionCtrl) {
    companionCtrl.setOpen(true);
    companionCtrl.setTab(tab);
    if (shouldFocusNote && typeof companionCtrl.focusNote === 'function') {
      companionCtrl.focusNote();
    }
  }
  syncCompanionLayoutClasses();
  persistQuizSnapshot();
}

function toggleCompanionOpen() {
  if (isMobileViewport()) {
    state.quiz.companionOpenMobile = !state.quiz.companionOpenMobile;
    if (companionCtrl) companionCtrl.setOpen(state.quiz.companionOpenMobile);
  } else {
    state.quiz.companionOpenDesktop = !state.quiz.companionOpenDesktop;
    state.quiz.sheetOpenDesktop = state.quiz.companionOpenDesktop;
    state.companionCollapsed = !state.quiz.companionOpenDesktop;
    saveCompanionCollapsed(state.companionCollapsed);
    if (companionCtrl) companionCtrl.setOpen(state.quiz.companionOpenDesktop);
  }
  syncCompanionLayoutClasses();
  if (state.view === 'app' && state.route === 'quiz' && quizMainHostEl) {
    renderQuizIntoHost();
  }
}

function getQuizContext() {
  return {
    state,
    api,
    toast,
    hideTopbar: false,
    isCompanionOpen: isCompanionOpen(),
    onBack: () => {
      navigateTo('study');
      loadWorkbenchData(state.activeBankId);
    },
    onRender: () => {
      if (state.view === 'app' && state.route === 'quiz' && quizMainHostEl) {
        renderQuizIntoHost();
      }
      persistQuizSnapshot();
    },
    onSyncCompanion: () => {
      if (companionCtrl) {
        companionCtrl.update(buildCompanionOptions());
      }
    },
    onOpenAi: () => openCompanionToTab('ai', false),
    onFocusNote: () => openCompanionToTab('note', true),
    onOpenSheet: () => openCompanionToTab('sheet', false),
    onToggleCompanion: () => toggleCompanionOpen(),
    onToggleHelp: () => {
      state.shortcutsOpen = !state.shortcutsOpen;
      renderOverlays();
    },
    onOpenLightbox: (img) => {
      state.lightboxImage = img;
      renderOverlays();
    },
  };
}

function buildCompanionOptions() {
  return {
    questions: state.quiz.questions,
    currentIndex: state.quiz.currentIndex,
    filter: state.quiz.sheetFilter || 'all',
    activeTab: state.quiz.activePanelTab || 'sheet',
    open: isCompanionOpen(),
    question: getCurrentQuestion(),
  };
}

function syncCompanionLayoutClasses() {
  if (!quizShellEl) return;
  const mobile = isMobileViewport();
  const collapsed = !mobile && !state.quiz.companionOpenDesktop;
  quizShellEl.classList.toggle('is-companion-collapsed', collapsed);
}

function mountQuizWorkspace() {
  clearChildren(appRoot);

  const props = buildShellProps();
  quizMainHostEl = h('div', { className: 'quiz-main-col' });
  companionHostEl = h('div', { className: 'companion-host' });
  quizShellEl = h(
    'div',
    { className: 'quiz-shell-grid' },
    quizMainHostEl,
    companionHostEl,
  );
  syncCompanionLayoutClasses();

  const quizCanvas = h('main', { id: 'main-canvas', className: 'app-canvas is-quiz' }, quizShellEl);
  const appMain = h(
    'div',
    { className: 'app-main' },
    renderMobileShellHeader(props),
    quizCanvas,
  );
  const shell = h(
    'div',
    { className: `app-frame is-quiz-view${state.sidebarCollapsed && !isMobileViewport() ? ' is-sidebar-collapsed' : ''}` },
    renderSidebar(props),
    appMain,
  );
  appRoot.appendChild(shell);
  syncQuizViewportLock();

  // Mount persistent companion panel ONCE for the entire quiz session.
  companionCtrl = createCompanionController({
    state,
    api,
    toast,
    onSelectIndex: (idx) => {
      if (idx < 0 || idx >= state.quiz.questions.length) return;
      const act = activeQuizHandlers || (typeof getQuizActions === 'function' ? getQuizActions() : null);
      if (act && typeof act.goToIndex === 'function') {
        act.goToIndex(idx);
      } else {
        state.quiz.currentIndex = idx;
        if (quizMainHostEl) renderQuizIntoHost();
        if (companionCtrl) companionCtrl.update(buildCompanionOptions());
        persistQuizSnapshot();
      }
      if (isMobileViewport() && state.quiz.companionOpenMobile) {
        state.quiz.companionOpenMobile = false;
        if (companionCtrl) companionCtrl.setOpen(false);
        syncCompanionLayoutClasses();
      }
      window.scrollTo({ top: 0, behavior: 'auto' });
    },
    onFilterChange: (filterId) => {
      state.quiz.sheetFilter = filterId;
      if (companionCtrl) companionCtrl.update(buildCompanionOptions());
    },
    onTabChange: (tab) => {
      state.quiz.activePanelTab = tab;
      persistQuizSnapshot();
    },
    onOpenChange: (open, desktop) => {
      if (desktop) {
        state.quiz.companionOpenDesktop = Boolean(open);
        state.quiz.sheetOpenDesktop = Boolean(open);
        state.companionCollapsed = !open;
        saveCompanionCollapsed(!open);
      } else {
        state.quiz.companionOpenMobile = Boolean(open);
      }
      syncCompanionLayoutClasses();
      if (state.view === 'app' && state.route === 'quiz' && quizMainHostEl) {
        renderQuizIntoHost();
      }
    },
    onNoteSaved: (questionId, content) => {
      const target = state.quiz.questions.find((q) => String(q.id) === String(questionId));
      if (target) {
        target.note = content;
        if (target.state) target.state.note = content;
      }
      if (quizMainHostEl && state.route === 'quiz') {
        renderQuizIntoHost();
      }
      persistQuizSnapshot();
    },
    onAiCached: (questionId, hasExplanation) => {
      const target = state.quiz.questions.find((q) => String(q.id) === String(questionId));
      if (target) {
        target.hasAiExplanation = Boolean(hasExplanation);
      }
      if (quizMainHostEl && state.route === 'quiz') {
        renderQuizIntoHost();
      }
    },
  });

  if (companionCtrl && typeof companionCtrl.mount === 'function') {
    companionCtrl.mount(companionHostEl);
    companionCtrl.setTab(state.quiz.activePanelTab || 'sheet');
    companionCtrl.update(buildCompanionOptions());
  }

  // Render quiz main column independently.
  renderQuizIntoHost();
}

async function startPractice(modeOverride = null) {
  const mode = modeOverride || state.selectedMode || 'SEQUENCE';
  const bankId = state.activeBankId;
  if (bankId === null || bankId === undefined) {
    toast('请先选择题库', 'info');
    return;
  }

  const params = {
    mode,
    bankId,
    skipMastered: Boolean(state.config.skipMastered),
    shuffleOptions: Boolean(state.config.shuffleOptions),
  };

  if (mode === 'CHAPTER') {
    if (state.config.chapterId === null) {
      toast('请先选择一个章节', 'info');
      return;
    }
    params.chapterId = state.config.chapterId;
  } else if (mode === 'TOPIC') {
    if (Array.isArray(state.config.types) && state.config.types.length > 0) {
      params.types = state.config.types;
    }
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
    const activeBank = state.banks.find((b) => String(b.id) === String(bankId));
    const startIdx = mode === 'SEQUENCE'
      ? Math.max(0, Math.min(questions.length - 1, Number(res.startIndex) || 0))
      : 0;

    enterQuizSession({
      bankId: res.bankId ?? bankId,
      bankName: activeBank?.name || '',
      mode: res.mode || mode,
      roundStartedAt: Number(res.roundStartedAt) || Date.now(),
      questions,
      currentIndex: startIdx,
      practiceMode: 'answer',
      blindRecite: false,
      activePanelTab: 'sheet',
    });
  } catch (err) {
    if (err.status !== 401) {
      toast(err.message || '加载题目失败', 'error');
    }
  }
}

async function startCustomSession({
  bankId,
  mode = 'TOPIC',
  questionIds = [],
  startIndex = 0,
  practiceMode = 'answer',
  shuffleOptions = false,
}) {
  if (!Array.isArray(questionIds) || questionIds.length === 0) {
    toast('暂无可练习的题目', 'info');
    return;
  }
  try {
    toast('正在准备刷题会话…', 'info');
    const payload = {
      mode,
      questionIds,
      shuffleOptions: Boolean(shuffleOptions),
    };
    if (bankId !== null && bankId !== undefined && bankId !== '') {
      payload.bankId = bankId;
    }
    const res = await api.createPracticeSession(payload);
    const questions = Array.isArray(res?.questions) ? res.questions : [];
    if (questions.length === 0) {
      toast('未加载到题目，请刷新列表重试', 'info');
      return;
    }
    const matchedBank = state.banks.find((b) => String(b.id) === String(res?.bankId ?? bankId));
    const clampedIdx = Math.max(0, Math.min(questions.length - 1, Number(startIndex) || 0));

    enterQuizSession({
      bankId: res?.bankId ?? bankId ?? null,
      bankName: matchedBank?.name || '',
      mode: res?.mode || mode,
      roundStartedAt: Number(res?.roundStartedAt) || Date.now(),
      questions,
      currentIndex: clampedIdx,
      practiceMode: practiceMode === 'recite' ? 'recite' : 'answer',
      blindRecite: false,
      activePanelTab: 'sheet',
    });
  } catch (err) {
    if (err.status !== 401) {
      toast(err.message || '创建刷题会话失败', 'error');
    }
  }
}

function enterQuizSession(opts) {
  teardownQuizSession();
  state.quiz = {
    ...state.quiz,
    bankId: opts.bankId ?? null,
    bankName: opts.bankName || '',
    mode: opts.mode || 'SEQUENCE',
    roundStartedAt: opts.roundStartedAt || Date.now(),
    questions: opts.questions,
    currentIndex: Math.max(0, Math.min(opts.questions.length - 1, Number(opts.currentIndex) || 0)),
    practiceMode: opts.practiceMode === 'recite' ? 'recite' : 'answer',
    blindRecite: Boolean(opts.blindRecite),
    activePanelTab: opts.activePanelTab || 'sheet',
    sheetFilter: 'all',
    sheetOpenDesktop: !state.companionCollapsed,
    companionOpenDesktop: !state.companionCollapsed,
    companionOpenMobile: false,
    noteOpen: false,
    noteSaving: false,
    submittingId: null,
    eliminatedByQuestion: opts.eliminatedByQuestion || new Map(),
    multiDraftByQuestion: opts.multiDraftByQuestion || new Map(),
    fillDraftByQuestion: opts.fillDraftByQuestion || new Map(),
    essayDraftByQuestion: opts.essayDraftByQuestion || new Map(),
    essayRevealedByQuestion: opts.essayRevealedByQuestion || new Set(),
    groupCollapsedById: opts.groupCollapsedById || new Set(),
  };
  persistQuizSnapshot();
  state.view = 'app';
  state.route = 'quiz';
  navigateToRouteSilently('quiz', false);
  render();
  window.scrollTo({ top: 0, behavior: 'auto' });
}

async function restoreQuizSessionFromSnapshot() {
  const snap = loadQuizSnapshot();
  if (!snap || !Array.isArray(snap.questionIds) || snap.questionIds.length === 0) {
    return false;
  }
  try {
    const payload = {
      mode: snap.mode || 'SEQUENCE',
      questionIds: snap.questionIds,
      shuffleOptions: false,
    };
    if (snap.bankId !== null && snap.bankId !== undefined && snap.bankId !== '') {
      payload.bankId = snap.bankId;
    }
    const res = await api.createPracticeSession(payload);
    const questions = Array.isArray(res?.questions) ? res.questions : [];
    if (questions.length === 0) return false;

    const clampedIdx = Math.max(0, Math.min(questions.length - 1, Number(snap.currentIndex) || 0));
    enterQuizSession({
      bankId: res?.bankId ?? snap.bankId ?? null,
      bankName: snap.bankName || '',
      mode: res?.mode || snap.mode || 'SEQUENCE',
      roundStartedAt: Number(snap.roundStartedAt || res?.roundStartedAt) || Date.now(),
      questions,
      currentIndex: clampedIdx,
      practiceMode: snap.practiceMode === 'recite' ? 'recite' : 'answer',
      blindRecite: Boolean(snap.blindRecite),
      activePanelTab: ['sheet', 'ai', 'note'].includes(snap.activePanelTab) ? snap.activePanelTab : 'sheet',
      eliminatedByQuestion: hydrateMapOfSets(snap.eliminated),
      multiDraftByQuestion: hydrateMapOfSets(snap.multiDraft),
      fillDraftByQuestion: hydrateMapOfValues(snap.fillDraft),
      essayDraftByQuestion: hydrateMapOfValues(snap.essayDraft),
      essayRevealedByQuestion: new Set(Array.isArray(snap.essayRevealed) ? snap.essayRevealed : []),
      groupCollapsedById: new Set(Array.isArray(snap.groupCollapsed) ? snap.groupCollapsed : []),
    });
    return true;
  } catch {
    return false;
  }
}

/* ── Hash Routing & Shell ────────────────────────────────────── */

function navigateToRouteSilently(route, replace = false) {
  suppressNextHashChange = true;
  navigateToRoute(route, replace);
  window.setTimeout(() => {
    suppressNextHashChange = false;
  }, 0);
}

function navigateTo(route) {
  const safe = ['study', 'bank', 'wrong', 'collections', 'quiz'].includes(route) ? route : 'study';
  if (safe === 'quiz' && (!Array.isArray(state.quiz.questions) || state.quiz.questions.length === 0)) {
    restoreQuizSessionFromSnapshot().then((ok) => {
      if (!ok) navigateTo('study');
    });
    return;
  }
  if (state.route === 'quiz' && safe !== 'quiz') {
    teardownQuizSession();
  }
  state.route = safe;
  state.shortcutsOpen = false;
  state.lightboxImage = null;
  navigateToRouteSilently(safe, false);
  render();
  window.scrollTo({ top: 0, behavior: 'auto' });
  if (safe === 'study') {
    refreshSummary();
  }
}

function openBankPicker() {
  openBankPickerModal(state.banks, state.activeBankId, async (nextBankId) => {
    if (String(nextBankId) === String(state.activeBankId)) return;
    state.activeBankId = nextBankId;
    state.selectedMode = null;
    await loadBankMeta(nextBankId, true);
    refreshSummary();
  });
}

function buildShellProps() {
  const activeBank = state.banks.find((b) => String(b.id) === String(state.activeBankId));
  return {
    route: state.route,
    banks: state.banks,
    activeBankId: state.activeBankId,
    activeBankName: activeBank?.name || '',
    pendingWrong: Number(state.summary?.pendingWrong ?? activeBank?.wrongCount ?? 0),
    connectionStatus: state.connectionStatus,
    theme: state.theme,
    fontSize: state.fontSize,
    onNavigate: navigateTo,
    onOpenBankPicker: openBankPicker,
    onThemeChange: setTheme,
    onFontChange: setFontSize,
    onOpenShortcuts: () => {
      state.shortcutsOpen = true;
      renderOverlays();
    },
    onLogout: logout,
    onRetryConnection: handleManualRetry,
    sidebarCollapsed: Boolean(state.sidebarCollapsed),
    onToggleSidebar: handleToggleSidebar,
  };
}

function refreshShellChrome() {
  const shell = appRoot.querySelector('.app-frame');
  if (!shell) return;
  const props = buildShellProps();
  const oldSidebar = shell.querySelector('.app-sidebar');
  if (oldSidebar) oldSidebar.replaceWith(renderSidebar(props));
  const oldHeader = shell.querySelector('.mobile-shell-header');
  if (oldHeader) oldHeader.replaceWith(renderMobileShellHeader(props));
  const oldNav = shell.querySelector('.mobile-bottom-nav');
  if (oldNav) oldNav.replaceWith(renderMobileBottomNav(props));
}

function getPageCtx() {
  return {
    state,
    api,
    toast,
    rerender: () => renderRouteContent(),
    openBankPicker,
    refreshWorkbench: () => loadWorkbenchData(state.activeBankId),
    refreshSummary,
    startPractice,
    startCustomSession,
    navigate: navigateTo,
    openLightbox: (img) => {
      state.lightboxImage = img;
      renderOverlays();
    },
  };
}

function renderRouteContent() {
  const main = document.getElementById('main-canvas');
  if (!main) return;
  const ctx = getPageCtx();
  if (state.route === 'study') {
    renderWorkbench(main, ctx);
  } else if (state.route === 'bank') {
    renderBankBrowse(main, ctx);
  } else if (state.route === 'wrong') {
    renderWrongBook(main, ctx);
  } else if (state.route === 'collections') {
    renderCollections(main, ctx);
  }
}

/* ── Boot & Pair Views ───────────────────────────────────────── */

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

function renderPairThemeDots() {
  return h(
    'div',
    { className: 'theme-swatches', role: 'group', 'aria-label': '主题切换' },
    ...THEMES.map((t) =>
      h('button', {
        type: 'button',
        className: `theme-swatch is-${t}${state.theme === t ? ' is-active' : ''}`,
        'data-theme-pick': t,
        title: THEME_LABELS[t],
        'aria-label': `切换到${THEME_LABELS[t]}主题`,
        'aria-pressed': String(state.theme === t),
        onClick: () => setTheme(t),
      }),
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
      document.querySelectorAll('.pin-slot').forEach((slot, i) => {
        const ch = cleaned[i] || '';
        slot.textContent = ch;
        slot.classList.toggle('is-filled', Boolean(ch));
        slot.classList.toggle('is-active', i === Math.min(cleaned.length, 5));
      });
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

  const slotsEl = h(
    'div',
    { className: 'pin-slots', 'aria-hidden': 'true' },
    ...[0, 1, 2, 3, 4, 5].map((i) =>
      h(
        'div',
        { className: `pin-slot${pin[i] ? ' is-filled' : ''}${i === Math.min(pin.length, 5) ? ' is-active' : ''}` },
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
        renderPairThemeDots(),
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

/* ── Overlays ────────────────────────────────────────────────── */

function renderOverlays() {
  if (!overlayRoot) return;
  clearChildren(overlayRoot);

  if (state.shortcutsOpen) {
    overlayRoot.appendChild(
      h(
        'div',
        {
          className: 'modal-backdrop',
          role: 'dialog',
          'aria-modal': 'true',
          'aria-label': '快捷键说明',
          onClick: (e) => {
            if (e.target === e.currentTarget) {
              state.shortcutsOpen = false;
              renderOverlays();
            }
          },
        },
        h(
          'div',
          { className: 'modal-card shortcut-modal' },
          h(
            'div',
            { className: 'modal-header' },
            h('h3', { className: 'modal-title' }, '桌面快捷键'),
            h(
              'button',
              {
                type: 'button',
                className: 'icon-btn',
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
            { className: 'modal-body shortcut-grid' },
            ...SHORTCUT_GROUPS.map((group) =>
              h(
                'section',
                { className: 'shortcut-group' },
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

/* ── Root Render ─────────────────────────────────────────────── */

function render() {
  if (!appRoot) return;
  if (state.view === 'boot') {
    clearChildren(appRoot);
    renderBoot();
  } else if (state.view === 'pair') {
    clearChildren(appRoot);
    renderPair();
  } else if (state.view === 'app') {
    if (state.route === 'quiz') {
      mountQuizWorkspace();
    } else {
      clearChildren(appRoot);
      const props = buildShellProps();
      const mainCanvas = h('main', { id: 'main-canvas', className: 'app-canvas' });
      const appMain = h(
        'div',
        { className: 'app-main' },
        renderMobileShellHeader(props),
        mainCanvas,
      );
      const shell = h(
        'div',
        { className: `app-frame${state.sidebarCollapsed && !isMobileViewport() ? ' is-sidebar-collapsed' : ''}` },
        renderSidebar(props),
        appMain,
        renderMobileBottomNav(props),
      );
      appRoot.appendChild(shell);
      renderRouteContent();
    }
  }
  syncQuizViewportLock();
  syncSidebarCollapseUi();
  renderConnPillSlot();
  renderOverlays();
}

/* ── Global Events & Shortcuts ───────────────────────────────── */

bindShortcuts(() => {
  const q = getCurrentQuestion();
  const isQuizActive = state.view === 'app' && state.route === 'quiz';
  return {
    isAppActive: state.view === 'app',
    isQuizActive,
    isJudgeQuestion: q?.type === 'JUDGE',
    hasLetterOptions: q?.type === 'SINGLE' || q?.type === 'MULTI',
    isAnswered: Boolean(q?.state?.lastAttempt),
    isRecite: state.quiz.practiceMode === 'recite',
    hasOverlay: Boolean(state.shortcutsOpen || state.lightboxImage || (isMobileViewport() && state.quiz.companionOpenMobile)),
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
      if (isQuizActive && isMobileViewport() && state.quiz.companionOpenMobile) {
        state.quiz.companionOpenMobile = false;
        if (companionCtrl) companionCtrl.setOpen(false);
        syncCompanionLayoutClasses();
        return true;
      }
      return false;
    },
    onToggleHelp: () => {
      state.shortcutsOpen = !state.shortcutsOpen;
      renderOverlays();
    },
    onForceSubmit: () => (activeQuizHandlers || getQuizActions())?.handleForceSubmit?.(),
    onSaveNote: () => {
      if (companionCtrl && typeof companionCtrl.saveCurrentNote === 'function') {
        companionCtrl.saveCurrentNote();
      }
    },
    onSelectOption: (idx) => (activeQuizHandlers || getQuizActions())?.handleOptionClick?.(idx),
    onToggleEliminate: (idx) => (activeQuizHandlers || getQuizActions())?.toggleEliminateIndex?.(idx),
    onJudgeShortcut: (val) => (activeQuizHandlers || getQuizActions())?.handleJudgeShortcut?.(val),
    onPrimaryEnter: () => (activeQuizHandlers || getQuizActions())?.handlePrimaryEnter?.(),
    onPrev: () => (activeQuizHandlers || getQuizActions())?.prev?.(),
    onNext: () => (activeQuizHandlers || getQuizActions())?.next?.(),
    onSpace: () => (activeQuizHandlers || getQuizActions())?.handleSpaceShortcut?.(),
    onFavorite: () => (activeQuizHandlers || getQuizActions())?.toggleFavorite?.(),
    onNote: () => openCompanionToTab('note', true),
    onAiTab: () => openCompanionToTab('ai', false),
    onMaster: () => (activeQuizHandlers || getQuizActions())?.toggleMastered?.(),
    onToggleCompanion: () => toggleCompanionOpen(),
    onToggleSidebar: () => handleToggleSidebar(),
    onToggleSheet: () => toggleCompanionOpen(),
  };
});

window.addEventListener('hashchange', () => {
  if (suppressNextHashChange || state.view !== 'app') return;
  const { route } = parseHashRoute();
  if (route === state.route) return;
  if (route === 'quiz') {
    if (Array.isArray(state.quiz.questions) && state.quiz.questions.length > 0) {
      state.route = 'quiz';
      render();
    } else {
      restoreQuizSessionFromSnapshot().then((ok) => {
        if (!ok) navigateTo('study');
      });
    }
    return;
  }
  if (state.route === 'quiz') teardownQuizSession();
  state.route = route;
  render();
  if (route === 'study') refreshSummary();
});

window.addEventListener('resize', () => {
  syncQuizViewportLock();
  syncSidebarCollapseUi();
  if (state.view === 'app' && state.route === 'quiz' && quizShellEl) {
    syncCompanionLayoutClasses();
    if (companionCtrl) companionCtrl.update(buildCompanionOptions());
  }
});

window.addEventListener('pagehide', () => {
  const act = activeQuizHandlers || (typeof getQuizActions === 'function' ? getQuizActions() : null);
  if (act && typeof act.flushSequenceSync === 'function') {
    act.flushSequenceSync();
  }
  if (state.view === 'app' && state.route === 'quiz') {
    persistQuizSnapshot();
  }
});

document.addEventListener('visibilitychange', () => {
  if (document.visibilityState === 'hidden') {
    const act = activeQuizHandlers || (typeof getQuizActions === 'function' ? getQuizActions() : null);
    if (act && typeof act.flushSequenceSync === 'function') {
      act.flushSequenceSync();
    }
    if (state.view === 'app' && state.route === 'quiz') {
      persistQuizSnapshot();
    }
  } else if (state.view !== 'boot') {
    checkHeartbeat();
  }
});

/* ── Bootstrap ───────────────────────────────────────────────── */

async function bootstrap() {
  render();
  startHeartbeat();
  const initialRoute = parseHashRoute().route;

  try {
    const status = await api.getAuthStatus();
    if (status?.appVersion) state.appVersion = status.appVersion;
    if (!status?.authenticated) {
      state.view = 'pair';
      render();
      return;
    }

    if (status.preferences) applyServerPreferences(status.preferences);
    state.view = 'app';

    if (initialRoute === 'quiz') {
      const restored = await restoreQuizSessionFromSnapshot();
      // Hydrate banks & summary quietly for sidebar / return-to-study.
      loadWorkbenchData(restored ? state.quiz.bankId : null).catch(() => {});
      if (restored) return;
      state.route = 'study';
      navigateToRouteSilently('study', true);
      render();
      return;
    }

    state.route = initialRoute;
    navigateToRouteSilently(initialRoute, true);
    render();
    await loadWorkbenchData();
  } catch (err) {
    state.connectionStatus = 'disconnected';
    state.connected = false;
    state.view = 'pair';
    state.pairError = err.message || '无法连接手机服务';
    render();
  }
}

bootstrap();
