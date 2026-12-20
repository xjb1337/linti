/**
 * Desktop keyboard shortcuts manager.
 * Automatically silences single-key shortcuts while typing in inputs,
 * except Ctrl/Cmd + Enter (submit) and Escape (dismiss overlays).
 */

export const SHORTCUT_GROUPS = [
  {
    title: '作答与选项',
    items: [
      { keys: ['A–F', '1–6'], desc: '选择或反选对应选项' },
      { keys: ['T', 'F'], desc: '判断题选「正确 / 错误」' },
      { keys: ['Shift + A–F'], desc: '排除 / 恢复干扰选项' },
      { keys: ['Enter'], desc: '提交多选/填空，或跳转下一题' },
      { keys: ['Ctrl / ⌘ + Enter'], desc: '在输入框内快速提交' },
    ],
  },
  {
    title: '切题与辅助',
    items: [
      { keys: ['←', 'K'], desc: '上一题' },
      { keys: ['→', 'J'], desc: '下一题' },
      { keys: ['Space'], desc: '切换答题/背题（简答先展答案）' },
      { keys: ['S'], desc: '收藏 / 取消收藏' },
      { keys: ['N'], desc: '展开 / 收起笔记' },
      { keys: ['X'], desc: '斩题 / 恢复' },
      { keys: ['G'], desc: '展开 / 收起答题卡' },
      { keys: ['?'], desc: '打开快捷键说明' },
      { keys: ['Esc'], desc: '关闭浮层 / 图片 / 笔记' },
    ],
  },
];

function isTextInputElement(target) {
  if (!target || !(target instanceof Element)) return false;
  const tag = target.tagName;
  if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return true;
  if (target.isContentEditable) return true;
  return false;
}

/**
 * Attach global keyboard shortcuts. Returns a cleanup function.
 * @param {() => {
 *   isQuizActive: boolean,
 *   isJudgeQuestion?: boolean,
 *   hasOverlay: boolean,
 *   onEscape: () => boolean,
 *   onToggleHelp: () => void,
 *   onForceSubmit: () => void,
 *   onSelectOption: (index: number) => void,
 *   onToggleEliminate: (index: number) => void,
 *   onJudgeShortcut: (value: 'true' | 'false') => void,
 *   onPrimaryEnter: () => void,
 *   onPrev: () => void,
 *   onNext: () => void,
 *   onSpace: () => void,
 *   onFavorite: () => void,
 *   onNote: () => void,
 *   onMaster: () => void,
 *   onToggleSheet: () => void,
 * }} getContext
 */
export function attachShortcuts(getContext) {
  function onKeyDown(event) {
    if (event.isComposing) return;
    const ctx = getContext();
    if (!ctx) return;

    const key = event.key;
    const lower = key.toLowerCase();
    const inInput = isTextInputElement(event.target);
    const hasModifier = event.ctrlKey || event.metaKey || event.altKey;

    if (key === 'Escape') {
      if (ctx.onEscape()) {
        event.preventDefault();
      }
      return;
    }

    // Ctrl/Cmd + Enter works inside fill/note/essay inputs.
    if (key === 'Enter' && (event.ctrlKey || event.metaKey) && !event.altKey) {
      if (ctx.isQuizActive) {
        event.preventDefault();
        ctx.onForceSubmit();
      }
      return;
    }

    if (inInput) return;

    if (key === '?' || (event.shiftKey && key === '/')) {
      if (ctx.isQuizActive) {
        event.preventDefault();
        ctx.onToggleHelp();
      }
      return;
    }

    if (!ctx.isQuizActive || ctx.hasOverlay || hasModifier) return;

    // Shift + A-F -> eliminate/restore option
    if (event.shiftKey && lower >= 'a' && lower <= 'f') {
      event.preventDefault();
      ctx.onToggleEliminate(lower.charCodeAt(0) - 97);
      return;
    }

    if (event.shiftKey) return;

    // Judge T/F shortcuts must run before the A-F option range (so 'F' maps to false).
    if (ctx.isJudgeQuestion && (lower === 't' || lower === 'f')) {
      event.preventDefault();
      ctx.onJudgeShortcut(lower === 't' ? 'true' : 'false');
      return;
    }

    // A-F options
    if (lower >= 'a' && lower <= 'f') {
      event.preventDefault();
      ctx.onSelectOption(lower.charCodeAt(0) - 97);
      return;
    }

    // 1-6 options
    if (key >= '1' && key <= '6') {
      event.preventDefault();
      ctx.onSelectOption(Number(key) - 1);
      return;
    }

    if (key === 'Enter') {
      // Avoid double-triggering when focus is already on a button or link.
      const activeTag = document.activeElement?.tagName;
      if (activeTag === 'BUTTON' || activeTag === 'A') return;
      event.preventDefault();
      ctx.onPrimaryEnter();
      return;
    }

    if (key === 'ArrowLeft' || lower === 'k') {
      event.preventDefault();
      ctx.onPrev();
      return;
    }
    if (key === 'ArrowRight' || lower === 'j') {
      event.preventDefault();
      ctx.onNext();
      return;
    }

    if (key === ' ') {
      const activeTag = document.activeElement?.tagName;
      if (activeTag === 'BUTTON' || activeTag === 'A') return;
      event.preventDefault();
      ctx.onSpace();
      return;
    }

    if (lower === 's') {
      event.preventDefault();
      ctx.onFavorite();
      return;
    }
    if (lower === 'n') {
      event.preventDefault();
      ctx.onNote();
      return;
    }
    if (lower === 'x') {
      event.preventDefault();
      ctx.onMaster();
      return;
    }
    if (lower === 'g') {
      event.preventDefault();
      ctx.onToggleSheet();
    }
  }

  window.addEventListener('keydown', onKeyDown);
  return () => window.removeEventListener('keydown', onKeyDown);
}
