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
  ESSAY_PREFIX_PENDING,
  ESSAY_PREFIX_CORRECT,
  ESSAY_PREFIX_WRONG,
  stripEssayPrefix,
  normalizeLetters,
  gradeQuestionLocally,
  parseHashRoute,
  navigateToRoute,
  saveQuizSnapshot,
  flushQuizSnapshotSave,
  loadQuizSnapshot,
  clearQuizSnapshot,
  createAnswerOutbox,
  createInitialExamState,
  createInitialStatsState,
  shouldRetryExamSave,
  shouldRefreshForSyncTopic,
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
  closeOverlayModals,
  renderConnectionPill,
} from './layout.js';
import { renderWorkbench } from './workbench.js';
import {
  renderBankBrowse,
  renderWrongBook,
  renderCollections,
  invalidateLibraryCache,
  isLibraryRouteBankScoped,
  resetLibraryCacheForBankChange,
  resetLibraryCache,
} from './library.js';
import {
  renderExamHub,
  renderExamResult,
  renderExamPaperReview,
} from './exam.js';
import { renderQuizMain, cleanupQuiz, getQuizActions, resetExamExpiredGuard } from './quiz.js';
import { createCompanionController } from './companion.js';
import { bindShortcuts, SHORTCUT_GROUPS, EXAM_SHORTCUT_GROUPS } from './shortcuts.js';
import { renderStatsView } from './stats.js';
import { createScratchpadController } from './scratchpad.js';
import {
  renderFlashcardsView,
  handleFlashcardsKeydown,
  resetFlashcardViewCache,
} from './flashcards.js';
import {
  renderPapersView,
  resetPapersViewCache,
} from './papers.js';
import {
  renderImportStudio,
  stopImportStudioPolling,
  resetImportStudioCache,
} from './import-studio.js';
import { createCommandPalette } from './command-palette.js';
import { patchNode, patchRoot } from './dom-patch.js';

const HEARTBEAT_INTERVAL_MS = 30_000;
const HEARTBEAT_IDLE_LIMIT_MS = 25 * 60_000;
const AUTO_SUBMIT_RETRY_DELAYS_MS = [5000, 10000, 15000];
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
let lastUserActivityAt = Date.now();
let bootOffline = false;
let bootErrorMessage = '';
let toastSeq = 0;
let suppressNextHashChange = false;

// Persistent quiz workspace DOM & companion controller (live for the whole #/quiz session).
let quizShellEl = null;
let quizMainHostEl = null;
let companionHostEl = null;
let companionCtrl = null;
let scratchpadCtrl = null;
let activeQuizHandlers = null; // Optional imperative hooks registered by quiz.js
let currentRouteParams = new URLSearchParams();

// Active exam modal & serialized draft sync state
let examLeaveModalOpen = false;
let examSubmitModalOpen = false;
let examSaveTimer = null;
let examSaveInFlight = null;
let examSavePending = false;
let examSubmitInFlight = false;
let examAutoSubmitRetryTimer = null;
let examAutoSubmitAttempts = 0;
let examLeavePending = false;

// Lightweight SSE sync stream & offline practice submission queue
let syncStream = null;
let syncLastRev = 0;
let syncRefreshTimer = null;
let syncDegradedNotified = false;
let pendingSyncFlags = { summary: false, workbench: false, library: false, examHub: false };
let sessionScope = null;
let answerOutbox = createAnswerOutbox(null);
let refreshStatsSeq = 0;
let bankMetaSeq = 0;

// Ensure stats state bucket exists
if (!state.stats) {
  state.stats = { scope: 'bank', data: null, loading: false, error: null, loadedBankKey: null };
}

function getScratchpad() {
  if (!scratchpadCtrl) {
    scratchpadCtrl = createScratchpadController({
      h,
      icon,
      getTheme: () => state.theme,
      onOpenChange: (isOpen) => {
        const btn = document.querySelector('.quiz-scratchpad-toggle');
        if (btn) {
          btn.classList.toggle('is-active', isOpen);
          btn.setAttribute('aria-pressed', String(isOpen));
          btn.setAttribute('aria-label', isOpen ? '收起草稿纸' : '打开草稿纸');
        }
      },
    });
  }
  return scratchpadCtrl;
}

async function refreshStats(force = false) {
  if (!api?.getStats) return;
  const scope = state.stats.scope || (state.activeBankId !== null && state.activeBankId !== undefined ? 'bank' : 'all');
  const bankId = scope === 'bank' && state.activeBankId !== null && state.activeBankId !== undefined
    ? state.activeBankId
    : null;
  const key = bankId === null ? '__all__' : String(bankId);
  if (!force && state.stats.loading) return;
  const seq = ++refreshStatsSeq;
  state.stats.scope = bankId === null ? 'all' : 'bank';
  state.stats.loading = true;
  state.stats.error = null;
  if (state.view === 'app' && state.route === 'stats') {
    renderRouteContent();
  }
  try {
    const res = await api.getStats(bankId);
    if (seq !== refreshStatsSeq) return;
    // Ignore stale response if scope/bank changed mid-flight
    const curBankId = state.stats.scope === 'bank' ? state.activeBankId : null;
    const curKey = curBankId === null || curBankId === undefined ? '__all__' : String(curBankId);
    if (curKey !== key) return;
    state.stats.data = res;
    state.stats.loadedBankKey = key;
    state.stats.error = null;
  } catch (err) {
    if (seq !== refreshStatsSeq) return;
    state.stats.error = err?.message || '加载统计数据失败';
  } finally {
    if (seq !== refreshStatsSeq) return;
    state.stats.loading = false;
    if (state.view === 'app' && state.route === 'stats') {
      renderRouteContent();
    }
  }
}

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
  if (scratchpadCtrl) scratchpadCtrl.refreshTheme();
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

function clearExamAutoSubmitRetry() {
  if (examAutoSubmitRetryTimer !== null) {
    window.clearTimeout(examAutoSubmitRetryTimer);
    examAutoSubmitRetryTimer = null;
  }
}

function scheduleExamAutoSubmitRetry() {
  if (examAutoSubmitRetryTimer !== null || !isActiveExam() || state.quiz.examConflict || examSubmitInFlight) {
    return;
  }
  const idx = Math.min(examAutoSubmitAttempts, AUTO_SUBMIT_RETRY_DELAYS_MS.length - 1);
  const delay = AUTO_SUBMIT_RETRY_DELAYS_MS[idx];
  examAutoSubmitAttempts += 1;
  examAutoSubmitRetryTimer = window.setTimeout(() => {
    examAutoSubmitRetryTimer = null;
    if (!isActiveExam() || state.quiz.examConflict || examSubmitInFlight) return;
    resetExamExpiredGuard();
    executeSubmitExam(true);
  }, delay);
}

function stopSyncStream() {
  if (syncRefreshTimer !== null) {
    window.clearTimeout(syncRefreshTimer);
    syncRefreshTimer = null;
  }
  syncDegradedNotified = false;
  state.syncDegraded = false;
  state.syncStatusMessage = '';
  pendingSyncFlags = { summary: false, workbench: false, library: false, examHub: false };
  if (syncStream && typeof syncStream.close === 'function') {
    syncStream.close();
  }
  syncStream = null;
}

function scheduleSyncRefresh(flags) {
  if (!flags) return;
  if (flags.summary) pendingSyncFlags.summary = true;
  if (flags.workbench) pendingSyncFlags.workbench = true;
  if (flags.library) pendingSyncFlags.library = true;
  if (flags.examHub) pendingSyncFlags.examHub = true;
  if (!pendingSyncFlags.summary && !pendingSyncFlags.workbench && !pendingSyncFlags.library && !pendingSyncFlags.examHub) {
    return;
  }
  if (syncRefreshTimer !== null) return;
  syncRefreshTimer = window.setTimeout(() => {
    syncRefreshTimer = null;
    if (state.view !== 'app') return;
    const batch = pendingSyncFlags;
    pendingSyncFlags = { summary: false, workbench: false, library: false, examHub: false };
    if (batch.workbench && state.route === 'study') {
      loadWorkbenchData(state.activeBankId);
      return;
    }
    if (batch.summary) {
      refreshSummary();
      if (state.route === 'stats') {
        refreshStats(true);
      }
    }
    if (batch.examHub && state.route === 'exam') {
      state.exam.setup = null;
      renderRouteContent();
    }
    if (batch.library && (state.route === 'bank' || state.route === 'wrong' || state.route === 'collections')) {
      const activeEl = document.activeElement;
      const typingInSearch = activeEl && (activeEl.tagName === 'INPUT' || activeEl.tagName === 'TEXTAREA');
      if (!typingInSearch) {
        const prevScrollY = typeof window.scrollY === 'number' ? window.scrollY : 0;
        invalidateLibraryCache(state.route);
        renderRouteContent();
        if (prevScrollY > 0 && typeof window.requestAnimationFrame === 'function') {
          window.requestAnimationFrame(() => {
            if (Math.abs((window.scrollY || 0) - prevScrollY) > 4) {
              window.scrollTo({ top: prevScrollY, behavior: 'auto' });
            }
          });
        }
      }
    }
  }, 300);
}

function startSyncStream() {
  if (syncStream || typeof api.subscribeEvents !== 'function') return;
  syncStream = api.subscribeEvents({
    sinceRev: syncLastRev,
    onStatus: (status, info = {}) => {
      if (status === 'open') {
        const wasDegraded = Boolean(state.syncDegraded);
        syncDegradedNotified = false;
        state.syncDegraded = false;
        state.syncStatusMessage = '';
        if (wasDegraded && state.view === 'app' && state.route !== 'quiz') {
          refreshShellChrome();
        }
        checkHeartbeat();
      } else if (status === 'degraded') {
        const message = info?.message || '实时同步连接数已满或受限，仍可手动刷新';
        const changed = !state.syncDegraded || state.syncStatusMessage !== message;
        state.syncDegraded = true;
        state.syncStatusMessage = message;
        if (changed && state.view === 'app' && state.route !== 'quiz') {
          refreshShellChrome();
        }
        if (!syncDegradedNotified && state.view === 'app') {
          syncDegradedNotified = true;
          toast(message, 'info');
        }
      }
    },
    onEvent: (data) => {
      if (!data || state.view !== 'app') return;
      if (Number.isFinite(Number(data.rev))) {
        syncLastRev = Math.max(syncLastRev, Number(data.rev));
      }
      const topic = String(data.topic || '');
      if (topic === 'init' && !data.stale) return;
      const lowerTopic = topic.toLowerCase();
      const isStaleInit = lowerTopic === 'init' && Boolean(data.stale);
      if (isStaleInit || lowerTopic === 'flashcards' || lowerTopic === 'questions' || lowerTopic === 'banks') {
        resetFlashcardViewCache();
        if (state.route === 'flashcards') {
          renderRouteContent();
        }
      }
      if (isStaleInit || lowerTopic === 'questions' || lowerTopic === 'banks') {
        resetPapersViewCache();
        if (state.route === 'papers') {
          renderRouteContent();
        }
      }
      const flags = shouldRefreshForSyncTopic(
        state.route,
        state.route === 'quiz' ? state.quiz.mode : null,
        topic,
      );
      scheduleSyncRefresh(flags);
    },
  });
}

function bindAnswerSession(scope) {
  answerOutbox.close();
  sessionScope = scope || null;
  answerOutbox = createAnswerOutbox(sessionScope);
}

function applySyncedAnswer({ item, res }) {
  const target = state.quiz.questions?.find(q => String(q.id) === String(item.questionId));
  if (target?.state?.lastAttempt?.submissionId !== item.submissionId) return;
  const wasPending = Boolean(target.state.lastAttempt.pendingSync);
  const prevCorrect = Boolean(target.state.lastAttempt.isCorrect);
  const isCorrect = Boolean(res.isCorrect);
  target.state.lastAttempt = { ...target.state.lastAttempt, isCorrect, pendingSync: false };
  if (typeof res.isWrongPending === 'boolean') target.state.isWrongPending = res.isWrongPending;
  if (typeof res.correctAnswer === 'string' && res.correctAnswer) target.answer = res.correctAnswer;
  if (typeof res.explanation === 'string' && res.explanation) target.explanation = res.explanation;
  if (!Array.isArray(target.recentHistory)) {
    target.recentHistory = [isCorrect];
  } else if (wasPending && target.recentHistory.length > 0 && target.recentHistory[target.recentHistory.length - 1] === prevCorrect) {
    target.recentHistory = [...target.recentHistory.slice(0, -1), isCorrect].slice(-5);
  } else if (!wasPending) {
    target.recentHistory = [...target.recentHistory, isCorrect].slice(-5);
  }
}

function resetClientSession() {
  stopSyncStream();
  syncLastRev = 0;
  bankMetaSeq += 1;
  refreshStatsSeq += 1;
  bindAnswerSession(null);
  teardownQuizSession();
  clearQuizSnapshot();
  resetLibraryCache();
  resetFlashcardViewCache({ clearData: true });
  resetPapersViewCache({ clearData: true });
  state.stats = createInitialStatsState();
  state.exam = createInitialExamState();
  state.banks = [];
  state.bankMeta = null;
  state.activeBankId = null;
  state.selectedMode = null;
  state.summary = {
    todayAnswered: 0,
    dailyGoal: 30,
    streakDays: 0,
    totalAnswered: 0,
    accuracy: null,
    pendingWrong: 0,
  };
  state.quiz.questions = [];
  examLeaveModalOpen = false;
  examSubmitModalOpen = false;
  state.shortcutsOpen = false;
  state.lightboxImage = null;
  closeOverlayModals(overlayRoot);
}

async function flushOfflineSubmissions() {
  if (state.view !== 'app') return;
  const outbox = answerOutbox;
  const rejected = [];
  const synced = await outbox.flush(item => api.submitAnswer(item), item => rejected.push(item));
  if (outbox !== answerOutbox || state.view !== 'app' || (!synced.length && !rejected.length)) return;
  for (const item of rejected) {
    const target = state.quiz.questions?.find(q => String(q.id) === String(item.questionId));
    if (target?.state?.lastAttempt?.submissionId === item.submissionId) target.state.lastAttempt = null;
  }
  if (rejected.length) toast('题目已删除或答案无效，离线作答未能同步，请检查后重新作答', 'error');
  synced.forEach(applySyncedAnswer);
  if (synced.length) toast(`已补发 ${synced.length} 条离线作答`, 'success');
  if (state.route === 'quiz') persistQuizSnapshot();
  refreshSummary();
  if (state.route === 'quiz' && quizMainHostEl) renderQuizIntoHost();
}

function retryDirtyExam() {
  if (state.view === 'app' && isActiveExam() && !examSaveTimer &&
      shouldRetryExamSave(state.quiz, examSaveInFlight, examSubmitInFlight)) {
    flushExamDraftNow();
  }
}

const api = createApiClient({
  getSessionScope: () => state.view === 'app' ? sessionScope : null,
  onUnauthorized: () => {
    if (state.view !== 'pair' && state.view !== 'boot') {
      bootOffline = false;
      bootErrorMessage = '';
      resetClientSession();
      state.view = 'pair';
      state.pairPin = '';
      state.pairError = '会话已失效，请重新输入配对码';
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
    if (status === 'connected') {
      if (state.view === 'boot' && bootOffline) {
        bootstrap();
      } else if (state.view === 'app') {
        const hadSyncStream = Boolean(syncStream);
        startSyncStream();
        if (hadSyncStream || typeof api.subscribeEvents !== 'function') {
          checkHeartbeat();
        }
      }
    }
  },
});

const commandPalette = createCommandPalette({
  getCommands: () => (state.view === 'app' ? buildAppCommands() : []),
});

function refreshImportStudioFromApp() {
  const main = document.getElementById('main-canvas');
  if (main && state.view === 'app' && state.route === 'import') {
    renderImportStudio(main, getPageCtx());
  }
}

function buildAppCommands() {
  const practiceCommand = (id, title, mode, subtitle) => ({
    id,
    group: '刷题动作',
    title,
    subtitle: subtitle || '使用当前题库立即开始',
    icon: 'play',
    keywords: ['练习', '刷题', mode],
    run: () => startPractice(mode),
  });
  return [
    {
      id: 'nav-study',
      group: '导航',
      title: '学习工作台',
      subtitle: '今日进度、继续练习与练习模式',
      icon: 'home',
      keywords: ['study', 'home', '今日', '继续'],
      run: () => navigateTo('study'),
    },
    {
      id: 'nav-bank',
      group: '导航',
      title: '题库与搜题',
      subtitle: '千题窗口化检索、筛选与题目详情',
      icon: 'search',
      keywords: ['bank', '题库', '搜题'],
      run: () => navigateTo('bank'),
    },
    {
      id: 'nav-import',
      group: '导航',
      title: '电脑导题 · 校对工作台',
      subtitle: '拖拽文件/粘贴文本入队，待校对会话与原页预览',
      icon: 'clipboardCheck',
      keywords: ['import', 'import-studio', '导题', '校对', '上传', 'ocr'],
      run: () => navigateTo('import'),
    },
    {
      id: 'nav-wrong',
      group: '导航',
      title: '错题本',
      subtitle: '按错因与题库筛选，重练错题',
      icon: 'alert',
      keywords: ['wrong', '错题', '错因'],
      run: () => navigateTo('wrong'),
    },
    {
      id: 'nav-flashcards',
      group: '导航',
      title: '闪卡复习',
      subtitle: '间隔重复记忆',
      icon: 'layers',
      keywords: ['flashcards', '闪卡'],
      run: () => navigateTo('flashcards'),
    },
    {
      id: 'nav-exam',
      group: '导航',
      title: '模拟考试',
      subtitle: '抽题组卷、限时模考与历史复盘',
      icon: 'clipboardCheck',
      keywords: ['exam', '模考', '考试'],
      run: () => navigateTo('exam'),
    },
    {
      id: 'nav-stats',
      group: '导航',
      title: '学习统计',
      subtitle: '正确率、趋势与薄弱知识点',
      icon: 'barChart',
      keywords: ['stats', '统计', '数据'],
      run: () => navigateTo('stats'),
    },
    {
      id: 'nav-papers',
      group: '导航',
      title: '真题套卷',
      subtitle: '按试卷练习与考试',
      icon: 'fileText',
      keywords: ['papers', '真题', '套卷'],
      run: () => navigateTo('papers'),
    },
    {
      id: 'nav-collections',
      group: '导航',
      title: '收藏与笔记',
      subtitle: '我的收藏、笔记与已斩题',
      icon: 'bookmark',
      keywords: ['collections', '收藏', '笔记'],
      run: () => navigateTo('collections'),
    },
    {
      id: 'search-bank',
      group: '刷题动作',
      title: '搜题：在题库中搜索',
      subtitle: '跳到题库并聚焦搜索框',
      icon: 'search',
      keywords: ['search', '搜题', '查找'],
      run: () => {
        navigateTo('bank');
        window.setTimeout(() => document.getElementById('bank-search-input')?.focus(), 120);
      },
    },
    practiceCommand('practice-sequence', '顺序练习', 'SEQUENCE', '按题库顺序继续一轮'),
    practiceCommand('practice-random', '随机练习', 'RANDOM', '随机抽取当前题库题目'),
    practiceCommand('practice-wrong', '错题重练', 'WRONG', '集中重练待复习错题'),
    practiceCommand('practice-favorite', '收藏练习', 'FAVORITE', '只练收藏题目'),
    practiceCommand('practice-topic', '专项练习', 'TOPIC', '按题型 / 标签专项突破'),
    {
      id: 'bank-picker',
      group: '导航',
      title: '切换当前题库',
      subtitle: '打开题库选择器',
      icon: 'book',
      keywords: ['bank', '题库', '切换'],
      run: () => openBankPicker(),
    },
    {
      id: 'theme-light',
      group: '主题',
      title: '主题：深墨清纸',
      subtitle: '明亮中性色，适合白天与高对比阅读',
      icon: 'sparkles',
      keywords: ['theme', 'light', '深墨', '清纸', '浅色'],
      run: () => setTheme('light'),
    },
    {
      id: 'theme-paper',
      group: '主题',
      title: '主题：宣纸墨韵',
      subtitle: '暖调纸感，适合长时间刷题',
      icon: 'sparkles',
      keywords: ['theme', 'paper', '宣纸', '护眼'],
      run: () => setTheme('paper'),
    },
    {
      id: 'theme-dark',
      group: '主题',
      title: '主题：极客炭墨',
      subtitle: '深墨暗色，适合夜间与极客风格',
      icon: 'sparkles',
      keywords: ['theme', 'dark', '深墨', '炭墨', '极客', '暗色'],
      run: () => setTheme('dark'),
    },
    {
      id: 'shortcuts',
      group: '帮助',
      title: '快捷键说明',
      subtitle: '查看作答、切题与伴学栏快捷键',
      icon: 'keyboard',
      keywords: ['shortcut', 'keyboard', '快捷键', '?'],
      run: () => {
        state.shortcutsOpen = true;
        renderOverlays();
      },
    },
  ];
}

async function handleManualRetry() {
  try {
    const res = await api.retryNow();
    if (res && typeof res.appVersion === 'string') state.appVersion = res.appVersion;
    if (state.view === 'boot' && bootOffline) {
      await bootstrap();
      return;
    }
    if (res && !res.authenticated && state.view !== 'pair' && state.view !== 'boot') {
      resetClientSession();
      state.view = 'pair';
      state.pairPin = '';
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
    if (state.view === 'app' && sessionScope && res?.authenticated && res.sessionScope === sessionScope) {
      flushOfflineSubmissions();
      if (isActiveExam() && !state.quiz.examConflict && !examSubmitInFlight) {
        const startedAt = Number(state.quiz.examStartedAt || 0);
        const durationMinutes = Number(state.quiz.examDurationMinutes || state.quiz.examConfig?.durationMinutes || 0);
        if (startedAt > 0 && durationMinutes > 0 && Date.now() >= startedAt + durationMinutes * 60_000) {
          clearExamAutoSubmitRetry();
          resetExamExpiredGuard();
          executeSubmitExam(true);
        } else {
          retryDirtyExam();
        }
      }
    }
    if (res && typeof res.appVersion === 'string') state.appVersion = res.appVersion;
    if (res && !res.authenticated && state.view !== 'pair' && state.view !== 'boot') {
      resetClientSession();
      state.view = 'pair';
      state.pairPin = '';
      state.pairError = '连接会话已重置，请重新配对';
      render();
    }
  } catch {
    // api.js tracks consecutive failures and drives backoff reconnect automatically.
  }
}

function recordUserActivity() {
  lastUserActivityAt = Date.now();
}

['pointerdown', 'keydown', 'touchstart', 'scroll'].forEach((evt) => {
  window.addEventListener(evt, recordUserActivity, { passive: true });
});

function startHeartbeat() {
  if (heartbeatTimer !== null) return;
  heartbeatTimer = window.setInterval(() => {
    if (document.visibilityState === 'hidden') return;
    if (Date.now() - lastUserActivityAt >= HEARTBEAT_IDLE_LIMIT_MS) return;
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
    bindAnswerSession(status?.sessionScope);
    if (status?.preferences) applyServerPreferences(status.preferences);
    if (status?.appVersion) state.appVersion = status.appVersion;
    state.view = 'app';
    state.route = 'study';
    navigateToRouteSilently('study', true);
    render();
    startSyncStream();
    flushOfflineSubmissions();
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
    if (state.view === 'pair') {
      render();
      window.requestAnimationFrame(() => {
        const input = document.getElementById('pin-input');
        if (input && state.view === 'pair' && state.pairLockUntil <= Date.now()) {
          input.focus();
        }
      });
    }
  }
}

async function logout() {
  resetClientSession();
  try {
    await api.logout();
  } catch {
    // Drop to pair view even if network request fails.
  }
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
  const seq = ++bankMetaSeq;
  if (bankId === null || bankId === undefined) {
    state.bankMeta = null;
    return;
  }
  try {
    const meta = await api.getBankMeta(bankId);
    if (seq !== bankMetaSeq) return;
    if (String(state.activeBankId) !== String(bankId)) return;
    state.bankMeta = meta || null;
    state.config.chapterId = null;
    state.config.tag = '';
    state.config.types = [];
  } catch (err) {
    if (seq !== bankMetaSeq) return;
    if (err.status !== 401) {
      toast(err.message || '加载筛选信息失败', 'error');
    }
    state.bankMeta = null;
  }
  if (shouldRender && seq === bankMetaSeq && state.view === 'app' && state.route !== 'quiz') {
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

/* ── Exam Draft Sync & Helpers ───────────────────────────────── */

function isActiveExam() {
  return state.route === 'quiz' && state.quiz.mode === 'EXAM' && Boolean(state.quiz.examDraftId);
}

function clearExamSaveTimer() {
  if (examSaveTimer !== null) {
    window.clearTimeout(examSaveTimer);
    examSaveTimer = null;
  }
}

function canUseAiForCurrentQuizQuestion() {
  if (state.quiz.mode !== 'EXAM') return true;
  if (!state.quiz.examConfig?.showAnswerAfterAnswer) return false;
  const q = getCurrentQuestion();
  return Boolean(q?.state?.lastAttempt);
}

function buildExamDraftPayload() {
  const answers = {};
  const committedIds = [];
  const bookmarkedIds = [];
  const questions = Array.isArray(state.quiz.questions) ? state.quiz.questions : [];

  for (const q of questions) {
    const qidNum = Number(q.id);
    const qidKey = String(q.id);
    if (q.state?.isFavorite) {
      bookmarkedIds.push(Number.isFinite(qidNum) ? qidNum : q.id);
    }

    if (q.type === 'ESSAY') {
      const lastAns = q.state?.lastAttempt?.answer;
      if (typeof lastAns === 'string' && (lastAns.startsWith(ESSAY_PREFIX_CORRECT) || lastAns.startsWith(ESSAY_PREFIX_WRONG))) {
        answers[qidKey] = lastAns;
        committedIds.push(Number.isFinite(qidNum) ? qidNum : q.id);
      } else {
        const draftText = state.quiz.essayDraftByQuestion?.get(q.id);
        if (typeof draftText === 'string' && draftText.trim().length > 0) {
          answers[qidKey] = ESSAY_PREFIX_PENDING + draftText;
        }
      }
      continue;
    }

    if (q.type === 'FILL') {
      const lastAns = q.state?.lastAttempt?.answer;
      if (typeof lastAns === 'string' && lastAns.trim().length > 0) {
        answers[qidKey] = lastAns;
        committedIds.push(Number.isFinite(qidNum) ? qidNum : q.id);
      } else {
        const draftArr = state.quiz.fillDraftByQuestion?.get(q.id);
        if (Array.isArray(draftArr) && draftArr.some((v) => String(v || '').trim().length > 0)) {
          answers[qidKey] = draftArr.length === 1
            ? String(draftArr[0] || '').trim()
            : draftArr.map((v) => String(v || '').trim()).join('；');
        }
      }
      continue;
    }

    if (q.type === 'MULTI') {
      const lastAns = q.state?.lastAttempt?.answer;
      if (typeof lastAns === 'string' && lastAns.trim().length > 0) {
        answers[qidKey] = normalizeLetters(lastAns);
        committedIds.push(Number.isFinite(qidNum) ? qidNum : q.id);
      } else {
        const draftSet = state.quiz.multiDraftByQuestion?.get(q.id);
        if (draftSet instanceof Set && draftSet.size > 0) {
          answers[qidKey] = Array.from(draftSet).sort().join('');
        }
      }
      continue;
    }

    const lastAns = q.state?.lastAttempt?.answer;
    if (typeof lastAns === 'string' && lastAns.trim().length > 0) {
      answers[qidKey] = lastAns;
      committedIds.push(Number.isFinite(qidNum) ? qidNum : q.id);
    }
  }

  const flaggedIds = state.quiz.flaggedIds instanceof Set
    ? Array.from(state.quiz.flaggedIds).map((id) => Number(id)).filter((id) => Number.isFinite(id))
    : [];

  return {
    bankId: state.quiz.bankId,
    baseRevision: Number(state.quiz.examRevision || 0),
    answers,
    committedIds,
    flaggedIds,
    bookmarkedIds,
    currentIndex: Math.max(0, Number(state.quiz.currentIndex || 0)),
  };
}

function computeExamModalStats() {
  const questions = Array.isArray(state.quiz.questions) ? state.quiz.questions : [];
  let answered = 0;
  let flagged = 0;
  const ungradedEssayIndices = [];

  questions.forEach((q, idx) => {
    const qidNum = Number(q.id);
    const isFlagged = state.quiz.flaggedIds instanceof Set
      && (state.quiz.flaggedIds.has(q.id) || state.quiz.flaggedIds.has(qidNum) || state.quiz.flaggedIds.has(String(q.id)));
    if (isFlagged) flagged += 1;

    if (q.type === 'ESSAY') {
      const lastAns = q.state?.lastAttempt?.answer;
      const isGraded = typeof lastAns === 'string'
        && (lastAns.startsWith(ESSAY_PREFIX_CORRECT) || lastAns.startsWith(ESSAY_PREFIX_WRONG));
      if (isGraded) {
        answered += 1;
      } else {
        ungradedEssayIndices.push(idx);
      }
    } else if (q.state?.lastAttempt) {
      answered += 1;
    }
  });

  const total = questions.length;
  const unanswered = Math.max(0, total - answered);
  return {
    total,
    answered,
    unanswered,
    flagged,
    ungradedEssayCount: ungradedEssayIndices.length,
    firstUngradedEssayIndex: ungradedEssayIndices.length > 0 ? ungradedEssayIndices[0] : -1,
  };
}

function handleExamConflict(err) {
  clearExamSaveTimer();
  examSavePending = false;
  state.quiz.examDirty = false;
  const latestDraft = err?.latestDraft || err?.data?.latestDraft || null;
  const reason = err?.reason || err?.data?.reason || '';
  let message = err?.message || '手机端存在更新的考试草稿版本，已暂停本地覆盖。';
  if (reason === 'DRAFT_NOT_FOUND') {
    message = '该考试草稿已在手机端交卷或被丢弃，无法继续保存。';
  } else if (reason === 'DRAFT_MISMATCH') {
    message = '当前草稿与手机端正在进行的考试不匹配，已暂停覆盖。';
  } else if (reason === 'STALE_REVISION') {
    message = '手机端草稿已被更新，本地修改已暂停覆盖以避免丢失最新进度。';
  }
  state.quiz.examConflict = { message, reason, latestDraft };
  examLeaveModalOpen = false;
  examSubmitModalOpen = false;
  toast('草稿版本冲突，请先处理冲突', 'error');
  if (state.view === 'app' && state.route === 'quiz' && quizMainHostEl) {
    renderQuizIntoHost();
  }
  renderOverlays();
}

async function flushExamDraftNow() {
  if (state.quiz.mode !== 'EXAM' || !state.quiz.examDraftId) return { ok: true };
  if (state.quiz.examConflict) return { ok: false, conflict: true };
  clearExamSaveTimer();

  const draftId = state.quiz.examDraftId;
  while (examSaveInFlight) {
    try {
      await examSaveInFlight;
    } catch {
      // handled in in-flight promise
    }
    if (state.quiz.examConflict) return { ok: false, conflict: true };
    if (state.quiz.examDraftId !== draftId || examSubmitInFlight) return { ok: false };
    if (!state.quiz.examDirty) return { ok: true };
  }
  clearExamSaveTimer();
  const payload = buildExamDraftPayload();
  examSavePending = false;

  const task = api.saveExamDraft(draftId, payload)
    .then((res) => {
      if (state.quiz.examDraftId === draftId) {
        if (typeof res?.revision === 'number') {
          state.quiz.examRevision = res.revision;
        } else {
          state.quiz.examRevision = Number(state.quiz.examRevision || 0) + 1;
        }
        state.quiz.examDirty = examSavePending;
      }
      return { ok: true, res };
    })
    .catch((err) => {
      if (state.quiz.examDraftId !== draftId) return { ok: false, error: err };
      if (err && err.status === 409 && (err.code === 'REVISION_CONFLICT' || err.data?.code === 'REVISION_CONFLICT')) {
        handleExamConflict(err);
        return { ok: false, conflict: true };
      }
      // Keep dirty flag so reconnect, next change or exit retries cleanly.
      state.quiz.examDirty = true;
      return { ok: false, error: err };
    })
    .finally(() => {
      examSaveInFlight = null;
      if (examSavePending && !state.quiz.examConflict && state.quiz.mode === 'EXAM' && state.quiz.examDraftId === draftId) {
        scheduleExamDraftSave(250);
      }
    });

  examSaveInFlight = task;
  return task;
}

function scheduleExamDraftSave(delayMs = 450) {
  if (state.quiz.mode !== 'EXAM' || !state.quiz.examDraftId) return;
  if (state.quiz.examConflict || state.quiz.examSubmitting) return;
  state.quiz.examDirty = true;
  if (examSaveInFlight) examSavePending = true;
  clearExamSaveTimer();
  examSaveTimer = window.setTimeout(() => {
    examSaveTimer = null;
    if (state.quiz.mode !== 'EXAM' || !state.quiz.examDraftId || state.quiz.examConflict) return;
    flushExamDraftNow();
  }, delayMs);
}

const KEEPALIVE_MAX_BYTES = 60 * 1024;

function utf8ByteLength(str) {
  try {
    if (typeof TextEncoder !== 'undefined') return new TextEncoder().encode(str).byteLength;
    if (typeof Blob !== 'undefined') return new Blob([str]).size;
  } catch {
    // Fallback below
  }
  return str.length * 3;
}

function sendExamDraftKeepalive() {
  if (!isActiveExam() || !state.quiz.examDirty || state.quiz.examConflict || examSaveInFlight || examSubmitInFlight) {
    return;
  }
  try {
    const draftId = state.quiz.examDraftId;
    const payload = buildExamDraftPayload();
    const bodyText = JSON.stringify(payload);
    const bytes = utf8ByteLength(bodyText);
    const url = `/api/exam/drafts/${encodeURIComponent(String(draftId))}`;
    const headers = {
      'Content-Type': 'application/json',
      'X-Linti-Client': '1',
      ...(sessionScope ? { 'X-Linti-Session-Scope': sessionScope } : {}),
    };
    if (bytes > KEEPALIVE_MAX_BYTES) {
      if (typeof document !== 'undefined' && document.visibilityState === 'visible') {
        flushExamDraftNow();
      } else {
        // Browsers silently drop keepalive fetches > 64 KB; try a non-keepalive best-effort write and warn.
        console.warn(`[linti] Exam draft payload (${bytes} B) exceeds keepalive limit; falling back to normal fetch.`);
        fetch(url, {
          method: 'PUT',
          headers,
          credentials: 'same-origin',
          body: bodyText,
        }).catch(() => {});
      }
      return;
    }
    fetch(url, {
      method: 'PUT',
      headers,
      credentials: 'same-origin',
      keepalive: true,
      body: bodyText,
    }).catch(() => {});
  } catch {
    // Best-effort only.
  }
}

async function leaveExamAndSave() {
  if (state.quiz.mode !== 'EXAM') {
    navigateTo('exam');
    return;
  }
  examLeaveModalOpen = false;
  renderOverlays();

  if (state.quiz.examConflict) {
    exitToExamHub();
    return;
  }

  toast('正在暂存考试进度…', 'info');
  const res = await flushExamDraftNow();
  if (res.conflict) return;
  if (!res.ok) {
    toast('进度暂存失败，请检查网络连接后重试', 'error');
    return;
  }
  toast('已暂存至手机端', 'success');
  exitToExamHub();
}

function exitToExamHub() {
  clearExamAutoSubmitRetry();
  examAutoSubmitAttempts = 0;
  examLeaveModalOpen = false;
  examSubmitModalOpen = false;
  clearExamSaveTimer();
  clearQuizSnapshot();
  state.exam.setup = null;
  state.exam.bankId = null;
  navigateTo('exam');
}

async function executeSubmitExam(autoSubmitted = false) {
  if (state.quiz.mode !== 'EXAM' || !state.quiz.examDraftId) return;
  if (examSubmitInFlight || state.quiz.examSubmitting) return;
  if (state.quiz.examConflict) {
    clearExamAutoSubmitRetry();
    toast('请先解决草稿版本冲突后再交卷', 'error');
    return;
  }

  clearExamAutoSubmitRetry();
  examSubmitInFlight = true;
  state.quiz.examSubmitting = true;
  examSubmitModalOpen = false;
  examLeaveModalOpen = false;
  clearExamSaveTimer();
  renderOverlays();
  if (quizMainHostEl && state.route === 'quiz') renderQuizIntoHost();
  if (companionCtrl) companionCtrl.update(buildCompanionOptions());

  if (autoSubmitted) {
    toast('考试时间已到，正在自动交卷…', 'info');
  } else {
    toast('正在交卷并判分…', 'info');
  }

  try {
    if (examSaveInFlight) {
      await examSaveInFlight;
    }
    if (state.quiz.examConflict) {
      return;
    }
    const draftId = state.quiz.examDraftId;
    const payload = buildExamDraftPayload();
    const res = await api.submitExam(draftId, {
      bankId: payload.bankId,
      baseRevision: payload.baseRevision,
      answers: payload.answers,
      committedIds: payload.committedIds,
      flaggedIds: payload.flaggedIds,
      bookmarkedIds: payload.bookmarkedIds,
      autoSubmitted: Boolean(autoSubmitted),
    });

    clearExamAutoSubmitRetry();
    examAutoSubmitAttempts = 0;
    clearQuizSnapshot();
    state.exam.currentResult = res;
    state.exam.draftSummary = null;
    state.exam.setup = null;
    state.exam.bankId = null;
    state.quiz.examDraftId = null;
    state.quiz.examDirty = false;
    state.quiz.examConflict = null;
    state.quiz.mode = 'SEQUENCE';
    state.quiz.questions = [];

    teardownQuizSession();
    state.route = 'exam-result';
    navigateToRouteSilently('exam-result', false);
    render();
    window.scrollTo({ top: 0, behavior: 'auto' });
    refreshSummary();
    toast(autoSubmitted ? '时间已到，已自动交卷' : '交卷成功', 'success');
  } catch (err) {
    if (err && err.status === 409 && (err.code === 'REVISION_CONFLICT' || err.data?.code === 'REVISION_CONFLICT')) {
      clearExamAutoSubmitRetry();
      handleExamConflict(err);
    } else if (err && err.status !== 401) {
      const isRetryable = err.status === 0 || err.code === 'TIMEOUT' || err.code === 'NETWORK_ERROR';
      if (autoSubmitted && isRetryable) {
        resetExamExpiredGuard();
        toast('时间已到但网络中断，将在连接恢复后自动重试交卷', 'error');
        scheduleExamAutoSubmitRetry();
      } else {
        toast(err.message || '交卷失败，请稍后重试', 'error');
      }
    }
  } finally {
    examSubmitInFlight = false;
    state.quiz.examSubmitting = false;
    if (quizMainHostEl && state.route === 'quiz') renderQuizIntoHost();
    if (companionCtrl) companionCtrl.update(buildCompanionOptions());
  }
}

function enterExamQuiz(draftPayload, warnings = []) {
  if (!draftPayload || !Array.isArray(draftPayload.questions) || draftPayload.questions.length === 0) {
    toast('未加载到考试题目，请重试', 'error');
    return;
  }
  clearExamSaveTimer();
  resetExamExpiredGuard();
  examLeaveModalOpen = false;
  examSubmitModalOpen = false;

  const answersObj = draftPayload.answers && typeof draftPayload.answers === 'object' ? draftPayload.answers : {};
  const committedSet = new Set(
    (Array.isArray(draftPayload.committedIds) ? draftPayload.committedIds : []).map((id) => String(id)),
  );
  const flaggedArr = Array.isArray(draftPayload.flaggedIds) ? draftPayload.flaggedIds : [];
  const flaggedSet = new Set(flaggedArr.map((id) => Number(id)).filter((id) => Number.isFinite(id)));
  const bookmarkedSet = new Set(
    (Array.isArray(draftPayload.bookmarkedIds) ? draftPayload.bookmarkedIds : []).map((id) => String(id)),
  );

  const multiDraftByQuestion = new Map();
  const fillDraftByQuestion = new Map();
  const essayDraftByQuestion = new Map();
  const essayRevealedByQuestion = new Set();

  const questions = draftPayload.questions.map((q) => {
    const qCopy = {
      ...q,
      state: {
        ...(q.state || {}),
        isFavorite: bookmarkedSet.has(String(q.id)) || Boolean(q.state?.isFavorite),
        lastAttempt: null,
      },
    };
    const qKey = String(q.id);
    const rawAns = Object.prototype.hasOwnProperty.call(answersObj, qKey)
      ? String(answersObj[qKey] ?? '')
      : (Object.prototype.hasOwnProperty.call(answersObj, q.id) ? String(answersObj[q.id] ?? '') : '');
    const isCommitted = committedSet.has(qKey);

    if (qCopy.type === 'ESSAY') {
      if (rawAns) {
        essayDraftByQuestion.set(qCopy.id, stripEssayPrefix(rawAns));
      }
      if (rawAns.startsWith(ESSAY_PREFIX_CORRECT) || rawAns.startsWith(ESSAY_PREFIX_WRONG)) {
        qCopy.state.lastAttempt = {
          answer: rawAns,
          isCorrect: rawAns.startsWith(ESSAY_PREFIX_CORRECT),
        };
        essayRevealedByQuestion.add(qCopy.id);
      }
    } else if (qCopy.type === 'MULTI') {
      if (rawAns) {
        const letters = normalizeLetters(rawAns).split('').filter(Boolean);
        if (letters.length > 0) multiDraftByQuestion.set(qCopy.id, new Set(letters));
      }
      if (isCommitted && rawAns) {
        qCopy.state.lastAttempt = {
          answer: normalizeLetters(rawAns),
          isCorrect: gradeQuestionLocally(qCopy, rawAns),
        };
      }
    } else if (qCopy.type === 'FILL') {
      if (rawAns) {
        fillDraftByQuestion.set(qCopy.id, rawAns.split(/[；;\n]/));
      }
      if (isCommitted && rawAns) {
        qCopy.state.lastAttempt = {
          answer: rawAns,
          isCorrect: gradeQuestionLocally(qCopy, rawAns),
        };
      }
    } else if (isCommitted && rawAns) {
      qCopy.state.lastAttempt = {
        answer: rawAns,
        isCorrect: gradeQuestionLocally(qCopy, rawAns),
      };
    }

    return qCopy;
  });

  if (draftPayload.bankId !== undefined && draftPayload.bankId !== null) {
    state.activeBankId = draftPayload.bankId;
  }

  // Compensate slightly for phone vs PC clock skew when serverNow is provided
  const serverNow = Number(draftPayload.serverNow || 0);
  const clockSkew = serverNow > 0 ? (Date.now() - serverNow) : 0;
  const startedAt = Number(draftPayload.startedAt || Date.now()) + clockSkew;

  const warningList = Array.isArray(warnings) ? warnings : [];
  state.exam.draftSummary = {
    draftId: draftPayload.draftId,
    bankId: draftPayload.bankId,
    bankName: draftPayload.bankName,
    questionCount: questions.length,
    revision: Number(draftPayload.revision || 0),
  };

  enterQuizSession({
    bankId: draftPayload.bankId ?? state.activeBankId ?? null,
    bankName: draftPayload.bankName || '',
    mode: 'EXAM',
    roundStartedAt: startedAt,
    questions,
    currentIndex: Math.max(0, Math.min(questions.length - 1, Number(draftPayload.currentIndex || 0))),
    practiceMode: 'answer',
    blindRecite: false,
    activePanelTab: 'sheet',
    multiDraftByQuestion,
    fillDraftByQuestion,
    essayDraftByQuestion,
    essayRevealedByQuestion,
    examDraftId: draftPayload.draftId,
    examRevision: Number(draftPayload.revision || 0),
    examConfig: draftPayload.config || {},
    examStartedAt: startedAt,
    examDurationMinutes: Number(draftPayload.config?.durationMinutes || 60),
    examWarnings: warningList,
    flaggedIds: flaggedSet,
    examConflict: null,
    examSubmitting: false,
    examDirty: false,
  });

  if (warningList.length > 0) {
    toast(warningList[0], 'info');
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
  clearExamSaveTimer();
  clearExamAutoSubmitRetry();
  flushQuizSnapshotSave();
  examLeaveModalOpen = false;
  examSubmitModalOpen = false;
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
  if (scratchpadCtrl) {
    try {
      scratchpadCtrl.destroy();
    } catch {
      // ignore destroy error
    }
    scratchpadCtrl = null;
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
  if (tab === 'ai' && !canUseAiForCurrentQuizQuestion()) {
    return;
  }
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
    sessionScope,
    answerOutbox,
    hideTopbar: false,
    isCompanionOpen: isCompanionOpen(),
    onBack: () => {
      if (state.quiz.mode === 'EXAM') {
        examLeaveModalOpen = true;
        renderOverlays();
        return;
      }
      navigateTo('study', null, { skipSummaryRefresh: true });
      loadWorkbenchData(state.activeBankId);
    },
    onRequestExamLeave: () => {
      if (state.quiz.examConflict) {
        exitToExamHub();
        return;
      }
      examLeaveModalOpen = true;
      renderOverlays();
    },
    onRequestExamSubmit: () => {
      if (state.quiz.examConflict) {
        toast('请先解决草稿版本冲突后再交卷', 'error');
        return;
      }
      if (state.quiz.examSubmitting) return;
      examSubmitModalOpen = true;
      renderOverlays();
    },
    onExamTimeExpired: () => {
      executeSubmitExam(true);
    },
    onExamDraftChange: (reason) => {
      const delay = reason === 'input' ? 900 : 400;
      scheduleExamDraftSave(delay);
    },
    onReloadExamDraft: (latestDraft) => {
      if (latestDraft) {
        toast('已重新加载手机端最新草稿', 'success');
        enterExamQuiz(latestDraft, []);
      } else {
        exitToExamHub();
      }
    },
    onExitToExamHub: () => {
      exitToExamHub();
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
    onOpenAi: () => {
      if (canUseAiForCurrentQuizQuestion()) {
        openCompanionToTab('ai', false);
      }
    },
    onFocusNote: () => openCompanionToTab('note', true),
    onOpenSheet: () => openCompanionToTab('sheet', false),
    onToggleCompanion: () => toggleCompanionOpen(),
    isScratchpadOpen: () => Boolean(scratchpadCtrl?.isOpen()),
    onToggleScratchpad: () => {
      const sp = getScratchpad();
      const cur = getCurrentQuestion();
      if (cur) sp.setQuestion(cur.id);
      sp.toggle();
    },
    onQuestionShown: (questionId) => {
      if (scratchpadCtrl) scratchpadCtrl.setQuestion(questionId);
    },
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
  const isExam = state.quiz.mode === 'EXAM';
  return {
    questions: state.quiz.questions,
    currentIndex: state.quiz.currentIndex,
    filter: state.quiz.sheetFilter || 'all',
    activeTab: state.quiz.activePanelTab || 'sheet',
    open: isCompanionOpen(),
    question: getCurrentQuestion(),
    isExam,
    showAnswerAfterAnswer: Boolean(state.quiz.examConfig?.showAnswerAfterAnswer),
    flaggedIds: state.quiz.flaggedIds,
    examSubmitting: Boolean(state.quiz.examSubmitting),
    canUseAi: canUseAiForCurrentQuizQuestion(),
    onSubmitExam: isExam ? () => {
      if (state.quiz.examConflict) {
        toast('请先解决草稿版本冲突后再交卷', 'error');
        return;
      }
      if (state.quiz.examSubmitting) return;
      examSubmitModalOpen = true;
      renderOverlays();
    } : undefined,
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
      const inner = document.querySelector('.quiz-main-inner');
      if (inner && typeof inner.scrollTop === 'number') inner.scrollTop = 0;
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
      const hadNote = Boolean(target?.state?.note && String(target.state.note).trim());
      if (target) {
        target.note = content;
        if (target.state) target.state.note = content;
      }
      const hasNote = Boolean(content && String(content).trim());
      const activeQ = currentQuizQuestion();
      if (quizMainHostEl && state.route === 'quiz' && activeQ && String(activeQ.id) === String(questionId)) {
        const noteBtn = quizMainHostEl.querySelector('[data-quiz-action="note"]');
        if (noteBtn) {
          noteBtn.classList.toggle('is-active', hasNote);
          const lbl = noteBtn.querySelector('.tool-label');
          if (lbl) lbl.textContent = hasNote ? '有笔记' : '笔记';
        }
        const savedNoteText = quizMainHostEl.querySelector('.saved-note-text');
        if (hadNote === hasNote && (!hasNote || savedNoteText)) {
          if (savedNoteText) savedNoteText.textContent = String(content);
        } else {
          renderQuizIntoHost();
        }
      }
      persistQuizSnapshot();
    },
    onAiCached: (questionId, hasExplanation) => {
      const target = state.quiz.questions.find((q) => String(q.id) === String(questionId));
      if (target) {
        target.hasAiExplanation = Boolean(hasExplanation);
      }
      const activeQ = currentQuizQuestion();
      if (quizMainHostEl && state.route === 'quiz' && activeQ && String(activeQ.id) === String(questionId)) {
        const aiBtn = quizMainHostEl.querySelector('[data-quiz-action="ai"]');
        if (aiBtn) {
          aiBtn.classList.toggle('is-ai-cached', Boolean(hasExplanation));
        } else {
          renderQuizIntoHost();
        }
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
      practiceSessionId: res.practiceSessionId || null,
      shuffleOptions: Boolean(params.shuffleOptions),
      shuffleSeed: res.shuffleSeed ?? null,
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
      practiceSessionId: res?.practiceSessionId || null,
      shuffleOptions: Boolean(shuffleOptions),
      shuffleSeed: res?.shuffleSeed ?? null,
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

async function startPaperPractice(paper, practiceMode = 'answer') {
  if (!paper || !paper.id) {
    toast('无效的真题套卷', 'error');
    return;
  }
  try {
    toast('正在加载真题套卷…', 'info');
    const res = await api.createPracticeSession({
      paperId: paper.id,
      bankId: paper.bankId,
      mode: 'CUSTOM',
      skipMastered: false,
      shuffleOptions: false,
    });
    const questions = Array.isArray(res?.questions) ? res.questions : [];
    if (questions.length === 0) {
      toast('该套卷暂无可练题目', 'info');
      return;
    }
    const label = paper.title || paper.name || '真题套卷';
    enterQuizSession({
      bankId: res?.bankId ?? paper.bankId ?? null,
      bankName: paper.bankName ? `${paper.bankName} · ${label}` : label,
      mode: res?.mode || 'CUSTOM',
      practiceSessionId: res?.practiceSessionId || null,
      shuffleOptions: false,
      shuffleSeed: res?.shuffleSeed ?? null,
      roundStartedAt: Number(res?.roundStartedAt) || Date.now(),
      questions,
      currentIndex: 0,
      practiceMode: practiceMode === 'recite' ? 'recite' : 'answer',
      blindRecite: false,
      activePanelTab: 'sheet',
    });
  } catch (err) {
    if (err.status !== 401) {
      toast(err.message || '加载真题套卷失败', 'error');
    }
  }
}

async function startPaperExam(paper) {
  if (!paper || !paper.id) {
    toast('无效的真题套卷', 'error');
    return;
  }
  try {
    toast('正在创建套卷模考…', 'info');
    const res = await api.startExam(paper.bankId, null, paper.id);
    if (res?.draft) {
      enterExamQuiz(res.draft, Array.isArray(res.warnings) ? res.warnings : []);
      return;
    }
    toast('未能启动模考，请重试', 'error');
  } catch (err) {
    if (err.status === 409 && err.activeDraft) {
      toast('该题库有一场未完成考试，请先前往模拟考试继续或放弃', 'error');
      navigateTo('exam');
      return;
    }
    if (err.status !== 401) {
      toast(err.message || '创建套卷模考失败', 'error');
    }
  }
}

function enterQuizSession(opts) {
  teardownQuizSession();
  const isExam = opts.mode === 'EXAM';
  state.quiz = {
    ...state.quiz,
    bankId: opts.bankId ?? null,
    bankName: opts.bankName || '',
    mode: opts.mode || 'SEQUENCE',
    practiceSessionId: isExam ? null : (opts.practiceSessionId || null),
    shuffleOptions: isExam ? false : Boolean(opts.shuffleOptions),
    shuffleSeed: isExam ? null : (opts.shuffleSeed ?? null),
    roundStartedAt: opts.roundStartedAt || Date.now(),
    questions: opts.questions,
    currentIndex: Math.max(0, Math.min(opts.questions.length - 1, Number(opts.currentIndex) || 0)),
    practiceMode: isExam ? 'answer' : (opts.practiceMode === 'recite' ? 'recite' : 'answer'),
    blindRecite: isExam ? false : Boolean(opts.blindRecite),
    activePanelTab: opts.activePanelTab || 'sheet',
    sheetFilter: 'all',
    sheetOpenDesktop: !state.companionCollapsed,
    companionOpenDesktop: !state.companionCollapsed,
    companionOpenMobile: false,
    noteOpen: false,
    noteSaving: false,
    submittingId: null,
    submittingIds: new Set(),
    eliminatedByQuestion: opts.eliminatedByQuestion || new Map(),
    multiDraftByQuestion: opts.multiDraftByQuestion || new Map(),
    fillDraftByQuestion: opts.fillDraftByQuestion || new Map(),
    essayDraftByQuestion: opts.essayDraftByQuestion || new Map(),
    essayRevealedByQuestion: opts.essayRevealedByQuestion || new Set(),
    groupCollapsedById: opts.groupCollapsedById || new Set(),
    examDraftId: isExam ? (opts.examDraftId ?? null) : null,
    examRevision: isExam ? Number(opts.examRevision || 0) : 0,
    examConfig: isExam ? (opts.examConfig || {}) : null,
    examStartedAt: isExam ? Number(opts.examStartedAt || opts.roundStartedAt || Date.now()) : 0,
    examDurationMinutes: isExam ? Number(opts.examDurationMinutes || opts.examConfig?.durationMinutes || 0) : 0,
    examWarnings: isExam && Array.isArray(opts.examWarnings) ? opts.examWarnings : [],
    flaggedIds: isExam && opts.flaggedIds instanceof Set ? opts.flaggedIds : new Set(),
    examConflict: isExam ? (opts.examConflict || null) : null,
    examSubmitting: false,
    examDirty: false,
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
  if (snap.mode === 'EXAM') {
    if (!snap.bankId) return false;
    try {
      const res = await api.getExamDraft(snap.bankId);
      if (res && res.draft && Array.isArray(res.draft.questions) && res.draft.questions.length > 0) {
        enterExamQuiz(res.draft, []);
        return true;
      }
      clearQuizSnapshot();
      toast('未找到进行中的考试草稿，已返回模拟考试', 'info');
      return false;
    } catch {
      return false;
    }
  }
  const canRestoreShuffle = Boolean(snap.shuffleOptions && snap.shuffleSeed !== null);
  const droppedShuffleDrafts = Boolean(snap.shuffleOptions && !canRestoreShuffle);
  try {
    const payload = {
      mode: snap.mode || 'SEQUENCE',
      questionIds: snap.questionIds,
      shuffleOptions: canRestoreShuffle,
    };
    if (canRestoreShuffle) {
      payload.shuffleSeed = snap.shuffleSeed;
    }
    if (snap.practiceSessionId) {
      payload.practiceSessionId = snap.practiceSessionId;
    }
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
      practiceSessionId: res?.practiceSessionId || snap.practiceSessionId || null,
      shuffleOptions: canRestoreShuffle,
      shuffleSeed: res?.shuffleSeed ?? (canRestoreShuffle ? snap.shuffleSeed : null),
      roundStartedAt: Number(snap.roundStartedAt || res?.roundStartedAt) || Date.now(),
      questions,
      currentIndex: clampedIdx,
      practiceMode: snap.practiceMode === 'recite' ? 'recite' : 'answer',
      blindRecite: Boolean(snap.blindRecite),
      activePanelTab: ['sheet', 'ai', 'note'].includes(snap.activePanelTab) ? snap.activePanelTab : 'sheet',
      eliminatedByQuestion: droppedShuffleDrafts ? new Map() : hydrateMapOfSets(snap.eliminated),
      multiDraftByQuestion: droppedShuffleDrafts ? new Map() : hydrateMapOfSets(snap.multiDraft),
      fillDraftByQuestion: hydrateMapOfValues(snap.fillDraft),
      essayDraftByQuestion: hydrateMapOfValues(snap.essayDraft),
      essayRevealedByQuestion: new Set(Array.isArray(snap.essayRevealed) ? snap.essayRevealed : []),
      groupCollapsedById: new Set(Array.isArray(snap.groupCollapsed) ? snap.groupCollapsed : []),
    });
    if (droppedShuffleDrafts) {
      toast('乱序选项映射已重置，请重新勾选当前未提交选项', 'info');
    }
    return true;
  } catch {
    return false;
  }
}

/* ── Hash Routing & Shell ────────────────────────────────────── */

function navigateToRouteSilently(route, replace = false, query = null) {
  suppressNextHashChange = true;
  navigateToRoute(route, replace, query);
  window.setTimeout(() => {
    suppressNextHashChange = false;
  }, 0);
}

function navigateTo(route, query = null, opts = {}) {
  const allowedRoutes = ['study', 'bank', 'import', 'flashcards', 'papers', 'wrong', 'collections', 'stats', 'quiz', 'exam', 'exam-result', 'exam-review'];
  const safe = allowedRoutes.includes(route) ? route : 'study';
  if (safe === 'quiz' && (!Array.isArray(state.quiz.questions) || state.quiz.questions.length === 0)) {
    restoreQuizSessionFromSnapshot().then((ok) => {
      if (!ok) navigateTo('exam');
    });
    return;
  }
  if (state.route === 'quiz' && safe !== 'quiz') {
    if (state.quiz.mode === 'EXAM' && state.quiz.examDirty && !state.quiz.examConflict) {
      if (examLeavePending) return;
      examLeavePending = true;
      toast('正在暂存考试进度…', 'info');
      flushExamDraftNow().then((res) => {
        examLeavePending = false;
        if (res.conflict) {
          return;
        }
        if (!res.ok) {
          toast('进度暂存失败，请检查网络连接后重试', 'error');
          return;
        }
        performRouteTransition(safe, query, opts);
      });
      return;
    }
    teardownQuizSession();
  }
  performRouteTransition(safe, query, opts);
}

function performRouteTransition(safe, query = null, opts = {}) {
  if (state.route === 'quiz' && safe !== 'quiz') {
    teardownQuizSession();
  }
  if (state.route === 'import' && safe !== 'import') {
    stopImportStudioPolling();
  }
  currentRouteParams = new URLSearchParams();
  if (query && typeof query === 'object') {
    for (const [k, v] of Object.entries(query)) {
      if (v !== null && v !== undefined && v !== '') {
        currentRouteParams.set(k, String(v));
      }
    }
  }
  state.route = safe;
  state.shortcutsOpen = false;
  state.lightboxImage = null;
  examLeaveModalOpen = false;
  examSubmitModalOpen = false;
  navigateToRouteSilently(safe, false, query);
  render();
  const mainCanvas = document.getElementById('main-canvas');
  if (mainCanvas && typeof mainCanvas.classList !== 'undefined') {
    mainCanvas.classList.remove('route-enter');
    if (typeof window.requestAnimationFrame === 'function') {
      window.requestAnimationFrame(() => mainCanvas.classList.add('route-enter'));
    } else {
      mainCanvas.classList.add('route-enter');
    }
  }
  window.scrollTo({ top: 0, behavior: 'auto' });
  if (safe === 'study' && !opts?.skipSummaryRefresh) {
    refreshSummary();
  } else if (safe === 'stats') {
    refreshStats(true);
  }
}

function openBankPicker() {
  openBankPickerModal(state.banks, state.activeBankId, async (nextBankId) => {
    if (String(nextBankId) === String(state.activeBankId)) return;
    state.activeBankId = nextBankId;
    state.selectedMode = null;
    resetFlashcardViewCache();
    resetPapersViewCache();
    resetLibraryCacheForBankChange();
    await loadBankMeta(nextBankId, true);
    refreshSummary();
    if (state.route === 'stats' && state.stats.scope === 'bank') {
      refreshStats(true);
    } else if (
      state.route === 'flashcards' ||
      state.route === 'papers' ||
      ((state.route === 'bank' || state.route === 'wrong' || state.route === 'collections') &&
        isLibraryRouteBankScoped(state.route))
    ) {
      renderRouteContent();
    }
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
    syncDegraded: Boolean(state.syncDegraded),
    syncStatusMessage: state.syncStatusMessage || '',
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
    onOpenCommandPalette: () => {
      commandPalette?.open();
    },
    onLogout: logout,
    onRetryConnection: handleManualRetry,
    sidebarCollapsed: Boolean(state.sidebarCollapsed),
    onToggleSidebar: handleToggleSidebar,
    hasExamDraft: Boolean(state.exam?.draftSummary),
    quizMode: state.route === 'quiz' ? state.quiz.mode : null,
  };
}

function refreshShellChrome() {
  const shell = appRoot.querySelector('.app-frame');
  if (!shell) return;
  const props = buildShellProps();
  const oldSidebar = shell.querySelector('.app-sidebar');
  if (oldSidebar) patchNode(oldSidebar, renderSidebar(props));
  const oldHeader = shell.querySelector('.mobile-shell-header');
  if (oldHeader) patchNode(oldHeader, renderMobileShellHeader(props));
  const oldNav = shell.querySelector('.mobile-bottom-nav');
  if (oldNav) patchNode(oldNav, renderMobileBottomNav(props));
}

function getPageCtx() {
  const params = new URLSearchParams(currentRouteParams);
  if (!params.get('sessionId') && state.exam?.reviewSessionId) {
    params.set('sessionId', String(state.exam.reviewSessionId));
  }
  return {
    state,
    api,
    toast,
    rerender: () => renderRouteContent(),
    openBankPicker,
    refreshWorkbench: () => loadWorkbenchData(state.activeBankId),
    refreshSummary,
    refreshShellChrome,
    onRefreshStats: () => refreshStats(true),
    openCommandPalette: () => commandPalette?.open(),
    refreshImportStudio: () => refreshImportStudioFromApp(),
    onStatsScopeChange: (scope) => {
      state.stats.scope = scope === 'all' ? 'all' : 'bank';
      refreshStats(true);
    },
    startPractice,
    startCustomSession,
    startPaperPractice,
    startPaperExam,
    enterExamQuiz,
    navigate: navigateTo,
    routeParams: params,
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
  } else if (state.route === 'import') {
    renderImportStudio(main, ctx);
  } else if (state.route === 'flashcards') {
    renderFlashcardsView(main, ctx);
  } else if (state.route === 'papers') {
    renderPapersView(main, ctx);
  } else if (state.route === 'wrong') {
    renderWrongBook(main, ctx);
  } else if (state.route === 'collections') {
    renderCollections(main, ctx);
  } else if (state.route === 'stats') {
    renderStatsView(main, ctx);
  } else if (state.route === 'exam') {
    renderExamHub(main, ctx);
  } else if (state.route === 'exam-result') {
    renderExamResult(main, ctx);
  } else if (state.route === 'exam-review') {
    renderExamPaperReview(main, ctx);
  }
}

/* ── Boot & Pair Views ───────────────────────────────────────── */

function renderBoot() {
  if (bootOffline) {
    appRoot.appendChild(
      h(
        'div',
        { className: 'pair-page' },
        h(
          'div',
          { className: 'pair-center' },
          h(
            'div',
            { className: 'pair-card' },
            h(
              'div',
              { className: 'pair-hero' },
              h('span', { className: 'pair-hero-badge' }, icon('wifiOff', { size: 13 }), '正在重连手机'),
              h('h1', { className: 'pair-title' }, '暂时无法连接手机服务'),
              h('p', { className: 'pair-subtitle' }, bootErrorMessage || '请确认手机屏幕服务已开启且处于同一局域网，正在自动重试…'),
            ),
            h(
              'button',
              {
                type: 'button',
                className: 'btn btn-primary btn-lg pair-submit-btn',
                onClick: () => handleManualRetry(),
              },
              icon('refresh', { size: 16 }),
              '立即重试',
            ),
          ),
        ),
      ),
    );
    return;
  }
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
    const isExamShortcuts = state.route === 'quiz' && state.quiz.mode === 'EXAM';
    const groups = isExamShortcuts ? EXAM_SHORTCUT_GROUPS : SHORTCUT_GROUPS;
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
            h('h3', { className: 'modal-title' }, isExamShortcuts ? '模考快捷键' : '桌面快捷键'),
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
            ...groups.map((group) =>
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

  if (examLeaveModalOpen && state.route === 'quiz' && state.quiz.mode === 'EXAM') {
    const stats = computeExamModalStats();
    overlayRoot.appendChild(
      h(
        'div',
        {
          className: 'modal-backdrop',
          role: 'dialog',
          'aria-modal': 'true',
          'aria-label': '退出模拟考试',
          onClick: (e) => {
            if (e.target === e.currentTarget) {
              examLeaveModalOpen = false;
              renderOverlays();
            }
          },
        },
        h(
          'div',
          { className: 'modal-card exam-modal' },
          h(
            'div',
            { className: 'modal-header' },
            h('h3', { className: 'modal-title' }, '暂停并退出考试？'),
            h(
              'button',
              {
                type: 'button',
                className: 'icon-btn',
                'aria-label': '继续答题',
                onClick: () => {
                  examLeaveModalOpen = false;
                  renderOverlays();
                },
              },
              icon('close', { size: 18 }),
            ),
          ),
          h(
            'div',
            { className: 'modal-body' },
            h('p', { className: 'exam-modal-desc' }, '退出前会将当前作答、标疑与收藏同步暂存至手机端，之后可在「模拟考试」继续作答。'),
            h(
              'div',
              { className: 'exam-modal-stats' },
              h(
                'div',
                { className: 'exam-modal-stat' },
                h('span', { className: 'exam-modal-stat-value' }, String(stats.answered)),
                h('span', { className: 'exam-modal-stat-label' }, '已答'),
              ),
              h(
                'div',
                { className: `exam-modal-stat${stats.unanswered > 0 ? ' is-warn' : ''}` },
                h('span', { className: 'exam-modal-stat-value' }, String(stats.unanswered)),
                h('span', { className: 'exam-modal-stat-label' }, '未答'),
              ),
              h(
                'div',
                { className: 'exam-modal-stat' },
                h('span', { className: 'exam-modal-stat-value' }, String(stats.flagged)),
                h('span', { className: 'exam-modal-stat-label' }, '标疑'),
              ),
            ),
            h(
              'div',
              { className: 'exam-modal-actions' },
              h(
                'button',
                {
                  type: 'button',
                  className: 'btn btn-secondary',
                  onClick: () => {
                    examLeaveModalOpen = false;
                    renderOverlays();
                  },
                },
                '继续答题',
              ),
              h(
                'button',
                {
                  type: 'button',
                  className: 'btn btn-primary',
                  onClick: () => leaveExamAndSave(),
                },
                '暂存并退出',
              ),
            ),
          ),
        ),
      ),
    );
  }

  if (examSubmitModalOpen && state.route === 'quiz' && state.quiz.mode === 'EXAM') {
    const stats = computeExamModalStats();
    const hasUngradedEssay = stats.ungradedEssayCount > 0;
    overlayRoot.appendChild(
      h(
        'div',
        {
          className: 'modal-backdrop',
          role: 'dialog',
          'aria-modal': 'true',
          'aria-label': '确认交卷',
          onClick: (e) => {
            if (e.target === e.currentTarget) {
              examSubmitModalOpen = false;
              renderOverlays();
            }
          },
        },
        h(
          'div',
          { className: 'modal-card exam-modal' },
          h(
            'div',
            { className: 'modal-header' },
            h('h3', { className: 'modal-title' }, '确认交卷？'),
            h(
              'button',
              {
                type: 'button',
                className: 'icon-btn',
                'aria-label': '取消交卷',
                onClick: () => {
                  examSubmitModalOpen = false;
                  renderOverlays();
                },
              },
              icon('close', { size: 18 }),
            ),
          ),
          h(
            'div',
            { className: 'modal-body' },
            h(
              'div',
              { className: 'exam-modal-stats' },
              h(
                'div',
                { className: 'exam-modal-stat' },
                h('span', { className: 'exam-modal-stat-value' }, String(stats.answered)),
                h('span', { className: 'exam-modal-stat-label' }, '已答'),
              ),
              h(
                'div',
                { className: `exam-modal-stat${stats.unanswered > 0 ? ' is-warn' : ''}` },
                h('span', { className: 'exam-modal-stat-value' }, String(stats.unanswered)),
                h('span', { className: 'exam-modal-stat-label' }, '未答'),
              ),
              h(
                'div',
                { className: 'exam-modal-stat' },
                h('span', { className: 'exam-modal-stat-value' }, String(stats.flagged)),
                h('span', { className: 'exam-modal-stat-label' }, '标疑'),
              ),
              hasUngradedEssay
                ? h(
                    'div',
                    { className: 'exam-modal-stat is-danger' },
                    h('span', { className: 'exam-modal-stat-value' }, String(stats.ungradedEssayCount)),
                    h('span', { className: 'exam-modal-stat-label' }, '待自评简答'),
                  )
                : null,
            ),
            hasUngradedEssay
              ? h(
                  'div',
                  { className: 'exam-modal-warning' },
                  icon('alert', { size: 16 }),
                  h('span', null, `仍有 ${stats.ungradedEssayCount} 道简答题未自评；直接交卷将按系统默认规则计分（0 分）。`),
                  stats.firstUngradedEssayIndex >= 0
                    ? h(
                        'button',
                        {
                          type: 'button',
                          className: 'text-btn',
                          onClick: () => {
                            examSubmitModalOpen = false;
                            renderOverlays();
                            const act = activeQuizHandlers || getQuizActions();
                            act?.goToIndex?.(stats.firstUngradedEssayIndex);
                          },
                        },
                        `前往第 ${stats.firstUngradedEssayIndex + 1} 题`,
                      )
                    : null,
                )
              : (stats.unanswered > 0
                ? h(
                    'div',
                    { className: 'exam-modal-warning' },
                    icon('alert', { size: 16 }),
                    h('span', null, `还有 ${stats.unanswered} 题未作答，交卷后无法继续修改。`),
                  )
                : null),
            h(
              'div',
              { className: 'exam-modal-actions' },
              h(
                'button',
                {
                  type: 'button',
                  className: 'btn btn-secondary',
                  onClick: () => {
                    examSubmitModalOpen = false;
                    renderOverlays();
                  },
                },
                '继续答题',
              ),
              h(
                'button',
                {
                  type: 'button',
                  className: 'btn btn-primary',
                  disabled: Boolean(state.quiz.examSubmitting),
                  onClick: () => executeSubmitExam(false),
                },
                hasUngradedEssay ? '确认直接交卷' : '确认交卷',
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
      const existingFrame = appRoot.querySelector('.app-frame');
      if (existingFrame && !existingFrame.classList.contains('is-quiz-view')) {
        refreshShellChrome();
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
      }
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
  const isExam = isQuizActive && state.quiz.mode === 'EXAM';
  const optList = Array.isArray(q?.options) && q.options.length > 0
    ? q.options
    : (Array.isArray(q?.group?.sharedOptions) ? q.group.sharedOptions : []);
  const hasOptionF = (q?.type === 'SINGLE' || q?.type === 'MULTI') && optList.length >= 6;

  return {
    isAppActive: state.view === 'app',
    isQuizActive,
    isExam,
    canUseAi: canUseAiForCurrentQuizQuestion(),
    hasOptionF,
    isJudgeQuestion: q?.type === 'JUDGE',
    hasLetterOptions: q?.type === 'SINGLE' || q?.type === 'MULTI',
    isAnswered: Boolean(q?.state?.lastAttempt),
    isRecite: !isExam && state.quiz.practiceMode === 'recite',
    hasOverlay: Boolean(
      state.shortcutsOpen
      || state.lightboxImage
      || examLeaveModalOpen
      || examSubmitModalOpen
      || (isMobileViewport() && state.quiz.companionOpenMobile),
    ),
    onEscape: () => {
      if (state.lightboxImage) {
        state.lightboxImage = null;
        renderOverlays();
        return true;
      }
      if (examSubmitModalOpen) {
        examSubmitModalOpen = false;
        renderOverlays();
        return true;
      }
      if (examLeaveModalOpen) {
        examLeaveModalOpen = false;
        renderOverlays();
        return true;
      }
      if (state.shortcutsOpen) {
        state.shortcutsOpen = false;
        renderOverlays();
        return true;
      }
      if (scratchpadCtrl?.isOpen()) {
        scratchpadCtrl.setOpen(false);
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
    onExamSubmitModal: () => {
      if (state.quiz.examConflict) {
        toast('请先解决草稿版本冲突后再交卷', 'error');
        return;
      }
      if (!state.quiz.examSubmitting) {
        examSubmitModalOpen = true;
        renderOverlays();
      }
    },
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
    onPrevInGroup: () => (activeQuizHandlers || getQuizActions())?.prevInGroup?.(),
    onNextInGroup: () => (activeQuizHandlers || getQuizActions())?.nextInGroup?.(),
    onToggleMaterial: () => (activeQuizHandlers || getQuizActions())?.toggleMaterialCollapse?.(),
    onSpace: () => (activeQuizHandlers || getQuizActions())?.handleSpaceShortcut?.(),
    onFavorite: () => (activeQuizHandlers || getQuizActions())?.toggleFavorite?.(),
    onFlag: () => (activeQuizHandlers || getQuizActions())?.toggleFlag?.(),
    onNote: () => openCompanionToTab('note', true),
    onAiTab: () => openCompanionToTab('ai', false),
    onMaster: () => (activeQuizHandlers || getQuizActions())?.toggleMastered?.(),
    onToggleCompanion: () => toggleCompanionOpen(),
    onToggleSidebar: () => handleToggleSidebar(),
    onToggleSheet: () => toggleCompanionOpen(),
  };
});

window.addEventListener('keydown', (event) => {
  if (state.view !== 'app' || state.route !== 'flashcards') return;
  if (state.shortcutsOpen || state.lightboxImage || examLeaveModalOpen || examSubmitModalOpen) return;
  const target = event.target;
  if (
    (event.key === 'Enter' || event.key === ' ' || event.key === 'Spacebar')
    && target instanceof Element
    && target.closest('button, a')
  ) {
    return;
  }
  handleFlashcardsKeydown(event, getPageCtx());
});

window.addEventListener('hashchange', () => {
  if (suppressNextHashChange || state.view !== 'app') return;
  const { route, params } = parseHashRoute();
  currentRouteParams = params;
  if (route === state.route && route !== 'exam-review') return;
  if (route === 'quiz') {
    if (Array.isArray(state.quiz.questions) && state.quiz.questions.length > 0) {
      state.route = 'quiz';
      render();
    } else {
      restoreQuizSessionFromSnapshot().then((ok) => {
        if (!ok) navigateTo('exam');
      });
    }
    return;
  }
  if (state.route === 'quiz') {
    if (state.quiz.mode === 'EXAM' && state.quiz.examDirty && !state.quiz.examConflict) {
      if (examLeavePending) {
        navigateToRouteSilently('quiz', true);
        return;
      }
      examLeavePending = true;
      toast('正在暂存考试进度…', 'info');
      flushExamDraftNow().then((res) => {
        examLeavePending = false;
        if (res.conflict || !res.ok) {
          if (!res.conflict) toast('进度暂存失败，请检查网络连接后重试', 'error');
          navigateToRouteSilently('quiz', true);
          return;
        }
        teardownQuizSession();
        state.route = route;
        render();
        if (route === 'study') refreshSummary();
        else if (route === 'stats') refreshStats(true);
      });
      return;
    }
    teardownQuizSession();
  }
  state.route = route;
  render();
  if (route === 'study') refreshSummary();
  else if (route === 'stats') refreshStats(true);
});

let resizeRafId = null;
window.addEventListener('resize', () => {
  if (resizeRafId !== null) return;
  resizeRafId = window.requestAnimationFrame(() => {
    resizeRafId = null;
    syncQuizViewportLock();
    syncSidebarCollapseUi();
    if (state.view === 'app' && state.route === 'quiz' && quizShellEl) {
      syncCompanionLayoutClasses();
      if (companionCtrl) companionCtrl.update(buildCompanionOptions());
    }
  });
});

window.addEventListener('beforeunload', () => {
  flushQuizSnapshotSave();
  sendExamDraftKeepalive();
});

window.addEventListener('pagehide', () => {
  flushQuizSnapshotSave();
  const act = activeQuizHandlers || (typeof getQuizActions === 'function' ? getQuizActions() : null);
  if (act && typeof act.flushSequenceSync === 'function') {
    act.flushSequenceSync();
  }
  if (state.view === 'app' && state.route === 'quiz') {
    sendExamDraftKeepalive();
    persistQuizSnapshot();
  }
});

document.addEventListener('visibilitychange', () => {
  if (document.visibilityState === 'hidden') {
    flushQuizSnapshotSave();
    const act = activeQuizHandlers || (typeof getQuizActions === 'function' ? getQuizActions() : null);
    if (act && typeof act.flushSequenceSync === 'function') {
      act.flushSequenceSync();
    }
    if (state.view === 'app' && state.route === 'quiz') {
      if (isActiveExam() && state.quiz.examDirty && !state.quiz.examConflict) {
        sendExamDraftKeepalive();
      }
      persistQuizSnapshot();
    }
  } else if (state.view !== 'boot') {
    recordUserActivity();
    checkHeartbeat();
  }
});

/* ── Bootstrap ───────────────────────────────────────────────── */

async function bootstrap() {
  render();
  startHeartbeat();
  const parsed = parseHashRoute();
  const initialRoute = parsed.route;
  currentRouteParams = parsed.params;

  try {
    const status = await api.getAuthStatus();
    bootOffline = false;
    bootErrorMessage = '';
    if (status?.appVersion) state.appVersion = status.appVersion;
    if (!status?.authenticated) {
      state.view = 'pair';
      render();
      return;
    }

    bindAnswerSession(status.sessionScope);
    if (status.preferences) applyServerPreferences(status.preferences);
    state.view = 'app';
    startSyncStream();
    flushOfflineSubmissions();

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
    const initQuery = initialRoute === 'exam-review' && currentRouteParams.get('sessionId')
      ? { sessionId: currentRouteParams.get('sessionId') }
      : null;
    navigateToRouteSilently(initialRoute, true, initQuery);
    render();
    await loadWorkbenchData();
  } catch (err) {
    bootOffline = true;
    bootErrorMessage = err.message || '无法连接手机服务';
    state.connectionStatus = 'disconnected';
    state.connected = false;
    state.view = 'boot';
    render();
  }
}

bootstrap();
