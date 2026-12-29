/**
 * Unified frontend state, domain constants, localStorage preferences,
 * sessionStorage quiz snapshot & AI follow-up threads, Hash routing,
 * safe DOM builder h(), inline SVG icon registry, and safe text highlighter.
 */

const STORAGE_THEME_KEY = 'linti.web.theme';
const STORAGE_FONT_KEY = 'linti.web.fontSize';
const STORAGE_SIDEBAR_COLLAPSED_KEY = 'linti_sidebar_collapsed';
const STORAGE_COMPANION_COLLAPSED_KEY = 'linti_companion_collapsed';
const SESSION_QUIZ_KEY = 'linti.web.quizSnapshot';
const SESSION_AI_PREFIX = 'linti.web.aiThread.';

export const THEMES = ['light', 'paper', 'dark'];
export const THEME_LABELS = {
  light: '清纸',
  paper: '宣纸',
  dark: '炭墨',
};

export const FONT_SIZES = ['sm', 'md', 'lg', 'xl'];
export const FONT_LABELS = {
  sm: '小',
  md: '标准',
  lg: '大',
  xl: '特大',
};
export const FONT_SHORT_LABELS = {
  sm: '小',
  md: '中',
  lg: '大',
  xl: '特',
};

export const ROUTES = ['study', 'bank', 'import', 'flashcards', 'papers', 'wrong', 'collections', 'stats', 'quiz', 'exam', 'exam-result', 'exam-review'];

export const QUESTION_DISPLAY_TYPES = ['SINGLE', 'MULTI', 'X_PAIR', 'JUDGE', 'FILL', 'ESSAY'];
export const TYPE_ORDER = QUESTION_DISPLAY_TYPES;
export const TYPE_LABELS = {
  SINGLE: '单选题',
  MULTI: '多选题',
  X_PAIR: 'X型配对题',
  JUDGE: '判断题',
  FILL: '填空题',
  ESSAY: '简答题',
};
export const TYPE_SHORT_LABELS = {
  SINGLE: '单选',
  MULTI: '多选',
  X_PAIR: 'X型配对',
  JUDGE: '判断',
  FILL: '填空',
  ESSAY: '简答',
};

/**
 * Resolve display type for a question, distinguishing X型配对 (MULTI + SHARED_OPTIONS)
 * from ordinary MULTI and B-type (SINGLE + SHARED_OPTIONS).
 * @param {Record<string, any> | null | undefined} q
 * @returns {'SINGLE' | 'MULTI' | 'X_PAIR' | 'JUDGE' | 'FILL' | 'ESSAY' | string}
 */
export function getQuestionDisplayType(q) {
  if (!q) return 'SINGLE';
  if (q.displayType) return String(q.displayType);
  const groupType = q.group?.type ?? q.group?.groupType;
  if (q.type === 'MULTI' && groupType === 'SHARED_OPTIONS') return 'X_PAIR';
  return q.type || 'SINGLE';
}

export const MODE_LABELS = {
  SEQUENCE: '顺序练习',
  RANDOM: '随机练习',
  CHAPTER: '章节练习',
  TOPIC: '专项练习',
  WRONG: '错题重练',
  FAVORITE: '收藏重练',
  EXAM: '模拟考试',
};

export const MISTAKE_REASONS = [
  { value: 'CARELESS', label: '粗心马虎' },
  { value: 'KNOWLEDGE_GAP', label: '知识盲区' },
  { value: 'MISREAD', label: '审题偏差' },
  { value: 'CONFUSED', label: '选项混淆' },
];

export const MISTAKE_REASON_LABELS = {
  CARELESS: '粗心马虎',
  KNOWLEDGE_GAP: '知识盲区',
  MISREAD: '审题偏差',
  CONFUSED: '选项混淆',
};

export const HIGHLIGHT_COLORS = [
  { value: 'YELLOW', label: '黄', className: 'hl-yellow' },
  { value: 'GREEN', label: '绿', className: 'hl-green' },
  { value: 'BLUE', label: '蓝', className: 'hl-blue' },
];

export const HIGHLIGHT_CLASS_MAP = {
  YELLOW: 'hl-yellow',
  GREEN: 'hl-green',
  BLUE: 'hl-blue',
};

export const AI_FOLLOWUP_PRESETS = [
  {
    id: 'ELIMINATE_OPTIONS',
    label: '逐项排错',
    prompt: '请逐项分析每个选项为什么正确或错误，指出最容易混淆的干扰项。',
  },
  {
    id: 'MNEMONIC',
    label: '助记口诀',
    prompt: '请把本题核心考点提炼成简短好记的助记口诀或记忆技巧。',
  },
  {
    id: 'ANALOGY',
    label: '举一反三',
    prompt: '请围绕本题核心考点举一反三，补充 1～2 个常见变形或易错延伸点。',
  },
];

export const NOTE_QUICK_TAGS = ['#易混点', '#必背口诀', '#高频考点', '#审题陷阱'];

export const ESSAY_PREFIX_PENDING = '[未自评]';
export const ESSAY_PREFIX_CORRECT = '[自评:答对]';
export const ESSAY_PREFIX_WRONG = '[自评:没答对]';

export function escapeHtml(value) {
  return String(value ?? '')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;');
}

export function safeGetStorage(key) {
  try {
    return window.localStorage.getItem(key);
  } catch {
    return null;
  }
}

export function safeSetStorage(key, value) {
  try {
    window.localStorage.setItem(key, value);
  } catch {
    // Ignore storage quota or privacy-mode errors.
  }
}

function safeGetSession(key) {
  try {
    return window.sessionStorage.getItem(key);
  } catch {
    return null;
  }
}

function safeSetSession(key, value) {
  try {
    window.sessionStorage.setItem(key, value);
    return true;
  } catch {
    return false;
  }
}

function safeRemoveSession(key) {
  try {
    window.sessionStorage.removeItem(key);
  } catch {
    // Ignore storage errors.
  }
}

export function loadStoredTheme() {
  const raw = safeGetStorage(STORAGE_THEME_KEY);
  return THEMES.includes(raw) ? raw : null;
}

export function saveTheme(theme) {
  if (!THEMES.includes(theme)) return;
  safeSetStorage(STORAGE_THEME_KEY, theme);
  document.documentElement.setAttribute('data-theme', theme);
  const meta = document.querySelector('meta[name="theme-color"]');
  if (meta) {
    const colors = { light: '#111827', paper: '#272119', dark: '#0B0E14' };
    meta.setAttribute('content', colors[theme] || '#111827');
  }
}

export function loadStoredFontSize() {
  const raw = safeGetStorage(STORAGE_FONT_KEY);
  return FONT_SIZES.includes(raw) ? raw : 'md';
}

export function saveFontSize(fontSize) {
  if (!FONT_SIZES.includes(fontSize)) return;
  safeSetStorage(STORAGE_FONT_KEY, fontSize);
  document.documentElement.setAttribute('data-font', fontSize);
}

export function loadSidebarCollapsed() {
  return safeGetStorage(STORAGE_SIDEBAR_COLLAPSED_KEY) === 'true';
}

export function saveSidebarCollapsed(collapsed) {
  safeSetStorage(STORAGE_SIDEBAR_COLLAPSED_KEY, collapsed ? 'true' : 'false');
}

export function loadCompanionCollapsed() {
  return safeGetStorage(STORAGE_COMPANION_COLLAPSED_KEY) === 'true';
}

export function saveCompanionCollapsed(collapsed) {
  safeSetStorage(STORAGE_COMPANION_COLLAPSED_KEY, collapsed ? 'true' : 'false');
}

export function toggleSidebarCollapsed(targetState = state) {
  const s = targetState || state;
  const next = !s.sidebarCollapsed;
  s.sidebarCollapsed = next;
  saveSidebarCollapsed(next);
  return next;
}

export function toggleCompanionCollapsed(targetState = state) {
  const s = targetState || state;
  const next = !s.companionCollapsed;
  s.companionCollapsed = next;
  if (s.quiz) {
    s.quiz.companionOpenDesktop = !next;
    s.quiz.sheetOpenDesktop = !next;
  }
  saveCompanionCollapsed(next);
  return next;
}

/* ── Hash Routing Helpers ─────────────────────────────────────── */

/**
 * Parse a location.hash string like "#/bank?q=foo" into { route, params }.
 * Defaults to 'study'.
 * @param {string} [hash]
 */
export function parseHashRoute(hash = (typeof window !== 'undefined' ? window.location.hash : '')) {
  const raw = String(hash || '').replace(/^#\/?/, '');
  const qIdx = raw.indexOf('?');
  const pathRaw = (qIdx >= 0 ? raw.slice(0, qIdx) : raw).trim();
  const pathPart = pathRaw.toLowerCase();
  const queryPart = qIdx >= 0 ? raw.slice(qIdx + 1) : '';
  const params = new URLSearchParams(queryPart);

  let route = 'study';
  if (pathPart === 'exam/result' || pathPart === 'exam-result') {
    route = 'exam-result';
  } else if (pathPart.startsWith('exam/review/')) {
    route = 'exam-review';
    const tail = pathRaw.slice('exam/review/'.length).split('/')[0];
    if (tail && !params.has('sessionId')) {
      try {
        params.set('sessionId', decodeURIComponent(tail));
      } catch {
        params.set('sessionId', tail);
      }
    }
  } else if (pathPart === 'exam/review' || pathPart === 'exam-review') {
    route = 'exam-review';
  } else if (ROUTES.includes(pathPart)) {
    route = pathPart;
  }
  return { route, params };
}

/**
 * Navigate using Hash routing without full page reload.
 * @param {string} route
 * @param {boolean} [replace]
 * @param {Record<string, string | number | null | undefined>} [query]
 */
export function navigateToRoute(route, replace = false, query = null) {
  const safeRoute = ROUTES.includes(route) ? route : 'study';
  let nextHash = `#/${safeRoute}`;
  const qs = new URLSearchParams();
  if (safeRoute === 'exam-result') {
    nextHash = '#/exam/result';
  } else if (safeRoute === 'exam-review') {
    const sid = query && query.sessionId !== null && query.sessionId !== undefined && query.sessionId !== ''
      ? String(query.sessionId)
      : '';
    nextHash = sid ? `#/exam/review/${encodeURIComponent(sid)}` : '#/exam/review';
  }
  if (query && typeof query === 'object') {
    for (const [k, v] of Object.entries(query)) {
      if (safeRoute === 'exam-review' && k === 'sessionId') continue;
      if (v !== null && v !== undefined && v !== '') qs.set(k, String(v));
    }
  }
  const str = qs.toString();
  if (str) nextHash += `?${str}`;
  if (typeof window === 'undefined') return;
  if (replace) {
    window.history.replaceState(null, '', nextHash);
  } else if (window.location.hash !== nextHash) {
    window.location.hash = nextHash;
  }
}

/* ── sessionStorage Quiz Snapshot & AI Threads ────────────────── */

function mapOfSetsToObject(map) {
  const out = {};
  if (map instanceof Map) {
    for (const [k, v] of map.entries()) {
      if (v instanceof Set && v.size > 0) {
        out[String(k)] = Array.from(v);
      } else if (Array.isArray(v) && v.length > 0) {
        out[String(k)] = v;
      }
    }
  } else if (map && typeof map === 'object') {
    for (const [k, v] of Object.entries(map)) {
      if (Array.isArray(v) && v.length > 0) out[String(k)] = v;
    }
  }
  return out;
}

function mapOfValuesToObject(map) {
  const out = {};
  if (map instanceof Map) {
    for (const [k, v] of map.entries()) {
      if (v !== undefined && v !== null && v !== '') {
        out[String(k)] = v;
      }
    }
  } else if (map && typeof map === 'object') {
    for (const [k, v] of Object.entries(map)) {
      if (v !== undefined && v !== null && v !== '') {
        out[String(k)] = v;
      }
    }
  }
  return out;
}

let snapshotSaveTimer = null;
let pendingSnapshotRef = null;

/**
 * Save active quiz session metadata & drafts into sessionStorage so F5 restores state.
 * Accepts either a plain snapshot object or a live quiz state object.
 * @param {Record<string, any>} snapshot
 */
export function saveQuizSnapshot(snapshot) {
  if (snapshotSaveTimer !== null && typeof window !== 'undefined') {
    window.clearTimeout(snapshotSaveTimer);
    snapshotSaveTimer = null;
  }
  pendingSnapshotRef = null;
  if (!snapshot || typeof snapshot !== 'object') return;
  const questionIds = Array.isArray(snapshot.questionIds)
    ? snapshot.questionIds.map((id) => Number(id)).filter((id) => Number.isFinite(id) && id > 0)
    : Array.isArray(snapshot.questions)
      ? snapshot.questions.map((q) => Number(q?.id)).filter((id) => Number.isFinite(id) && id > 0)
      : [];
  if (questionIds.length === 0) {
    clearQuizSnapshot();
    return;
  }

  const rawSeed = snapshot.shuffleSeed;
  const normalizedSeed = rawSeed !== undefined && rawSeed !== null && rawSeed !== ''
    ? String(rawSeed)
    : null;
  const rawPracticeSessionId = typeof snapshot.practiceSessionId === 'string' && snapshot.practiceSessionId.trim()
    ? snapshot.practiceSessionId.trim()
    : null;

  const payload = {
    bankId: snapshot.bankId ?? null,
    bankName: String(snapshot.bankName || ''),
    mode: String(snapshot.mode || 'SEQUENCE'),
    practiceSessionId: rawPracticeSessionId,
    shuffleOptions: Boolean(snapshot.shuffleOptions),
    shuffleSeed: normalizedSeed,
    roundStartedAt: Number(snapshot.roundStartedAt || 0),
    questionIds,
    currentIndex: Math.max(0, Math.min(questionIds.length - 1, Number(snapshot.currentIndex || 0))),
    practiceMode: snapshot.practiceMode === 'recite' ? 'recite' : 'answer',
    blindRecite: Boolean(snapshot.blindRecite),
    activePanelTab: ['sheet', 'ai', 'note'].includes(snapshot.activePanelTab)
      ? snapshot.activePanelTab
      : 'sheet',
    eliminated: mapOfSetsToObject(snapshot.eliminated ?? snapshot.eliminatedByQuestion),
    multiDraft: mapOfSetsToObject(snapshot.multiDraft ?? snapshot.multiDraftByQuestion),
    fillDraft: mapOfValuesToObject(snapshot.fillDraft ?? snapshot.fillDraftByQuestion),
    essayDraft: mapOfValuesToObject(snapshot.essayDraft ?? snapshot.essayDraftByQuestion),
    essayRevealed: snapshot.essayRevealed instanceof Set
      ? Array.from(snapshot.essayRevealed)
      : snapshot.essayRevealedByQuestion instanceof Set
        ? Array.from(snapshot.essayRevealedByQuestion)
        : Array.isArray(snapshot.essayRevealed)
          ? snapshot.essayRevealed
          : [],
    groupCollapsed: snapshot.groupCollapsed instanceof Set
      ? Array.from(snapshot.groupCollapsed)
      : snapshot.groupCollapsedById instanceof Set
        ? Array.from(snapshot.groupCollapsedById)
        : Array.isArray(snapshot.groupCollapsed)
          ? snapshot.groupCollapsed
          : [],
    savedAt: Date.now(),
  };

  safeSetSession(SESSION_QUIZ_KEY, JSON.stringify(payload));
}

/**
 * Debounced snapshot save for high-frequency text inputs (FILL / ESSAY).
 * @param {Record<string, any>} snapshot
 * @param {number} [delayMs]
 */
export function scheduleQuizSnapshotSave(snapshot, delayMs = 300) {
  pendingSnapshotRef = snapshot;
  if (typeof window === 'undefined') {
    saveQuizSnapshot(snapshot);
    return;
  }
  if (snapshotSaveTimer !== null) {
    window.clearTimeout(snapshotSaveTimer);
  }
  snapshotSaveTimer = window.setTimeout(() => {
    snapshotSaveTimer = null;
    const target = pendingSnapshotRef;
    pendingSnapshotRef = null;
    if (target) saveQuizSnapshot(target);
  }, delayMs);
}

/**
 * Flush any pending debounced snapshot save immediately.
 */
export function flushQuizSnapshotSave() {
  if (snapshotSaveTimer !== null && typeof window !== 'undefined') {
    window.clearTimeout(snapshotSaveTimer);
    snapshotSaveTimer = null;
  }
  const target = pendingSnapshotRef;
  pendingSnapshotRef = null;
  if (target) saveQuizSnapshot(target);
}

/**
 * Load quiz session snapshot from sessionStorage.
 * @returns {Record<string, any> | null}
 */
export function loadQuizSnapshot() {
  const raw = safeGetSession(SESSION_QUIZ_KEY);
  if (!raw) return null;
  try {
    const parsed = JSON.parse(raw);
    if (!parsed || typeof parsed !== 'object') return null;
    if (!Array.isArray(parsed.questionIds) || parsed.questionIds.length === 0) return null;
    const questionIds = parsed.questionIds
      .map((id) => Number(id))
      .filter((id) => Number.isFinite(id) && id > 0);
    if (questionIds.length === 0) return null;
    return {
      bankId: parsed.bankId ?? null,
      bankName: String(parsed.bankName || ''),
      mode: String(parsed.mode || 'SEQUENCE'),
      practiceSessionId: typeof parsed.practiceSessionId === 'string' && parsed.practiceSessionId.trim()
        ? parsed.practiceSessionId.trim()
        : null,
      shuffleOptions: Boolean(parsed.shuffleOptions),
      shuffleSeed: parsed.shuffleSeed !== undefined && parsed.shuffleSeed !== null && parsed.shuffleSeed !== ''
        ? String(parsed.shuffleSeed)
        : null,
      roundStartedAt: Number(parsed.roundStartedAt || 0),
      questionIds,
      currentIndex: Math.max(0, Math.min(questionIds.length - 1, Number(parsed.currentIndex || 0))),
      practiceMode: parsed.practiceMode === 'recite' ? 'recite' : 'answer',
      blindRecite: Boolean(parsed.blindRecite),
      activePanelTab: ['sheet', 'ai', 'note'].includes(parsed.activePanelTab)
        ? parsed.activePanelTab
        : 'sheet',
      eliminated: parsed.eliminated && typeof parsed.eliminated === 'object' ? parsed.eliminated : {},
      multiDraft: parsed.multiDraft && typeof parsed.multiDraft === 'object' ? parsed.multiDraft : {},
      fillDraft: parsed.fillDraft && typeof parsed.fillDraft === 'object' ? parsed.fillDraft : {},
      essayDraft: parsed.essayDraft && typeof parsed.essayDraft === 'object' ? parsed.essayDraft : {},
      essayRevealed: Array.isArray(parsed.essayRevealed) ? parsed.essayRevealed : [],
      groupCollapsed: Array.isArray(parsed.groupCollapsed) ? parsed.groupCollapsed : [],
      savedAt: Number(parsed.savedAt || 0),
    };
  } catch {
    return null;
  }
}

export function clearQuizSnapshot() {
  if (snapshotSaveTimer !== null && typeof window !== 'undefined') {
    window.clearTimeout(snapshotSaveTimer);
    snapshotSaveTimer = null;
  }
  pendingSnapshotRef = null;
  safeRemoveSession(SESSION_QUIZ_KEY);
}

/**
 * Retrieve persisted AI follow-up messages for a questionId from sessionStorage.
 * @param {number | string} questionId
 * @returns {Array<{ role: string, content: string, presetLabel?: string | null, createdAt?: number }>}
 */
export function getAiThread(questionId) {
  if (questionId === null || questionId === undefined || questionId === '') return [];
  const raw = safeGetSession(`${SESSION_AI_PREFIX}${String(questionId)}`);
  if (!raw) return [];
  try {
    const parsed = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    return parsed
      .filter((m) => m && typeof m === 'object' && typeof m.content === 'string')
      .map((m) => ({
        role: m.role === 'ASSISTANT' ? 'ASSISTANT' : 'USER',
        content: m.content,
        presetLabel: typeof m.presetLabel === 'string' ? m.presetLabel : null,
        createdAt: Number(m.createdAt || 0),
      }));
  } catch {
    return [];
  }
}

/**
 * Persist AI follow-up messages for a questionId into sessionStorage.
 * @param {number | string} questionId
 * @param {Array<{ role: string, content: string, presetLabel?: string | null, createdAt?: number }>} messages
 */
export function saveAiThread(questionId, messages) {
  if (questionId === null || questionId === undefined || questionId === '') return;
  if (!Array.isArray(messages) || messages.length === 0) {
    safeRemoveSession(`${SESSION_AI_PREFIX}${String(questionId)}`);
    return;
  }
  const normalized = messages
    .filter((m) => m && typeof m === 'object' && typeof m.content === 'string')
    .slice(-40)
    .map((m) => ({
      role: m.role === 'ASSISTANT' ? 'ASSISTANT' : 'USER',
      content: m.content,
      presetLabel: typeof m.presetLabel === 'string' ? m.presetLabel : null,
      createdAt: Number(m.createdAt || Date.now()),
    }));
  safeSetSession(`${SESSION_AI_PREFIX}${String(questionId)}`, JSON.stringify(normalized));
}

export function clearAiThread(questionId) {
  if (questionId === null || questionId === undefined || questionId === '') return;
  safeRemoveSession(`${SESSION_AI_PREFIX}${String(questionId)}`);
}

/* ── Domain Formatting Helpers ────────────────────────────────── */

export function stripEssayPrefix(raw) {
  const text = String(raw ?? '');
  if (text.startsWith(ESSAY_PREFIX_PENDING)) return text.slice(ESSAY_PREFIX_PENDING.length);
  if (text.startsWith(ESSAY_PREFIX_CORRECT)) return text.slice(ESSAY_PREFIX_CORRECT.length);
  if (text.startsWith(ESSAY_PREFIX_WRONG)) return text.slice(ESSAY_PREFIX_WRONG.length);
  return text;
}

export function encodeEssayAnswer(text, isCorrect) {
  return (isCorrect ? ESSAY_PREFIX_CORRECT : ESSAY_PREFIX_WRONG) + String(text ?? '');
}

const JUDGE_FALSE_EXACT = new Set([
  '错误', '错', '×', 'x', 'f', 'false', '否', '不正确', '非正确', '不对', '不准确', '有误',
]);
const JUDGE_TRUE_EXACT = new Set([
  '正确', '对', '√', 't', 'true', '是',
]);
const JUDGE_FALSE_SUBSTRINGS = [
  '不正确', '非正确', '不完全正确', '不准确', '错误', '不对', '有误',
];

export function normalizeJudgeValue(raw) {
  if (raw === null || raw === undefined) return '';
  const value = String(raw)
    .normalize('NFKC')
    .trim()
    .toLowerCase()
    .replace(/^[。.!！;；\s]+|[。.!！;；\s]+$/g, '');
  if (!value) return '';
  if (JUDGE_FALSE_EXACT.has(value)) return 'false';
  if (JUDGE_TRUE_EXACT.has(value)) return 'true';
  if (JUDGE_FALSE_SUBSTRINGS.some((token) => value.includes(token))) return 'false';
  if (value.includes('正确')) return 'true';
  return '';
}

export function normalizeLetters(raw) {
  if (raw === null || raw === undefined) return '';
  return String(raw)
    .normalize('NFKC')
    .toUpperCase()
    .replace(/[^A-Z]/g, '')
    .split('')
    .filter((ch, idx, arr) => arr.indexOf(ch) === idx)
    .sort()
    .join('');
}

function normalizeFillPart(raw) {
  return String(raw ?? '')
    .normalize('NFKC')
    .trim()
    .toLowerCase()
    .replace(/\s+/g, ' ')
    .trim();
}

function splitFillParts(raw) {
  const parts = String(raw ?? '').split(/[；;\n]/);
  while (parts.length > 0 && parts[parts.length - 1].trim() === '') {
    parts.pop();
  }
  return parts;
}

/**
 * Shared local grader for practice preview / exam instant feedback & draft hydration.
 * Mirrors Kotlin AnswerNormalizer.kt / Grader.kt behavior including NFKC normalization.
 * @param {Record<string, any> | null | undefined} question
 * @param {string | null | undefined} rawAnswer
 * @returns {boolean}
 */
export function gradeQuestionLocally(question, rawAnswer) {
  if (!question) return false;
  const type = question.type;
  const correctRaw = String(question.answer ?? '');
  const userRaw = String(rawAnswer ?? '');

  if (type === 'JUDGE') {
    const c = normalizeJudgeValue(correctRaw);
    const u = normalizeJudgeValue(userRaw);
    return Boolean(c && u && c === u);
  }
  if (type === 'SINGLE' || type === 'MULTI') {
    const expected = normalizeLetters(correctRaw);
    const actual = normalizeLetters(userRaw);
    return Boolean(expected && actual && actual === expected);
  }
  if (type === 'ESSAY') {
    if (userRaw.startsWith(ESSAY_PREFIX_CORRECT)) return true;
    if (userRaw.startsWith(ESSAY_PREFIX_WRONG)) return false;
    return false;
  }
  if (type === 'FILL') {
    const acceptedBlanks = Array.isArray(question.acceptedAnswers) ? question.acceptedAnswers : [];
    if (acceptedBlanks.length === 0) {
      const expected = normalizeFillPart(correctRaw);
      return Boolean(expected) && normalizeFillPart(userRaw) === expected;
    }

    const parts = acceptedBlanks.length === 1
      ? [userRaw]
      : splitFillParts(userRaw);
    if (parts.length !== acceptedBlanks.length) return false;
    return acceptedBlanks.every((entry, idx) => {
      const alts = Array.isArray(entry) ? entry : [entry];
      const normalized = normalizeFillPart(parts[idx]);
      return Boolean(normalized) && alts.some((alt) => normalizeFillPart(alt) === normalized);
    });
  }
  return userRaw.trim() !== '' && userRaw.trim() === correctRaw.trim();
}

export function formatAnswerDisplay(question, rawAnswer) {
  if (rawAnswer === null || rawAnswer === undefined) return '';
  const type = question?.type || 'SINGLE';
  const raw = String(rawAnswer);
  if (type === 'JUDGE') {
    const j = normalizeJudgeValue(raw);
    if (j === 'true') return '正确';
    if (j === 'false') return '错误';
    return raw;
  }
  if (type === 'ESSAY') {
    return stripEssayPrefix(raw).trim()
      || (raw.startsWith(ESSAY_PREFIX_CORRECT)
        ? '自评：答对'
        : raw.startsWith(ESSAY_PREFIX_WRONG)
          ? '自评：需加强'
          : '');
  }
  if (type === 'FILL' && Array.isArray(question?.acceptedAnswers) && question.acceptedAnswers.length > 1) {
    return raw.replaceAll(';', ' ； ').replaceAll('\n', ' ； ');
  }
  return raw;
}

export function formatScore(value) {
  const num = Number(value);
  if (!Number.isFinite(num)) return '—';
  const rounded = Math.round(num * 10) / 10;
  return Number.isInteger(rounded) ? String(rounded) : rounded.toFixed(1).replace(/\.0$/, '');
}

export function formatDurationText(seconds) {
  const total = Number(seconds);
  if (!Number.isFinite(total) || total < 0) return '—';
  const secs = Math.floor(total);
  const h = Math.floor(secs / 3600);
  const m = Math.floor((secs % 3600) / 60);
  const s = secs % 60;
  if (h > 0) return `${h}时${m}分${s}秒`;
  if (m > 0) return `${m}分${String(s).padStart(2, '0')}秒`;
  return `${s}秒`;
}

export function isQuestionFlagged(questionId, flaggedIds) {
  if (!flaggedIds || questionId === null || questionId === undefined) return false;
  if (flaggedIds instanceof Set) {
    return flaggedIds.has(questionId) || flaggedIds.has(Number(questionId)) || flaggedIds.has(String(questionId));
  }
  if (Array.isArray(flaggedIds)) {
    return flaggedIds.some((id) => String(id) === String(questionId));
  }
  return false;
}

export function formatShortDate(value) {
  if (typeof value === 'string' && /^\d{4}-\d{1,2}-\d{1,2}$/.test(value.trim())) {
    const parts = value.trim().split('-');
    return `${Number(parts[1])}/${Number(parts[2])}`;
  }
  const num = Number(value);
  if (!Number.isFinite(num) || num <= 0) return typeof value === 'string' ? value : '';
  try {
    const d = new Date(num);
    return `${d.getMonth() + 1}/${d.getDate()}`;
  } catch {
    return '';
  }
}

/* ── Safe DOM Utilities ───────────────────────────────────────── */

/**
 * Create a DOM node safely. String children are always appended as text nodes.
 * @param {string} tag
 * @param {Record<string, any> | null} [props]
 * @param {...(Node | string | number | null | undefined | false)} children
 * @returns {HTMLElement}
 */
export function h(tag, props = null, ...children) {
  const el = document.createElement(tag);
  if (props) {
    for (const [key, value] of Object.entries(props)) {
      if (value === null || value === undefined) continue;
      if (value === false && !['checked', 'disabled', 'selected', 'open', 'hidden'].includes(key)) continue;
      if (key === 'className') {
        el.className = String(value);
      } else if (key === 'dataset' && typeof value === 'object') {
        for (const [dk, dv] of Object.entries(value)) {
          if (dv !== undefined && dv !== null) {
            el.dataset[dk] = String(dv);
          }
        }
      } else if (key === 'style' && typeof value === 'object') {
        Object.assign(el.style, value);
      } else if (key.startsWith('on') && typeof value === 'function') {
        const eventName = key.slice(2).toLowerCase();
        el.addEventListener(eventName, value);
        if (!Array.isArray(el._lintiListeners)) el._lintiListeners = [];
        el._lintiListeners.push([eventName, value]);
      } else if (key === 'textContent') {
        el.textContent = String(value);
      } else if (key === 'checked' || key === 'disabled' || key === 'selected' || key === 'open' || key === 'hidden') {
        el[key] = Boolean(value);
        if (key === 'checked') el._lintiChecked = Boolean(value);
      } else if (key === 'value') {
        el.value = String(value);
        el._lintiValue = String(value);
      } else {
        el.setAttribute(key, value === true ? '' : String(value));
      }
    }
  }
  appendChildren(el, children);
  return el;
}

export function appendChildren(parent, children) {
  for (const child of children) {
    if (child === null || child === undefined || child === false) continue;
    if (Array.isArray(child)) {
      appendChildren(parent, child);
    } else if (child instanceof Node) {
      parent.appendChild(child);
    } else {
      parent.appendChild(document.createTextNode(String(child)));
    }
  }
}

export function clearChildren(el) {
  while (el.firstChild) el.removeChild(el.firstChild);
}

/**
 * Pure DOM safe text renderer supporting both user HighlightSpan ranges
 * (UTF-16 code units matching JS String indices) and multi-keyword search highlighting.
 * @param {string} text
 * @param {Array<{ start: number, end: number, color: string }>} [highlights]
 * @param {string} [keyword]
 * @returns {DocumentFragment}
 */
export function renderHighlightedText(text, highlights = [], keyword = '') {
  const frag = document.createDocumentFragment();
  const str = String(text ?? '');
  if (!str) return frag;

  const len = str.length;
  /** @type {Array<{ start: number, end: number, type: 'hl' | 'kw', color?: string }>} */
  const ranges = [];

  if (Array.isArray(highlights)) {
    for (const span of highlights) {
      if (!span || typeof span !== 'object') continue;
      const start = Math.max(0, Math.min(len, Number(span.start)));
      const end = Math.max(0, Math.min(len, Number(span.end)));
      const colorName = String(span.color || '').toUpperCase();
      const color = HIGHLIGHT_CLASS_MAP[colorName] || '';
      if (Number.isFinite(start) && Number.isFinite(end) && end > start && color) {
        ranges.push({ start, end, type: 'hl', color, origStart: Number(span.start), origEnd: Number(span.end), colorName });
      }
    }
  }

  const kwStr = String(keyword || '').trim();
  if (kwStr) {
    const terms = Array.from(new Set(kwStr.split(/\s+/).filter(Boolean)));
    const lower = str.toLowerCase();
    for (const term of terms) {
      const needle = term.toLowerCase();
      if (!needle) continue;
      let from = 0;
      while (from < len) {
        const idx = lower.indexOf(needle, from);
        if (idx === -1) break;
        ranges.push({ start: idx, end: idx + needle.length, type: 'kw' });
        from = idx + needle.length;
      }
    }
  }

  if (ranges.length === 0) {
    frag.appendChild(document.createTextNode(str));
    return frag;
  }

  const points = new Set([0, len]);
  for (const r of ranges) {
    points.add(r.start);
    points.add(r.end);
  }
  const sorted = Array.from(points).sort((a, b) => a - b);

  for (let i = 0; i < sorted.length - 1; i += 1) {
    const a = sorted[i];
    const b = sorted[i + 1];
    if (b <= a) continue;
    const chunk = str.slice(a, b);
    let hlClass = '';
    let hlSpan = null;
    let hasKw = false;
    for (const r of ranges) {
      if (r.start <= a && r.end >= b) {
        if (r.type === 'hl') {
          hlClass = r.color;
          hlSpan = r;
        }
        if (r.type === 'kw') hasKw = true;
      }
    }
    if (!hlClass && !hasKw) {
      frag.appendChild(document.createTextNode(chunk));
    } else {
      const classes = [];
      if (hlClass) classes.push(hlClass);
      if (hasKw) classes.push('kw-hit');
      const mark = document.createElement('mark');
      mark.className = classes.join(' ');
      if (hlSpan) {
        mark.dataset.hlStart = String(hlSpan.origStart);
        mark.dataset.hlEnd = String(hlSpan.origEnd);
        mark.dataset.hlColor = String(hlSpan.colorName || '');
      }
      mark.textContent = chunk;
      frag.appendChild(mark);
    }
  }
  return frag;
}

/* ── Static Inline SVG Icon Registry ──────────────────────────── */

const SVG_NS = 'http://www.w3.org/2000/svg';

/** Static, hardcoded Lucide-style stroke icon paths. Never accepts user input. */
const ICON_PATHS = {
  back: [['path', { d: 'M15 18l-6-6 6-6' }]],
  next: [['path', { d: 'M9 18l6-6-6-6' }]],
  arrowRight: [['line', { x1: '5', y1: '12', x2: '19', y2: '12' }], ['polyline', { points: '12 5 19 12 12 19' }]],
  check: [['path', { d: 'M20 6L9 17l-5-5' }]],
  close: [['path', { d: 'M18 6L6 18' }], ['path', { d: 'M6 6l12 12' }]],
  star: [['polygon', { points: '12 2 15.09 8.26 22 9.27 17 14.14 18.18 21.02 12 17.77 5.82 21.02 7 14.14 2 9.27 8.91 8.26 12 2' }]],
  bookmark: [['path', { d: 'M19 21l-7-5-7 5V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2z' }]],
  note: [['path', { d: 'M12 20h9' }], ['path', { d: 'M16.5 3.5a2.12 2.12 0 1 1 3 3L7 19l-4 1 1-4Z' }]],
  edit: [['path', { d: 'M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7' }], ['path', { d: 'M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z' }]],
  slash: [['circle', { cx: '12', cy: '12', r: '9' }], ['path', { d: 'M5.6 5.6l12.8 12.8' }]],
  grid: [['rect', { x: '3', y: '3', width: '7', height: '7', rx: '1.5' }], ['rect', { x: '14', y: '3', width: '7', height: '7', rx: '1.5' }], ['rect', { x: '14', y: '14', width: '7', height: '7', rx: '1.5' }], ['rect', { x: '3', y: '14', width: '7', height: '7', rx: '1.5' }]],
  book: [['path', { d: 'M2 3h6a4 4 0 0 1 4 4v14a3 3 0 0 0-3-3H2z' }], ['path', { d: 'M22 3h-6a4 4 0 0 0-4 4v14a3 3 0 0 1 3-3h7z' }]],
  paper: [['path', { d: 'M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z' }], ['path', { d: 'M14 2v6h6' }], ['path', { d: 'M8 13h8M8 17h5' }]],
  shuffle: [['polyline', { points: '16 3 21 3 21 8' }], ['line', { x1: '4', y1: '20', x2: '21', y2: '3' }], ['polyline', { points: '21 16 21 21 16 21' }], ['line', { x1: '15', y1: '15', x2: '21', y2: '21' }], ['line', { x1: '4', y1: '4', x2: '9', y2: '9' }]],
  layers: [['polygon', { points: '12 2 2 7 12 12 22 7 12 2' }], ['polyline', { points: '2 17 12 22 22 17' }], ['polyline', { points: '2 12 12 17 22 12' }]],
  target: [['circle', { cx: '12', cy: '12', r: '9' }], ['circle', { cx: '12', cy: '12', r: '5' }], ['circle', { cx: '12', cy: '12', r: '1.5' }]],
  alert: [['circle', { cx: '12', cy: '12', r: '9' }], ['line', { x1: '12', y1: '8', x2: '12', y2: '12' }], ['line', { x1: '12', y1: '16', x2: '12.01', y2: '16' }]],
  logout: [['path', { d: 'M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4' }], ['polyline', { points: '16 17 21 12 16 7' }], ['line', { x1: '21', y1: '12', x2: '9', y2: '12' }]],
  keyboard: [['rect', { x: '2', y: '5', width: '20', height: '14', rx: '2' }], ['path', { d: 'M6 9h.01M10 9h.01M14 9h.01M18 9h.01M7 13h.01M17 13h.01M9 15h6' }]],
  play: [['polygon', { points: '6 4 20 12 6 20 6 4' }]],
  eye: [['path', { d: 'M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7-10-7-10-7Z' }], ['circle', { cx: '12', cy: '12', r: '3' }]],
  eyeOff: [['path', { d: 'M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94' }], ['path', { d: 'M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19' }], ['line', { x1: '1', y1: '1', x2: '23', y2: '23' }]],
  scissors: [['circle', { cx: '6', cy: '6', r: '3' }], ['circle', { cx: '6', cy: '18', r: '3' }], ['line', { x1: '20', y1: '4', x2: '8.12', y2: '15.88' }], ['line', { x1: '14.47', y1: '14.48', x2: '20', y2: '20' }], ['line', { x1: '8.12', y1: '8.12', x2: '12', y2: '12' }]],
  wifiOff: [['line', { x1: '2', y1: '2', x2: '22', y2: '22' }], ['path', { d: 'M8.5 16.5a5 5 0 0 1 7 0' }], ['path', { d: 'M5 12.859a10 10 0 0 1 5.17-2.69' }], ['path', { d: 'M19 12.859a10 10 0 0 0-2.007-1.523' }], ['path', { d: 'M2 8.82a15 15 0 0 1 4.177-2.643' }], ['path', { d: 'M22 8.82a15 15 0 0 0-11.288-3.764' }], ['line', { x1: '12', y1: '20', x2: '12.01', y2: '20' }]],
  chevronDown: [['path', { d: 'M6 9l6 6 6-6' }]],
  lock: [['rect', { x: '3', y: '11', width: '18', height: '11', rx: '2' }], ['path', { d: 'M7 11V7a5 5 0 0 1 10 0v4' }]],
  refresh: [['path', { d: 'M21 12a9 9 0 1 1-2.64-6.36' }], ['polyline', { points: '21 3 21 9 15 9' }]],
  rotateCcw: [['polyline', { points: '1 4 1 10 7 10' }], ['path', { d: 'M3.51 15a9 9 0 1 0 2.13-9.36L1 10' }]],
  zoomIn: [['circle', { cx: '11', cy: '11', r: '7' }], ['line', { x1: '21', y1: '21', x2: '16.65', y2: '16.65' }], ['line', { x1: '11', y1: '8', x2: '11', y2: '14' }], ['line', { x1: '8', y1: '11', x2: '14', y2: '11' }]],
  zoomOut: [['circle', { cx: '11', cy: '11', r: '7' }], ['line', { x1: '21', y1: '21', x2: '16.65', y2: '16.65' }], ['line', { x1: '8', y1: '11', x2: '14', y2: '11' }]],
  plus: [['line', { x1: '12', y1: '5', x2: '12', y2: '19' }], ['line', { x1: '5', y1: '12', x2: '19', y2: '12' }]],
  listOrdered: [['line', { x1: '10', y1: '6', x2: '21', y2: '6' }], ['line', { x1: '10', y1: '12', x2: '21', y2: '12' }], ['line', { x1: '10', y1: '18', x2: '21', y2: '18' }], ['path', { d: 'M4 6h1v4' }], ['path', { d: 'M4 10h2' }], ['path', { d: 'M6 18H4c0-1 2-2 2-3s-1-1.5-2-1' }]],
  checkCircle: [['circle', { cx: '12', cy: '12', r: '9' }], ['path', { d: 'M9 12l2 2 4-4' }]],
  xCircle: [['circle', { cx: '12', cy: '12', r: '9' }], ['path', { d: 'M15 9l-6 6M9 9l6 6' }]],
  sidebar: [['rect', { x: '3', y: '3', width: '18', height: '18', rx: '2' }], ['line', { x1: '15', y1: '3', x2: '15', y2: '21' }]],
  panelLeft: [['rect', { x: '3', y: '3', width: '18', height: '18', rx: '2' }], ['line', { x1: '9', y1: '3', x2: '9', y2: '21' }]],
  panelRight: [['rect', { x: '3', y: '3', width: '18', height: '18', rx: '2' }], ['line', { x1: '15', y1: '3', x2: '15', y2: '21' }]],
  search: [['circle', { cx: '11', cy: '11', r: '7' }], ['line', { x1: '21', y1: '21', x2: '16.65', y2: '16.65' }]],
  sparkles: [['path', { d: 'M12 3l1.9 5.8a2 2 0 0 0 1.3 1.3L21 12l-5.8 1.9a2 2 0 0 0-1.3 1.3L12 21l-1.9-5.8a2 2 0 0 0-1.3-1.3L3 12l5.8-1.9a2 2 0 0 0 1.3-1.3L12 3z' }]],
  highlight: [['path', { d: 'M9 11l-6 6v3h9l3-3' }], ['path', { d: 'M22 12l-4.6 4.6a2 2 0 0 1-2.8 0l-5.2-5.2a2 2 0 0 1 0-2.8L14 4' }]],
  eraser: [['path', { d: 'M20 20H7L3 16a2 2 0 0 1 0-2.8L13.2 3a2 2 0 0 1 2.8 0L21 8a2 2 0 0 1 0 2.8L11.8 20' }], ['path', { d: 'M6 11l7 7' }]],
  settings: [['circle', { cx: '12', cy: '12', r: '3' }], ['path', { d: 'M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09a1.65 1.65 0 0 0-1-1.51 1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09a1.65 1.65 0 0 0 1.51-1 1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33h.01a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82v.01a1.65 1.65 0 0 0 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z' }]],
  sliders: [['line', { x1: '4', y1: '21', x2: '4', y2: '14' }], ['line', { x1: '4', y1: '10', x2: '4', y2: '3' }], ['line', { x1: '12', y1: '21', x2: '12', y2: '12' }], ['line', { x1: '12', y1: '8', x2: '12', y2: '3' }], ['line', { x1: '20', y1: '21', x2: '20', y2: '16' }], ['line', { x1: '20', y1: '12', x2: '20', y2: '3' }], ['line', { x1: '1', y1: '14', x2: '7', y2: '14' }], ['line', { x1: '9', y1: '8', x2: '15', y2: '8' }], ['line', { x1: '17', y1: '16', x2: '23', y2: '16' }]],
  trash: [['polyline', { points: '3 6 5 6 21 6' }], ['path', { d: 'M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6' }], ['path', { d: 'M10 11v6M14 11v6' }], ['path', { d: 'M9 6V4a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v2' }]],
  copy: [['rect', { x: '9', y: '9', width: '13', height: '13', rx: '2', ry: '2' }], ['path', { d: 'M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1' }]],
  send: [['line', { x1: '22', y1: '2', x2: '11', y2: '13' }], ['polygon', { points: '22 2 15 22 11 13 2 9 22 2' }]],
  home: [['path', { d: 'M3 9l9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z' }], ['polyline', { points: '9 22 9 12 15 12 15 22' }]],
  flame: [['path', { d: 'M8.5 14.5A2.5 2.5 0 0 0 11 12c0-1.38-.5-2-1-3-1.072-2.143-.224-4.054 2-6 .5 2.5 2 4.9 4 6.5 2 1.6 3 3.5 3 5.5a7 7 0 1 1-14 0c0-1.153.433-2.294 1-3a2.5 2.5 0 0 0 2.5 2.5z' }]],
  clock: [['circle', { cx: '12', cy: '12', r: '9' }], ['polyline', { points: '12 7 12 12 15 15' }]],
  checkSquare: [['polyline', { points: '9 11 12 14 22 4' }], ['path', { d: 'M21 12v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h11' }]],
  info: [['circle', { cx: '12', cy: '12', r: '9' }], ['line', { x1: '12', y1: '16', x2: '12', y2: '12' }], ['line', { x1: '12', y1: '8', x2: '12.01', y2: '8' }]],
  tag: [['path', { d: 'M20.59 13.41l-7.17 7.17a2 2 0 0 1-2.83 0L2 12V2h10l8.59 8.59a2 2 0 0 1 0 2.82z' }], ['line', { x1: '7', y1: '7', x2: '7.01', y2: '7' }]],
  flag: [['path', { d: 'M4 15s1-1 4-1 5 2 8 2 4-1 4-1V3s-1 1-4 1-5-2-8-2-4 1-4 1z' }], ['line', { x1: '4', y1: '22', x2: '4', y2: '15' }]],
  award: [['circle', { cx: '12', cy: '8', r: '6' }], ['path', { d: 'M15.477 12.89L17 22l-5-3-5 3 1.523-9.11' }]],
  fileText: [['path', { d: 'M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z' }], ['polyline', { points: '14 2 14 8 20 8' }], ['line', { x1: '16', y1: '13', x2: '8', y2: '13' }], ['line', { x1: '16', y1: '17', x2: '8', y2: '17' }], ['line', { x1: '10', y1: '9', x2: '8', y2: '9' }]],
  clipboardCheck: [['rect', { x: '8', y: '2', width: '8', height: '4', rx: '1', ry: '1' }], ['path', { d: 'M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2' }], ['path', { d: 'M9 14l2 2 4-4' }]],
  timer: [['line', { x1: '10', y1: '2', x2: '14', y2: '2' }], ['line', { x1: '12', y1: '14', x2: '15', y2: '11' }], ['circle', { cx: '12', cy: '14', r: '8' }]],
  history: [['path', { d: 'M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8' }], ['path', { d: 'M3 3v5h5' }], ['polyline', { points: '12 7 12 12 15 15' }]],
  barChart: [['line', { x1: '18', y1: '20', x2: '18', y2: '10' }], ['line', { x1: '12', y1: '20', x2: '12', y2: '4' }], ['line', { x1: '6', y1: '20', x2: '6', y2: '14' }]],
  penTool: [['path', { d: 'M12 19l7-7 3 3-7 7-3-3z' }], ['path', { d: 'M18 13l-1.5-7.5L2 2l3.5 14.5L13 18l5-5z' }], ['path', { d: 'M2 2l7.586 7.586' }], ['circle', { cx: '11', cy: '11', r: '2' }]],
};

/**
 * Create an inline SVG icon element from the static registry.
 * @param {string} name
 * @param {{ size?: number, filled?: boolean, className?: string }} [options]
 */
export function icon(name, options = {}) {
  const { size = 18, filled = false, className = '' } = options;
  const svg = document.createElementNS(SVG_NS, 'svg');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('width', String(size));
  svg.setAttribute('height', String(size));
  svg.setAttribute('fill', filled ? 'currentColor' : 'none');
  svg.setAttribute('stroke', 'currentColor');
  svg.setAttribute('stroke-width', '2');
  svg.setAttribute('stroke-linecap', 'round');
  svg.setAttribute('stroke-linejoin', 'round');
  svg.setAttribute('aria-hidden', 'true');
  if (className) svg.setAttribute('class', className);

  const shapes = ICON_PATHS[name] || [];
  for (const [shapeTag, attrs] of shapes) {
    const el = document.createElementNS(SVG_NS, shapeTag);
    for (const [k, v] of Object.entries(attrs)) {
      el.setAttribute(k, v);
    }
    svg.appendChild(el);
  }
  return svg;
}

export function createInitialState() {
  const savedTheme = loadStoredTheme();
  const savedFont = loadStoredFontSize();
  const savedSidebarCollapsed = loadSidebarCollapsed();
  const savedCompanionCollapsed = loadCompanionCollapsed();
  return {
    view: 'boot', // 'boot' | 'pair' | 'app'
    route: 'study', // 'study' | 'bank' | 'wrong' | 'collections' | 'quiz'
    appVersion: '',
    connected: true,
    connectionStatus: 'connected', // 'connected' | 'reconnecting' | 'disconnected'
    connectionMessage: '',
    sidebarCollapsed: savedSidebarCollapsed,
    companionCollapsed: savedCompanionCollapsed,
    sheetCollapsedGroups: new Set(), // displayType keys collapsed in answer sheet
    preferences: {
      autoAdvanceOnCorrect: true,
      autoAdvanceDelayMs: 1200,
      eyeCarePaperMode: false,
      masteryThreshold: 2,
      skipMasteredInPractice: true,
      shufflePracticeOptions: false,
    },
    theme: savedTheme || 'light',
    themeInitialized: savedTheme !== null,
    fontSize: savedFont,

    // Pair state
    pairPin: '',
    pairError: '',
    pairSubmitting: false,
    pairLockUntil: 0,

    // Summary & banks
    summary: {
      todayAnswered: 0,
      dailyGoal: 30,
      streakDays: 0,
      totalAnswered: 0,
      accuracy: null,
      pendingWrong: 0,
    },
    banks: [],
    activeBankId: null,
    bankMeta: null,
    workbenchLoading: false,
    workbenchError: '',
    selectedMode: null, // null | 'RANDOM' | 'CHAPTER' | 'TOPIC'
    config: {
      chapterId: null,
      types: [],
      tag: '',
      count: 20,
      skipMastered: true,
      shuffleOptions: false,
    },

    // Browse / Wrong / Collections states
    browse: {
      scope: 'current', // 'current' | 'all'
      q: '',
      filter: 'all', // 'all' | 'unanswered' | 'wrong' | 'favorite' | 'needs_review' | 'mastered'
      type: '',
      chapterId: '',
      page: 1,
      pageSize: 20,
    },
    wrong: {
      scope: 'current',
      sort: 'recent', // 'recent' | 'frequency'
      reason: '', // '' | 'CARELESS' | 'KNOWLEDGE_GAP' | 'MISREAD' | 'CONFUSED' | 'UNMARKED'
      q: '',
    },
    collections: {
      tab: 'favorite', // 'favorite' | 'note' | 'mastered'
      scope: 'current',
      q: '',
      page: 1,
      pageSize: 20,
    },

    // Quiz state
    quiz: {
      bankId: null,
      bankName: '',
      mode: 'SEQUENCE',
      practiceSessionId: null,
      shuffleOptions: false,
      shuffleSeed: null,
      roundStartedAt: 0,
      questions: [],
      currentIndex: 0,
      practiceMode: 'answer', // 'answer' | 'recite'
      blindRecite: false,
      activePanelTab: 'sheet', // 'sheet' | 'ai' | 'note'
      sheetFilter: 'all', // 'all' | 'unanswered' | 'wrong' | 'favorite' | 'flagged'
      sheetOpenDesktop: !savedCompanionCollapsed,
      sheetOpenMobile: false,
      companionOpenDesktop: !savedCompanionCollapsed,
      companionOpenMobile: false,
      noteOpen: false,
      noteSaving: false,
      submittingId: null,
      submittingIds: new Set(),
      eliminatedByQuestion: new Map(), // questionId -> Set(label)
      multiDraftByQuestion: new Map(), // questionId -> Set(label)
      fillDraftByQuestion: new Map(), // questionId -> string[]
      essayDraftByQuestion: new Map(), // questionId -> string
      essayRevealedByQuestion: new Set(), // questionId
      groupCollapsedById: new Set(), // groupId
      // Active Exam state
      examDraftId: null,
      examRevision: 0,
      examConfig: null,
      examStartedAt: 0,
      examDurationMinutes: 0,
      examWarnings: [],
      flaggedIds: new Set(),
      examConflict: null, // null | { message, latestDraft }
      examSubmitting: false,
      examDirty: false,
    },

    // Exam Hub / Result / Paper Review state
    exam: createInitialExamState(),

    // Stats state
    stats: createInitialStatsState(),

    // Sync stream degraded state (e.g. 503 SSE_CAPACITY_FULL)
    syncDegraded: false,
    syncStatusMessage: '',

    // Overlays
    shortcutsOpen: false,
    lightboxImage: null, // { url, fileName }
  };
}

export function createInitialStatsState() {
  return {
    scope: 'bank',
    data: null,
    loading: false,
    error: null,
    loadedBankKey: null,
  };
}

export function createInitialExamState() {
  return {
    tab: 'setup', // 'setup' | 'history'
    loading: false,
    error: '',
    starting: false,
    discarding: false,
    bankId: null,
    setup: null,
    draftSummary: null,
    formConfig: null,
    activePreset: null, // 'quick' | 'standard' | 'full' | null
    historyLoading: false,
    historyError: '',
    history: [],
    accuracyPoints: [],
    historyDetail: null,
    historyDetailLoading: false,
    currentResult: null,
    reviewSessionId: null,
    reviewLoading: false,
    reviewError: '',
    review: null,
    reviewFilter: 'all', // 'all' | 'wrong' | 'unanswered' | 'flagged'
  };
}

export const state = createInitialState();

/* ── Offline Submission Queue & SSE Topic Dispatch ────────────── */

const STORAGE_OFFLINE_QUEUE_KEY = 'linti.web.offlineSubmissions';

/**
 * Pure helper: add or replace an entry in the offline practice submission queue by submissionId.
 * @param {Array<Record<string, any>>} queue
 * @param {Record<string, any>} entry
 * @param {number} [maxSize]
 * @returns {Array<Record<string, any>>}
 */
export function enqueueOfflineSubmission(queue, entry, maxSize = 200) {
  const list = Array.isArray(queue) ? queue.slice() : [];
  if (!entry || typeof entry !== 'object' || !entry.submissionId) return list;
  const sid = String(entry.submissionId);
  const idx = list.findIndex((item) => item && String(item.submissionId) === sid);
  const normalized = {
    submissionId: sid,
    practiceSessionId: entry.practiceSessionId ? String(entry.practiceSessionId) : null,
    bankId: entry.bankId ?? null,
    questionId: entry.questionId,
    mode: entry.mode || 'SEQUENCE',
    answer: String(entry.answer ?? ''),
    currentIndex: Number(entry.currentIndex || 0),
    roundStartedAt: Number(entry.roundStartedAt || 0),
    answerViewed: Boolean(entry.answerViewed),
    queuedAt: Number(entry.queuedAt || Date.now()),
  };
  if (idx >= 0) {
    list[idx] = normalized;
  } else {
    list.push(normalized);
  }
  const cap = Math.max(1, Number(maxSize) || 200);
  if (list.length > cap) {
    return list.slice(list.length - cap);
  }
  return list;
}

/**
 * Pure helper: remove a synced entry from the offline submission queue by submissionId.
 * @param {Array<Record<string, any>>} queue
 * @param {string} submissionId
 * @returns {Array<Record<string, any>>}
 */
export function removeOfflineSubmission(queue, submissionId) {
  if (!Array.isArray(queue) || queue.length === 0) return [];
  const sid = String(submissionId || '');
  if (!sid) return queue.slice();
  return queue.filter((item) => !item || String(item.submissionId) !== sid);
}

/**
 * Load persisted offline submissions from localStorage.
 * @returns {Array<Record<string, any>>}
 */
export function loadOfflineSubmissions(scope = null) {
  const raw = scope ? safeGetSession(STORAGE_OFFLINE_QUEUE_KEY) : safeGetStorage(STORAGE_OFFLINE_QUEUE_KEY);
  if (!raw) return [];
  try {
    const data = JSON.parse(raw);
    const parsed = scope ? (data?.scope === scope ? data.queue : []) : data;
    return Array.isArray(parsed)
      ? parsed.filter((item) => item && typeof item === 'object' && typeof item.submissionId === 'string' && item.submissionId.length > 0)
      : [];
  } catch {
    return [];
  }
}

/**
 * Persist offline submissions to localStorage.
 * @param {Array<Record<string, any>>} queue
 */
export function saveOfflineSubmissions(queue, scope = null) {
  const safe = Array.isArray(queue) ? queue : [];
  if (scope) {
    if (safe.length) return safeSetSession(STORAGE_OFFLINE_QUEUE_KEY, JSON.stringify({ scope, queue: safe }));
    safeRemoveSession(STORAGE_OFFLINE_QUEUE_KEY);
    return;
  }
  if (safe.length === 0) {
    try {
      window.localStorage.removeItem(STORAGE_OFFLINE_QUEUE_KEY);
    } catch {
      // Ignore storage errors.
    }
    return;
  }
  safeSetStorage(STORAGE_OFFLINE_QUEUE_KEY, JSON.stringify(safe));
}

// Per-tab staging avoids competing read/modify/write cycles between open quizzes.
// A pairing change invalidates the shuffled option labels from the previous session.
export function createAnswerOutbox(scope) {
  let queue = scope ? loadOfflineSubmissions(scope) : [];
  const sending = new Set();
  let flushing = false;
  let active = true;
  function persist(next) {
    queue = next;
    if (scope) saveOfflineSubmissions(queue, scope);
  }
  return {
    accepts(entry) {
      return active && Boolean(entry?.submissionId) && (!entry.sessionScope || entry.sessionScope === scope);
    },
    add(entry) {
      if (!this.accepts(entry)) return false;
      const next = enqueueOfflineSubmission(queue, entry, Number.MAX_SAFE_INTEGER);
      // Never promise recovery or replace the previous queue after a failed write.
      if (scope && !saveOfflineSubmissions(next, scope)) return false;
      queue = next;
      return true;
    },
    retainInMemory(entry) {
      if (!this.accepts(entry)) return false;
      queue = enqueueOfflineSubmission(queue, entry, Number.MAX_SAFE_INTEGER);
      return true;
    },
    stage(entry) {
      if (!this.add(entry)) return false;
      sending.add(entry.submissionId);
      return true;
    },
    finish(id, remove) {
      sending.delete(id);
      if (active && remove) persist(removeOfflineSubmission(queue, id));
    },
    close() {
      active = false;
      persist([]);
    },
    async flush(send, onRejected = () => {}) {
      if (!active || flushing) return [];
      flushing = true;
      const synced = [];
      try {
        while (active && queue.length) {
          const item = queue.find(candidate => !sending.has(candidate.submissionId));
          if (!item) break;
          try {
            // A replay is a historical answer, not a request to move the reading position.
            const res = await send({ ...item, currentIndex: undefined, sessionScope: scope });
            if (!active || typeof res?.isCorrect !== 'boolean') break;
            synced.push({ item, res });
          } catch (err) {
            if (!active || ![400, 404, 422].includes(err?.status)) break;
            onRejected(item);
          }
          // Another answer may have been added while awaiting the network.
          persist(removeOfflineSubmission(queue, item.submissionId));
        }
        return synced;
      } finally {
        flushing = false;
      }
    },
  };
}

export function shouldRetryExamSave(quiz, saving, submitting) {
  return Boolean(quiz.examDraftId && quiz.examDirty && !quiz.examConflict &&
    !quiz.examSubmitting && !saving && !submitting);
}

/**
 * Pure helper: map an SSE sync topic to minimal UI refresh flags for the current view.
 * Avoids blasting full page reloads or disrupting active exam/quiz state.
 * @param {string} route
 * @param {string | null} quizMode
 * @param {string} topic
 * @returns {{ summary: boolean, workbench: boolean, library: boolean, examHub: boolean }}
 */
export function shouldRefreshForSyncTopic(route, quizMode, topic) {
  const t = String(topic || '').trim().toLowerCase();
  const r = String(route || '').trim().toLowerCase();
  const out = { summary: false, workbench: false, library: false, examHub: false };
  if (!t || t === 'ping') return out;

  if (t === 'init') {
    out.summary = true;
    out.workbench = r === 'study';
    out.library = r === 'bank' || r === 'wrong' || r === 'collections';
    out.examHub = r === 'exam';
    return out;
  }

  if (t === 'banks' || t === 'mastery' || t === 'progress' || t === 'wrong' || t === 'questions') {
    out.summary = true;
  }
  if (r === 'study' && (t === 'banks' || t === 'mastery' || t === 'progress' || t === 'wrong' || t === 'questions' || t === 'exams')) {
    out.workbench = true;
  }
  if (r === 'exam' && (t === 'exams' || t === 'banks' || t === 'mastery' || t === 'questions')) {
    out.examHub = true;
  }
  if (r === 'bank' && (t === 'banks' || t === 'questions' || t === 'notes' || t === 'favorites' || t === 'wrong' || t === 'highlights' || t === 'mastery')) {
    out.library = true;
  }
  if (r === 'wrong' && (t === 'wrong' || t === 'notes' || t === 'favorites' || t === 'mastery' || t === 'questions')) {
    out.library = true;
  }
  if (r === 'collections' && (t === 'favorites' || t === 'notes' || t === 'mastery' || t === 'questions')) {
    out.library = true;
  }
  // Never force-refresh active exam/quiz main DOM (optimistic concurrency guards exam drafts).
  void quizMode;
  return out;
}
