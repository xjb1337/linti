/**
 * Lightweight frontend state management, localStorage preferences,
 * safe DOM utilities, and domain formatting helpers.
 */

const STORAGE_THEME_KEY = 'linti.web.theme';
const STORAGE_FONT_KEY = 'linti.web.fontSize';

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

export const TYPE_ORDER = ['SINGLE', 'MULTI', 'JUDGE', 'FILL', 'ESSAY'];
export const TYPE_LABELS = {
  SINGLE: '单选题',
  MULTI: '多选题',
  JUDGE: '判断题',
  FILL: '填空题',
  ESSAY: '简答题',
};
export const TYPE_SHORT_LABELS = {
  SINGLE: '单选',
  MULTI: '多选',
  JUDGE: '判断',
  FILL: '填空',
  ESSAY: '简答',
};

export const MODE_LABELS = {
  SEQUENCE: '顺序练习',
  RANDOM: '随机练习',
  CHAPTER: '章节练习',
  TOPIC: '专项练习',
  WRONG: '错题重练',
  FAVORITE: '收藏重练',
};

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

/**
 * Strip EssayAnswer self-assessment prefix for display.
 * @param {string | null | undefined} raw
 */
export function stripEssayPrefix(raw) {
  const text = String(raw ?? '');
  if (text.startsWith(ESSAY_PREFIX_PENDING)) return text.slice(ESSAY_PREFIX_PENDING.length);
  if (text.startsWith(ESSAY_PREFIX_CORRECT)) return text.slice(ESSAY_PREFIX_CORRECT.length);
  if (text.startsWith(ESSAY_PREFIX_WRONG)) return text.slice(ESSAY_PREFIX_WRONG.length);
  return text;
}

/**
 * Encode EssayAnswer text matching com.xjb.linti.domain.EssayAnswer.
 * @param {string} text
 * @param {boolean} isCorrect
 */
export function encodeEssayAnswer(text, isCorrect) {
  return (isCorrect ? ESSAY_PREFIX_CORRECT : ESSAY_PREFIX_WRONG) + String(text ?? '');
}

/**
 * Format JUDGE answers ("true"/"false"/Chinese) for display.
 * @param {string | null | undefined} raw
 */
export function normalizeJudgeValue(raw) {
  const v = String(raw ?? '').trim().toLowerCase();
  if (['true', 't', '1', '正确', '对', '√', '是'].includes(v)) return 'true';
  if (['false', 'f', '0', '错误', '错', '×', 'x', '否', '不正确'].includes(v)) return 'false';
  return '';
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
    return stripEssayPrefix(raw).trim() || (raw.startsWith(ESSAY_PREFIX_CORRECT) ? '自评：答对' : raw.startsWith(ESSAY_PREFIX_WRONG) ? '自评：需加强' : '');
  }
  if (type === 'FILL' && Array.isArray(question?.acceptedAnswers) && question.acceptedAnswers.length > 1) {
    return raw.replaceAll(';', ' ； ').replaceAll('\n', ' ； ');
  }
  return raw;
}

export function isQuestionAnswered(question) {
  return Boolean(question && question.state && question.state.lastAttempt);
}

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
      if (value === null || value === undefined || value === false) continue;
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
        el.addEventListener(key.slice(2).toLowerCase(), value);
      } else if (key === 'textContent') {
        el.textContent = String(value);
      } else if (key === 'checked' || key === 'disabled' || key === 'selected' || key === 'open') {
        el[key] = Boolean(value);
      } else if (key === 'value') {
        el.value = String(value);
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

const SVG_NS = 'http://www.w3.org/2000/svg';

/** Static, hardcoded Lucide-style stroke icon paths. Never accepts user input. */
const ICON_PATHS = {
  back: [['path', { d: 'M15 18l-6-6 6-6' }]],
  next: [['path', { d: 'M9 18l6-6-6-6' }]],
  check: [['path', { d: 'M20 6L9 17l-5-5' }]],
  close: [['path', { d: 'M18 6L6 18' }], ['path', { d: 'M6 6l12 12' }]],
  star: [['polygon', { points: '12 2 15.09 8.26 22 9.27 17 14.14 18.18 21.02 12 17.77 5.82 21.02 7 14.14 2 9.27 8.91 8.26 12 2' }]],
  note: [['path', { d: 'M12 20h9' }], ['path', { d: 'M16.5 3.5a2.12 2.12 0 1 1 3 3L7 19l-4 1 1-4Z' }]],
  slash: [['circle', { cx: '12', cy: '12', r: '9' }], ['path', { d: 'M5.6 5.6l12.8 12.8' }]],
  grid: [['rect', { x: '3', y: '3', width: '7', height: '7', rx: '1.5' }], ['rect', { x: '14', y: '3', width: '7', height: '7', rx: '1.5' }], ['rect', { x: '14', y: '14', width: '7', height: '7', rx: '1.5' }], ['rect', { x: '3', y: '14', width: '7', height: '7', rx: '1.5' }]],
  sun: [['circle', { cx: '12', cy: '12', r: '4' }], ['path', { d: 'M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M6.34 17.66l-1.41 1.41M19.07 4.93l-1.41 1.41' }]],
  moon: [['path', { d: 'M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z' }]],
  book: [['path', { d: 'M2 3h6a4 4 0 0 1 4 4v14a3 3 0 0 0-3-3H2z' }], ['path', { d: 'M22 3h-6a4 4 0 0 0-4 4v14a3 3 0 0 1 3-3h7z' }]],
  paper: [['path', { d: 'M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z' }], ['path', { d: 'M14 2v6h6' }], ['path', { d: 'M8 13h8M8 17h5' }]],
  shuffle: [['polyline', { points: '16 3 21 3 21 8' }], ['line', { x1: '4', y1: '20', x2: '21', y2: '3' }], ['polyline', { points: '21 16 21 21 16 21' }], ['line', { x1: '15', y1: '15', x2: '21', y2: '21' }], ['line', { x1: '4', y1: '4', x2: '9', y2: '9' }]],
  layers: [['polygon', { points: '12 2 2 7 12 12 22 7 12 2' }], ['polyline', { points: '2 17 12 22 22 17' }], ['polyline', { points: '2 12 12 17 22 12' }]],
  target: [['circle', { cx: '12', cy: '12', r: '9' }], ['circle', { cx: '12', cy: '12', r: '5' }], ['circle', { cx: '12', cy: '12', r: '1.5' }]],
  alert: [['circle', { cx: '12', cy: '12', r: '9' }], ['line', { x1: '12', y1: '8', x2: '12', y2: '12' }], ['line', { x1: '12', y1: '16', x2: '12.01', y2: '16' }]],
  logout: [['path', { d: 'M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4' }], ['polyline', { points: '16 17 21 12 16 7' }], ['line', { x1: '21', y1: '12', x2: '9', y2: '12' }]],
  keyboard: [['rect', { x: '2', y: '5', width: '20', height: '14', rx: '2' }], ['path', { d: 'M6 9h.01M10 9h.01M14 9h.01M18 9h.01M7 13h.01M17 13h.01M9 15h6' }]],
  help: [['circle', { cx: '12', cy: '12', r: '9' }], ['path', { d: 'M9.09 9a3 3 0 0 1 5.83 1c0 2-3 3-3 3' }], ['line', { x1: '12', y1: '17', x2: '12.01', y2: '17' }]],
  play: [['polygon', { points: '6 4 20 12 6 20 6 4' }]],
  eye: [['path', { d: 'M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7-10-7-10-7Z' }], ['circle', { cx: '12', cy: '12', r: '3' }]],
  font: [['path', { d: 'M4 19L10 5l6 14' }], ['path', { d: 'M6 14h8' }], ['path', { d: 'M18 19v-7a3 3 0 0 1 3-3' }]],
  scissors: [['circle', { cx: '6', cy: '6', r: '3' }], ['circle', { cx: '6', cy: '18', r: '3' }], ['line', { x1: '20', y1: '4', x2: '8.12', y2: '15.88' }], ['line', { x1: '14.47', y1: '14.48', x2: '20', y2: '20' }], ['line', { x1: '8.12', y1: '8.12', x2: '12', y2: '12' }]],
  wifiOff: [['line', { x1: '2', y1: '2', x2: '22', y2: '22' }], ['path', { d: 'M8.5 16.5a5 5 0 0 1 7 0' }], ['path', { d: 'M5 12.859a10 10 0 0 1 5.17-2.69' }], ['path', { d: 'M19 12.859a10 10 0 0 0-2.007-1.523' }], ['path', { d: 'M2 8.82a15 15 0 0 1 4.177-2.643' }], ['path', { d: 'M22 8.82a15 15 0 0 0-11.288-3.764' }], ['line', { x1: '12', y1: '20', x2: '12.01', y2: '20' }]],
  chevronDown: [['path', { d: 'M6 9l6 6 6-6' }]],
  lock: [['rect', { x: '3', y: '11', width: '18', height: '11', rx: '2' }], ['path', { d: 'M7 11V7a5 5 0 0 1 10 0v4' }]],
  refresh: [['path', { d: 'M21 12a9 9 0 1 1-2.64-6.36' }], ['polyline', { points: '21 3 21 9 15 9' }]],
  zoomIn: [['circle', { cx: '11', cy: '11', r: '7' }], ['line', { x1: '21', y1: '21', x2: '16.65', y2: '16.65' }], ['line', { x1: '11', y1: '8', x2: '11', y2: '14' }], ['line', { x1: '8', y1: '11', x2: '14', y2: '11' }]],
  listOrdered: [['line', { x1: '10', y1: '6', x2: '21', y2: '6' }], ['line', { x1: '10', y1: '12', x2: '21', y2: '12' }], ['line', { x1: '10', y1: '18', x2: '21', y2: '18' }], ['path', { d: 'M4 6h1v4' }], ['path', { d: 'M4 10h2' }], ['path', { d: 'M6 18H4c0-1 2-2 2-3s-1-1.5-2-1' }]],
  checkCircle: [['circle', { cx: '12', cy: '12', r: '9' }], ['path', { d: 'M9 12l2 2 4-4' }]],
  xCircle: [['circle', { cx: '12', cy: '12', r: '9' }], ['path', { d: 'M15 9l-6 6M9 9l6 6' }]],
  sidebar: [['rect', { x: '3', y: '3', width: '18', height: '18', rx: '2' }], ['line', { x1: '15', y1: '3', x2: '15', y2: '21' }]],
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
  return {
    view: 'boot', // 'boot' | 'pair' | 'workbench' | 'quiz'
    appVersion: '',
    connected: true,
    connectionMessage: '',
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

    // Workbench state
    banks: [],
    activeBankId: null,
    bankMeta: null,
    workbenchLoading: false,
    workbenchError: '',
    selectedMode: 'SEQUENCE', // 'SEQUENCE' | 'RANDOM' | 'CHAPTER' | 'TOPIC' | 'WRONG' | 'FAVORITE'
    config: {
      chapterId: null,
      types: [],
      tag: '',
      count: 20,
      skipMastered: true,
      shuffleOptions: false,
    },

    // Quiz state
    quiz: {
      bankId: null,
      bankName: '',
      mode: 'SEQUENCE',
      roundStartedAt: 0,
      questions: [],
      currentIndex: 0,
      practiceMode: 'answer', // 'answer' | 'recite'
      sheetFilter: 'all', // 'all' | 'unanswered' | 'wrong' | 'favorite'
      sheetOpenDesktop: true,
      sheetOpenMobile: false,
      noteOpen: false,
      noteSaving: false,
      submittingId: null,
      eliminatedByQuestion: new Map(), // questionId -> Set(label)
      multiDraftByQuestion: new Map(), // questionId -> Set(label)
      fillDraftByQuestion: new Map(), // questionId -> string[]
      essayDraftByQuestion: new Map(), // questionId -> string
      essayRevealedByQuestion: new Set(), // questionId
      groupCollapsedById: new Set(), // groupId
    },

    // Overlays
    shortcutsOpen: false,
    lightboxImage: null, // { url, fileName }
  };
}
