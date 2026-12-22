/**
 * Desktop keyboard shortcuts manager (V2).
 * Automatically silences single-key shortcuts while typing in inputs,
 * except Ctrl/Cmd + Enter (submit), Ctrl/Cmd + S (save note), and Escape (dismiss overlays).
 */

export const SHORTCUT_GROUPS = [
  {
    title: '作答与选项',
    items: [
      { keys: ['A–F', '1–6'], desc: '选择或反选对应选项' },
      { keys: ['1 / T', '2 / F'], desc: '判断题选「正确 / 错误」' },
      { keys: ['Shift + A–F'], desc: '排除 / 恢复干扰选项' },
      { keys: ['Enter'], desc: '提交多选/填空，或跳转下一题' },
      { keys: ['Ctrl / ⌘ + Enter'], desc: '在输入框内快速提交' },
      { keys: ['Ctrl / ⌘ + S'], desc: '保存当前题目笔记' },
    ],
  },
  {
    title: '切题与伴学',
    items: [
      { keys: ['←', 'K'], desc: '上一题' },
      { keys: ['→', 'J'], desc: '下一题' },
      { keys: ['Shift + ← / →'], desc: '切换同组上一/下一小题' },
      { keys: ['M'], desc: '展开 / 折叠公共材料' },
      { keys: ['Space'], desc: '默背翻开答案 / 简答展答案 / 切答题·背题' },
      { keys: ['S'], desc: '收藏 / 取消收藏' },
      { keys: ['N'], desc: '切换伴学栏「笔记」并聚焦' },
      { keys: ['A'], desc: '切换「AI 助教」（已作答/背题/非选择题）' },
      { keys: ['X'], desc: '斩题 / 恢复' },
      { keys: ['['], desc: '收起 / 展开左侧导航' },
      { keys: ['G'], desc: '展开 / 折叠伴学栏' },
      { keys: ['?'], desc: '打开快捷键说明' },
      { keys: ['Esc'], desc: '关闭浮层 / 草稿纸 / 抽屉 / 图片' },
    ],
  },
];

export const EXAM_SHORTCUT_GROUPS = [
  {
    title: '模考作答',
    items: [
      { keys: ['A–F', '1–6'], desc: '选择或反选对应选项' },
      { keys: ['1', '2'], desc: '判断题选「正确 / 错误」' },
      { keys: ['Shift + A–F'], desc: '排除 / 恢复干扰选项' },
      { keys: ['Enter'], desc: '提交多选/填空，或跳转下一题' },
      { keys: ['Ctrl / ⌘ + Enter'], desc: '打开交卷确认弹窗' },
      { keys: ['Ctrl / ⌘ + S'], desc: '保存当前题目笔记' },
    ],
  },
  {
    title: '模考辅助',
    items: [
      { keys: ['←', 'K'], desc: '上一题' },
      { keys: ['→', 'J'], desc: '下一题' },
      { keys: ['Shift + ← / →'], desc: '切换同组上一/下一小题' },
      { keys: ['M'], desc: '展开 / 折叠公共材料' },
      { keys: ['F'], desc: '标疑 / 取消标疑' },
      { keys: ['S'], desc: '收藏 / 取消收藏' },
      { keys: ['N'], desc: '切换伴学栏「笔记」并聚焦' },
      { keys: ['G'], desc: '展开 / 折叠伴学栏 / 答题卡' },
      { keys: ['['], desc: '收起 / 展开左侧导航' },
      { keys: ['?'], desc: '打开快捷键说明' },
      { keys: ['Esc'], desc: '关闭浮层 / 草稿纸 / 抽屉 / 图片' },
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
 *   hasLetterOptions?: boolean,
 *   isAnswered?: boolean,
 *   isRecite?: boolean,
 *   hasOverlay: boolean,
 *   onEscape: () => boolean,
 *   onToggleHelp: () => void,
 *   onForceSubmit: () => void,
 *   onSaveNote?: () => void,
 *   onSelectOption: (index: number) => void,
 *   onToggleEliminate: (index: number) => void,
 *   onJudgeShortcut: (value: 'true' | 'false') => void,
 *   onPrimaryEnter: () => void,
 *   onPrev: () => void,
 *   onNext: () => void,
 *   onSpace: () => void,
 *   onFavorite: () => void,
 *   onNote: () => void,
 *   onAiTab?: () => void,
 *   onMaster: () => void,
 *   onToggleCompanion?: () => void,
 *   onToggleSidebar?: () => void,
 *   onToggleSheet?: () => void,
 *   isAppActive?: boolean,
 * }} getContext
 */
export function bindShortcuts(getContext) {
  function onKeyDown(event) {
    if (event.isComposing) return;
    const ctx = typeof getContext === 'function' ? getContext() : null;
    if (!ctx) return;

    const key = event.key;
    const lower = key.toLowerCase();
    const inInput = isTextInputElement(event.target);
    const hasModifier = event.ctrlKey || event.metaKey || event.altKey;

    if (key === 'Escape') {
      if (ctx.onEscape && ctx.onEscape()) {
        event.preventDefault();
      }
      return;
    }

    // Ctrl/Cmd + S saves note even while typing inside the note textarea.
    if (lower === 's' && (event.ctrlKey || event.metaKey) && !event.altKey) {
      if (ctx.isQuizActive && typeof ctx.onSaveNote === 'function') {
        event.preventDefault();
        ctx.onSaveNote();
      }
      return;
    }

    // Ctrl/Cmd + Enter works inside fill/note/essay/ai inputs.
    // During EXAM mode it opens the submit confirmation modal instead of single-question submit.
    if (key === 'Enter' && (event.ctrlKey || event.metaKey) && !event.altKey) {
      if (ctx.isQuizActive) {
        if (ctx.isExam && typeof ctx.onExamSubmitModal === 'function') {
          event.preventDefault();
          ctx.onExamSubmitModal();
        } else if (typeof ctx.onForceSubmit === 'function') {
          event.preventDefault();
          ctx.onForceSubmit();
        }
      }
      return;
    }

    if (inInput) return;

    // '[' toggles left navigation sidebar across all authenticated views on desktop.
    if (key === '[' && !hasModifier && !event.shiftKey && !ctx.hasOverlay) {
      if (ctx.isAppActive !== false && typeof ctx.onToggleSidebar === 'function') {
        event.preventDefault();
        ctx.onToggleSidebar();
        return;
      }
    }

    if (key === '?' || (event.shiftKey && key === '/')) {
      if (ctx.isQuizActive && typeof ctx.onToggleHelp === 'function') {
        event.preventDefault();
        ctx.onToggleHelp();
      }
      return;
    }

    if (!ctx.isQuizActive || ctx.hasOverlay || hasModifier) return;

    // Shift + A-F -> eliminate/restore option
    if (event.shiftKey && lower >= 'a' && lower <= 'f') {
      event.preventDefault();
      ctx.onToggleEliminate?.(lower.charCodeAt(0) - 97);
      return;
    }

    // Shift + ArrowLeft / ArrowRight -> previous / next sibling in same group
    if (event.shiftKey && key === 'ArrowLeft') {
      if (typeof ctx.onPrevInGroup === 'function') {
        event.preventDefault();
        ctx.onPrevInGroup();
      }
      return;
    }
    if (event.shiftKey && key === 'ArrowRight') {
      if (typeof ctx.onNextInGroup === 'function') {
        event.preventDefault();
        ctx.onNextInGroup();
      }
      return;
    }

    if (event.shiftKey) return;

    // During EXAM, 'F' toggles flag (unless an active unanswered choice question actually has option F).
    const canPickOptionF = Boolean(ctx.hasOptionF && !ctx.isAnswered && !ctx.isRecite);
    if (ctx.isExam && lower === 'f' && !canPickOptionF && typeof ctx.onFlag === 'function') {
      event.preventDefault();
      ctx.onFlag();
      return;
    }

    // Judge T/F and 1/2 shortcuts run before general A-F / 1-6 mapping.
    if (ctx.isJudgeQuestion && (lower === 't' || lower === 'f' || key === '1' || key === '2')) {
      event.preventDefault();
      ctx.onJudgeShortcut?.(lower === 't' || key === '1' ? 'true' : 'false');
      return;
    }

    // 'A' disambiguates cleanly: pick option A when an objective choice question is active & unanswered;
    // otherwise switch to the AI Assistant companion tab (only when allowed).
    const canPickLetter = ctx.hasLetterOptions !== undefined
      ? (ctx.hasLetterOptions && !ctx.isAnswered && !ctx.isRecite)
      : (!ctx.isAnswered && !ctx.isRecite && !ctx.isJudgeQuestion);

    if (lower === 'a' && !canPickLetter) {
      if ((!ctx.isExam || ctx.canUseAi) && typeof ctx.onAiTab === 'function') {
        event.preventDefault();
        ctx.onAiTab();
      }
      return;
    }

    // A-F options
    if (lower >= 'a' && lower <= 'f') {
      event.preventDefault();
      ctx.onSelectOption?.(lower.charCodeAt(0) - 97);
      return;
    }

    // 1-6 options
    if (key >= '1' && key <= '6') {
      event.preventDefault();
      ctx.onSelectOption?.(Number(key) - 1);
      return;
    }

    if (key === 'Enter') {
      const activeTag = document.activeElement?.tagName;
      if (activeTag === 'BUTTON' || activeTag === 'A') return;
      event.preventDefault();
      ctx.onPrimaryEnter?.();
      return;
    }

    if (key === 'ArrowLeft' || lower === 'k') {
      event.preventDefault();
      ctx.onPrev?.();
      return;
    }
    if (key === 'ArrowRight' || lower === 'j') {
      event.preventDefault();
      ctx.onNext?.();
      return;
    }

    if (key === ' ') {
      const activeTag = document.activeElement?.tagName;
      if (activeTag === 'BUTTON' || activeTag === 'A') return;
      event.preventDefault();
      ctx.onSpace?.();
      return;
    }

    if (lower === 'm') {
      if (typeof ctx.onToggleMaterial === 'function') {
        event.preventDefault();
        ctx.onToggleMaterial();
      }
      return;
    }
    if (lower === 's') {
      event.preventDefault();
      ctx.onFavorite?.();
      return;
    }
    if (lower === 'n') {
      event.preventDefault();
      ctx.onNote?.();
      return;
    }
    if (lower === 'x') {
      if (!ctx.isExam) {
        event.preventDefault();
        ctx.onMaster?.();
      }
      return;
    }
    if (lower === 'g') {
      event.preventDefault();
      if (typeof ctx.onToggleCompanion === 'function') {
        ctx.onToggleCompanion();
      } else {
        ctx.onToggleSheet?.();
      }
    }
  }

  window.addEventListener('keydown', onKeyDown);
  return () => window.removeEventListener('keydown', onKeyDown);
}

export const attachShortcuts = bindShortcuts;
