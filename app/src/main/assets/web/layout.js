/**
 * Shared shell layout components:
 * - Desktop fixed 240px left sidebar
 * - Mobile/iPad portrait minimal top header & floating bottom capsule nav
 * - Bank switcher modal
 * - Gentle top-right connection recovery pill
 */

import {
  FONT_SIZES,
  FONT_LABELS,
  FONT_SHORT_LABELS,
  THEMES,
  THEME_LABELS,
  h,
  icon,
} from './state.js';

const NAV_ITEMS = [
  { route: 'study', label: '学习', shortLabel: '学习', iconName: 'home' },
  { route: 'bank', label: '题库与搜题', shortLabel: '题库', iconName: 'search' },
  { route: 'import', label: '电脑导题', shortLabel: '导题', iconName: 'clipboardCheck' },
  { route: 'flashcards', label: '闪卡复习', shortLabel: '闪卡', iconName: 'layers' },
  { route: 'papers', label: '真题套卷', shortLabel: '套卷', iconName: 'fileText' },
  { route: 'wrong', label: '错题本', shortLabel: '错题', iconName: 'alert' },
  { route: 'collections', label: '收藏与笔记', shortLabel: '收藏', iconName: 'bookmark' },
  { route: 'stats', label: '学习统计', shortLabel: '统计', iconName: 'barChart' },
  { route: 'exam', label: '模拟考试', shortLabel: '模考', iconName: 'clipboardCheck' },
];

function isNavItemActive(itemRoute, route, quizMode = null) {
  if (route === itemRoute) return true;
  if (itemRoute === 'exam' && (route === 'exam-result' || route === 'exam-review')) return true;
  if (route === 'quiz') {
    if (quizMode === 'EXAM') return itemRoute === 'exam';
    return itemRoute === 'study';
  }
  return false;
}

const CONN_LABELS = {
  connected: '已连接',
  reconnecting: '重连中',
  disconnected: '已断开',
};

function renderBrandMark() {
  return h('span', { className: 'brand-mark', 'aria-hidden': 'true' },
    h('span', { className: 'brand-mark-glyph' }, '临'),
  );
}

function renderStatusDot(status, onRetry, syncDegraded = false, syncMessage = '') {
  const safeStatus = CONN_LABELS[status] ? status : 'connected';
  const showDegraded = safeStatus === 'connected' && Boolean(syncDegraded);
  const label = showDegraded ? '同步受限' : CONN_LABELS[safeStatus];
  const visualState = showDegraded ? 'degraded' : safeStatus;
  const clickable = safeStatus !== 'connected' && typeof onRetry === 'function';
  const title = showDegraded
    ? (syncMessage || '实时同步连接数已满或受限，仍可手动刷新')
    : (clickable ? `手机${label} · 点击重试` : `手机${label}`);
  return h(
    clickable ? 'button' : 'span',
    {
      className: `conn-dot-wrap is-${visualState}`,
      type: clickable ? 'button' : undefined,
      title,
      'aria-label': title,
      onClick: clickable ? onRetry : undefined,
    },
    h('span', { className: `conn-dot is-${visualState}`, 'aria-hidden': 'true' }),
    h('span', { className: 'conn-dot-label' }, label),
  );
}

function resolveActiveBankName(banks, activeBankId, activeBankName) {
  if (activeBankName) return activeBankName;
  if (Array.isArray(banks) && activeBankId !== null && activeBankId !== undefined) {
    const found = banks.find((b) => String(b.id) === String(activeBankId));
    if (found && found.name) return found.name;
  }
  return '选择题库';
}

/**
 * Render the desktop fixed 240px left sidebar.
 * @param {{
 *   route?: string,
 *   banks?: Array<any>,
 *   activeBankId?: number | string | null,
 *   activeBankName?: string,
 *   pendingWrong?: number,
 *   connectionStatus?: 'connected' | 'reconnecting' | 'disconnected',
 *   syncDegraded?: boolean,
 *   syncStatusMessage?: string,
 *   theme?: string,
 *   fontSize?: string,
 *   onNavigate?: (route: string) => void,
 *   onOpenBankPicker?: () => void,
 *   onThemeChange?: (theme: string) => void,
 *   onFontChange?: (fontSize: string) => void,
 *   onOpenShortcuts?: () => void,
 *   onLogout?: () => void,
 *   onRetryConnection?: () => void,
 * }} props
 */
export function renderSidebar(props = {}) {
  const {
    route = 'study',
    banks = [],
    activeBankId = null,
    activeBankName = '',
    pendingWrong = 0,
    hasExamDraft = false,
    quizMode = null,
    connectionStatus = 'connected',
    syncDegraded = false,
    syncStatusMessage = '',
    theme = 'light',
    fontSize = 'md',
    onNavigate,
    onOpenBankPicker,
    onThemeChange,
    onFontChange,
    onOpenShortcuts,
    onOpenCommandPalette,
    onLogout,
    onRetryConnection,
    onToggleSidebar,
  } = props;

  const bankLabel = resolveActiveBankName(banks, activeBankId, activeBankName);
  const currentBankObj = Array.isArray(banks)
    ? banks.find((b) => String(b.id) === String(activeBankId))
    : null;
  const bankTotal = Number(currentBankObj?.totalCount ?? currentBankObj?.questionCount ?? currentBankObj?.totalQuestions);
  const bankSub = currentBankObj && Number.isFinite(bankTotal) && bankTotal > 0
    ? `${bankTotal} 题`
    : banks.length > 0
      ? `${banks.length} 个题库`
      : '';

  const navButtons = NAV_ITEMS.map((item) => {
    const active = isNavItemActive(item.route, route, quizMode);
    const showWrongBadge = item.route === 'wrong' && Number(pendingWrong) > 0;
    const showExamBadge = item.route === 'exam' && Boolean(hasExamDraft);
    return h('button', {
      type: 'button',
      className: `sidebar-nav-item${active ? ' is-active' : ''}`,
      'aria-current': active ? 'page' : undefined,
      onClick: () => {
        if (typeof onNavigate === 'function') onNavigate(item.route);
      },
    },
    h('span', { className: 'sidebar-nav-icon', 'aria-hidden': 'true' }, icon(item.iconName, { size: 18 })),
    h('span', { className: 'sidebar-nav-label' }, item.label),
    showWrongBadge
      ? h('span', { className: 'sidebar-nav-badge' }, pendingWrong > 99 ? '99+' : String(pendingWrong))
      : showExamBadge
        ? h('span', { className: 'sidebar-nav-badge is-exam' }, '进行中')
        : null,
    );
  });

  const themeSwatches = h('div', { className: 'theme-swatches', role: 'group', 'aria-label': '切换主题' },
    ...THEMES.map((t) => h('button', {
      type: 'button',
      className: `theme-swatch is-${t}${theme === t ? ' is-active' : ''}`,
      title: THEME_LABELS[t],
      'aria-label': `主题：${THEME_LABELS[t]}`,
      'aria-pressed': theme === t ? 'true' : 'false',
      onClick: () => {
        if (typeof onThemeChange === 'function') onThemeChange(t);
      },
    })),
  );

  const fontGroup = h('div', { className: 'font-segmented', role: 'group', 'aria-label': '调节字号' },
    ...FONT_SIZES.map((fs) => h('button', {
      type: 'button',
      className: `font-seg-btn${fontSize === fs ? ' is-active' : ''}`,
      title: `字号：${FONT_LABELS[fs]}`,
      'aria-label': `字号：${FONT_LABELS[fs]}`,
      'aria-pressed': fontSize === fs ? 'true' : 'false',
      onClick: () => {
        if (typeof onFontChange === 'function') onFontChange(fs);
      },
    }, FONT_SHORT_LABELS[fs])),
  );

  return h('aside', { className: 'app-sidebar', 'aria-label': '主导航' },
    h('div', { className: 'sidebar-top' },
      h('div', { className: 'sidebar-header-row' },
        h('button', {
          type: 'button',
          className: 'sidebar-brand',
          onClick: () => {
            if (typeof onNavigate === 'function') onNavigate('study');
          },
        },
        renderBrandMark(),
        h('span', { className: 'sidebar-brand-text' },
          h('span', { className: 'sidebar-brand-title' }, '临题'),
          h('span', { className: 'sidebar-brand-sub' }, '局域网刷题'),
        ),
        ),
        h('button', {
          type: 'button',
          className: 'icon-btn icon-btn--sm sidebar-collapse-btn',
          title: '收起导航 ([)',
          'aria-label': '收起导航',
          onClick: () => {
            if (typeof onToggleSidebar === 'function') onToggleSidebar();
          },
        }, icon('panelLeft', { size: 17 })),
      ),

      h('button', {
        type: 'button',
        className: 'sidebar-bank-trigger',
        'aria-label': `当前题库：${bankLabel}，点击切换`,
        onClick: () => {
          if (typeof onOpenBankPicker === 'function') onOpenBankPicker();
        },
      },
      h('span', { className: 'sidebar-bank-info' },
        h('span', { className: 'sidebar-bank-name' }, bankLabel),
        bankSub ? h('span', { className: 'sidebar-bank-count' }, bankSub) : null,
      ),
      icon('chevronDown', { size: 16, className: 'sidebar-bank-chevron' }),
      ),

      h('button', {
        type: 'button',
        className: 'w2-cmd-trigger',
        title: '打开命令面板 (Ctrl / ⌘ + K)',
        'aria-label': '打开命令面板',
        onClick: () => {
          if (typeof onOpenCommandPalette === 'function') onOpenCommandPalette();
        },
      },
      icon('search', { size: 15 }),
      h('span', { className: 'w2-cmd-trigger-label' }, '命令面板'),
      h('kbd', { className: 'keycap w2-keycap' }, 'Ctrl K'),
      ),

      h('nav', { className: 'sidebar-nav' }, ...navButtons),
    ),

    h('div', { className: 'sidebar-footer' },
      h('div', { className: 'sidebar-status-row' },
        renderStatusDot(connectionStatus, onRetryConnection, syncDegraded, syncStatusMessage),
        themeSwatches,
      ),
      h('div', { className: 'sidebar-font-row' },
        h('span', { className: 'sidebar-meta-label' }, '字号'),
        fontGroup,
      ),
      h('div', { className: 'sidebar-action-row' },
        h('button', {
          type: 'button',
          className: 'sidebar-util-btn',
          title: '快捷键 (?)',
          onClick: () => {
            if (typeof onOpenShortcuts === 'function') onOpenShortcuts();
          },
        },
        icon('keyboard', { size: 15 }),
        h('span', null, '快捷键'),
        ),
        h('button', {
          type: 'button',
          className: 'sidebar-util-btn is-danger',
          title: '退出配对',
          onClick: () => {
            if (typeof onLogout === 'function') onLogout();
          },
        },
        icon('logout', { size: 15 }),
        h('span', null, '退出'),
        ),
      ),
    ),
  );
}

/**
 * Minimal top header for tablet portrait / mobile (< 960px).
 * @param {{
 *   route?: string,
 *   banks?: Array<any>,
 *   activeBankId?: number | string | null,
 *   activeBankName?: string,
 *   connectionStatus?: 'connected' | 'reconnecting' | 'disconnected',
 *   syncDegraded?: boolean,
 *   syncStatusMessage?: string,
 *   theme?: string,
 *   fontSize?: string,
 *   onOpenBankPicker?: () => void,
 *   onThemeChange?: (theme: string) => void,
 *   onFontChange?: (fontSize: string) => void,
 *   onLogout?: () => void,
 *   onRetryConnection?: () => void,
 * }} props
 */
export function renderMobileShellHeader(props = {}) {
  const {
    banks = [],
    activeBankId = null,
    activeBankName = '',
    connectionStatus = 'connected',
    syncDegraded = false,
    syncStatusMessage = '',
    theme = 'light',
    fontSize = 'md',
    onOpenBankPicker,
    onThemeChange,
    onFontChange,
    onLogout,
    onRetryConnection,
    onToggleSidebar,
    onOpenCommandPalette,
  } = props;

  const bankLabel = resolveActiveBankName(banks, activeBankId, activeBankName);
  const safeStatus = CONN_LABELS[connectionStatus] ? connectionStatus : 'connected';
  const showDegraded = safeStatus === 'connected' && Boolean(syncDegraded);
  const dotVisualState = showDegraded ? 'degraded' : safeStatus;
  const dotTitle = showDegraded
    ? (syncStatusMessage || '实时同步连接数已满或受限，仍可手动刷新')
    : `手机${CONN_LABELS[safeStatus]}`;

  function openMobilePrefsSheet() {
    const overlayRoot = document.getElementById('overlay-root') || document.body;
    const close = () => {
      sheet.remove();
      window.removeEventListener('keydown', onKey);
    };
    const onKey = (e) => {
      if (e.key === 'Escape') close();
    };
    window.addEventListener('keydown', onKey);

    const sheet = h('div', {
      className: 'modal-backdrop',
      onClick: (e) => {
        if (e.target === sheet) close();
      },
    },
    h('div', { className: 'modal-card prefs-modal', role: 'dialog', 'aria-modal': 'true', 'aria-label': '显示设置' },
      h('div', { className: 'modal-header' },
        h('h3', { className: 'modal-title' }, '显示与连接'),
        h('button', { type: 'button', className: 'icon-btn', 'aria-label': '关闭', onClick: close }, icon('close', { size: 18 })),
      ),
      h('div', { className: 'modal-body prefs-body' },
        h('div', { className: 'prefs-row' },
          h('span', { className: 'prefs-label' }, '主题'),
          h('div', { className: 'prefs-pills' },
            ...THEMES.map((t) => h('button', {
              type: 'button',
              className: `chip-btn${theme === t ? ' is-active' : ''}`,
              onClick: () => {
                if (typeof onThemeChange === 'function') onThemeChange(t);
                close();
              },
            }, THEME_LABELS[t])),
          ),
        ),
        h('div', { className: 'prefs-row' },
          h('span', { className: 'prefs-label' }, '字号'),
          h('div', { className: 'prefs-pills' },
            ...FONT_SIZES.map((fs) => h('button', {
              type: 'button',
              className: `chip-btn${fontSize === fs ? ' is-active' : ''}`,
              onClick: () => {
                if (typeof onFontChange === 'function') onFontChange(fs);
                close();
              },
            }, FONT_LABELS[fs])),
          ),
        ),
        h('div', { className: 'prefs-row is-actions' },
          h('button', {
            type: 'button',
            className: 'btn btn-ghost is-danger',
            onClick: () => {
              close();
              if (typeof onLogout === 'function') onLogout();
            },
          }, icon('logout', { size: 16 }), '退出配对'),
        ),
      ),
    ),
    );
    sheet.__lintiClose = close;
    overlayRoot.appendChild(sheet);
  }

  return h('header', { className: 'mobile-shell-header' },
    h('div', { className: 'mobile-header-left' },
      renderBrandMark(),
      h('button', {
        type: 'button',
        className: 'mobile-bank-btn',
        onClick: () => {
          if (typeof onOpenBankPicker === 'function') onOpenBankPicker();
        },
      },
      h('span', { className: 'mobile-bank-label' }, bankLabel),
      icon('chevronDown', { size: 15 }),
      ),
    ),
    h('div', { className: 'mobile-header-right' },
      h('button', {
        type: 'button',
        className: 'icon-btn mobile-cmd-btn',
        'aria-label': '打开命令面板',
        onClick: () => {
          if (typeof onOpenCommandPalette === 'function') onOpenCommandPalette();
        },
      }, icon('search', { size: 18 })),
      h('button', {
        type: 'button',
        className: 'mobile-dot-btn',
        title: dotTitle,
        'aria-label': dotTitle,
        onClick: () => {
          if (safeStatus !== 'connected' && typeof onRetryConnection === 'function') {
            onRetryConnection();
          }
        },
      }, h('span', { className: `conn-dot is-${dotVisualState}`, 'aria-hidden': 'true' })),
      h('button', {
        type: 'button',
        className: 'icon-btn mobile-prefs-btn',
        'aria-label': '显示设置',
        onClick: openMobilePrefsSheet,
      }, icon('sliders', { size: 18 })),
    ),
  );
}

/**
 * Floating bottom capsule nav for tablet portrait / mobile (< 960px).
 * Hidden when route === 'quiz'.
 * @param {{
 *   route?: string,
 *   pendingWrong?: number,
 *   onNavigate?: (route: string) => void,
 * }} props
 */
export function renderMobileBottomNav(props = {}) {
  const { route = 'study', pendingWrong = 0, hasExamDraft = false, quizMode = null, onNavigate } = props;
  const hidden = route === 'quiz';
  return h('nav', {
    className: 'mobile-bottom-nav',
    'aria-label': '主导航',
    hidden,
  },
  h('div', { className: 'mobile-bottom-capsule' },
    ...NAV_ITEMS.filter((item) => item.route !== 'import').map((item) => {
      const active = isNavItemActive(item.route, route, quizMode);
      const showWrongBadge = item.route === 'wrong' && Number(pendingWrong) > 0;
      const showExamBadge = item.route === 'exam' && Boolean(hasExamDraft);
      return h('button', {
        type: 'button',
        className: `mobile-nav-item${active ? ' is-active' : ''}`,
        'aria-current': active ? 'page' : undefined,
        onClick: () => {
          if (typeof onNavigate === 'function') onNavigate(item.route);
        },
      },
      h('span', { className: 'mobile-nav-icon-wrap', 'aria-hidden': 'true' },
        icon(item.iconName, { size: 19 }),
        showWrongBadge
          ? h('span', { className: 'mobile-nav-dot', 'aria-hidden': 'true' })
          : showExamBadge
            ? h('span', { className: 'mobile-nav-dot is-exam', 'aria-hidden': 'true' })
            : null,
      ),
      h('span', { className: 'mobile-nav-label' }, item.shortLabel),
      );
    }),
  ),
  );
}

/**
 * Open bank switcher modal dialog.
 * @param {Array<any>} banks
 * @param {number | string | null} activeBankId
 * @param {(bankId: number | string) => void} onSelect
 * @returns {() => void} close function
 */
export function openBankPickerModal(banks, activeBankId, onSelect) {
  const overlayRoot = document.getElementById('overlay-root') || document.body;
  const existing = overlayRoot.querySelector('.bank-picker-backdrop');
  if (existing) {
    if (typeof existing.__lintiClose === 'function') existing.__lintiClose();
    else existing.remove();
  }

  const close = () => {
    backdrop.remove();
    window.removeEventListener('keydown', onKeyDown);
  };

  const onKeyDown = (e) => {
    if (e.key === 'Escape') close();
  };
  window.addEventListener('keydown', onKeyDown);

  const list = Array.isArray(banks) && banks.length > 0
    ? banks.map((bank) => {
      const isActive = String(bank.id) === String(activeBankId);
      const total = Number(bank.totalCount ?? bank.questionCount ?? bank.totalQuestions ?? 0);
      const answered = Number(bank.answeredCount ?? 0);
      const pct = total > 0 ? Math.min(100, Math.round((answered / total) * 100)) : 0;
      const metaText = Number.isFinite(Number(bank.answeredCount)) && total > 0
        ? `已练 ${answered}/${total} · ${pct}%`
        : `${total} 题`;
      return h('button', {
        type: 'button',
        className: `bank-picker-item${isActive ? ' is-active' : ''}`,
        onClick: () => {
          close();
          if (typeof onSelect === 'function') onSelect(bank.id);
        },
      },
      h('div', { className: 'bank-picker-info' },
        h('span', { className: 'bank-picker-name' }, bank.name || '未命名题库'),
        h('span', { className: 'bank-picker-meta' }, metaText),
      ),
      isActive ? h('span', { className: 'bank-picker-check', 'aria-hidden': 'true' }, icon('check', { size: 18 })) : null,
      );
    })
    : [h('div', { className: 'empty-inline' }, '手机上暂无可用题库')];

  const backdrop = h('div', {
    className: 'modal-backdrop bank-picker-backdrop',
    onClick: (e) => {
      if (e.target === backdrop) close();
    },
  },
  h('div', {
    className: 'modal-card bank-picker-modal',
    role: 'dialog',
    'aria-modal': 'true',
    'aria-label': '切换题库',
  },
  h('div', { className: 'modal-header' },
    h('h3', { className: 'modal-title' }, '切换题库'),
    h('button', {
      type: 'button',
      className: 'icon-btn',
      'aria-label': '关闭',
      onClick: close,
    }, icon('close', { size: 18 })),
  ),
  h('div', { className: 'modal-body bank-picker-list' }, ...list),
  ),
  );

  backdrop.__lintiClose = close;
  overlayRoot.appendChild(backdrop);
  return close;
}

/**
 * Close and remove all open modal nodes inside overlayRoot, invoking any attached
 * cleanup callbacks so global window listeners do not leak.
 * @param {HTMLElement | null | undefined} overlayRoot
 */
export function closeOverlayModals(overlayRoot) {
  if (!overlayRoot) return;
  const children = Array.from(overlayRoot.children || []);
  for (const child of children) {
    if (typeof child?.__lintiClose === 'function') {
      child.__lintiClose();
    } else if (typeof child?.remove === 'function') {
      child.remove();
    }
  }
}

/**
 * Render the compact expand button shown when the desktop sidebar is collapsed.
 * @param {{ onExpand?: () => void, className?: string }} [props]
 */
export function renderSidebarExpandButton(props = {}) {
  const { onExpand, className = '' } = props;
  return h('button', {
    type: 'button',
    className: `icon-btn icon-btn--sm sidebar-expand-btn${className ? ` ${className}` : ''}`,
    title: '展开导航 ([)',
    'aria-label': '展开导航',
    onClick: () => {
      if (typeof onExpand === 'function') onExpand();
    },
  }, icon('panelLeft', { size: 17 }));
}

/**
 * Compact translucent floating pill shown in the top-right corner
 * ONLY when connectionStatus === 'disconnected' (after 2 consecutive failures).
 * Always returns an HTMLElement (hidden when connected/reconnecting) to prevent null DOM artifacts.
 * @param {'connected' | 'reconnecting' | 'disconnected' | boolean} status
 * @param {() => void} [onRetry]
 */
export function renderConnectionPill(status, onRetry) {
  const normalized = status === false
    ? 'disconnected'
    : status === true || !status
      ? 'connected'
      : String(status);
  const visible = normalized === 'disconnected';
  return h('div', {
    className: `conn-pill${visible ? ' is-visible' : ''}`,
    role: 'status',
    'aria-live': 'polite',
    hidden: !visible,
  },
  h('span', { className: 'conn-dot is-disconnected', 'aria-hidden': 'true' }),
  h('span', { className: 'conn-pill-text' }, '手机连接中断 · 正在重连…'),
  h('button', {
    type: 'button',
    className: 'conn-pill-btn',
    onClick: () => {
      if (typeof onRetry === 'function') onRetry();
    },
  }, '立即重试'),
  );
}
