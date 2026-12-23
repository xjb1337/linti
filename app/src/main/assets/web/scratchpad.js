/**
 * Floating Canvas Scratchpad with Apple Pencil pressure support & normalized [0,1] strokes.
 * Zero-build ES module. Exports pure geometry & undo store helpers for Node unit tests.
 */

export const SCRATCHPAD_COLORS = [
  { id: 'ink', label: '深墨', value: 'auto' },
  { id: 'blue', label: '蓝', value: '#2563EB' },
  { id: 'red', label: '红', value: '#DC2626' },
  { id: 'green', label: '绿', value: '#16A34A' },
];

export const SCRATCHPAD_WIDTHS = [
  { id: 'thin', label: '细', value: 2 },
  { id: 'medium', label: '中', value: 3.5 },
  { id: 'thick', label: '粗', value: 6 },
];

function clamp(value, min, max) {
  const n = Number(value);
  if (!Number.isFinite(n)) return min;
  return Math.max(min, Math.min(max, n));
}

/**
 * Normalize a pointer point into [0, 1] relative coordinates so strokes survive window resize & rotation.
 * @param {number} x
 * @param {number} y
 * @param {number} width
 * @param {number} height
 * @param {number} [pressure]
 * @returns {{ x: number, y: number, p: number }}
 */
export function normalizePoint(x, y, width, height, pressure = 0.5) {
  const w = Math.max(1, Number(width) || 1);
  const h = Math.max(1, Number(height) || 1);
  return {
    x: clamp(x / w, 0, 1),
    y: clamp(y / h, 0, 1),
    p: clamp(pressure > 0 ? pressure : 0.5, 0.1, 1.5),
  };
}

/**
 * Convert a normalized [0, 1] point back into CSS pixel coordinates for the current canvas size.
 * @param {{ x: number, y: number, p?: number }} point
 * @param {number} width
 * @param {number} height
 * @returns {{ x: number, y: number, p: number }}
 */
export function denormalizePoint(point, width, height) {
  const w = Math.max(1, Number(width) || 1);
  const h = Math.max(1, Number(height) || 1);
  return {
    x: clamp(point?.x ?? 0, 0, 1) * w,
    y: clamp(point?.y ?? 0, 0, 1) * h,
    p: clamp(point?.p ?? 0.5, 0.1, 1.5),
  };
}

/**
 * Compute stroke width with Apple Pencil pressure sensitivity (or wider fixed width for eraser).
 * @param {number} baseWidth
 * @param {number} pressure
 * @param {'pen' | 'eraser'} [tool]
 * @returns {number}
 */
export function computeStrokeWidth(baseWidth, pressure = 0.5, tool = 'pen') {
  const base = Math.max(0.5, Number(baseWidth) || 3);
  if (tool === 'eraser') {
    return Number((base * 4.5).toFixed(2));
  }
  const p = clamp(pressure > 0 ? pressure : 0.5, 0.05, 1.2);
  return Number((base * (0.45 + 1.0 * p)).toFixed(2));
}

/**
 * Pure in-memory stroke store keyed by questionId, with undo & clear.
 */
export function createScratchpadStore() {
  /** @type {Map<string, Array<any>>} */
  const map = new Map();

  const keyOf = (questionId) => (questionId === null || questionId === undefined ? '__default__' : String(questionId));

  return {
    getStrokes(questionId) {
      const arr = map.get(keyOf(questionId));
      return arr ? arr.slice() : [];
    },
    addStroke(questionId, stroke) {
      if (!stroke || !Array.isArray(stroke.points) || stroke.points.length === 0) return 0;
      const k = keyOf(questionId);
      let arr = map.get(k);
      if (!arr) {
        arr = [];
        map.set(k, arr);
      }
      arr.push(stroke);
      return arr.length;
    },
    undo(questionId) {
      const k = keyOf(questionId);
      const arr = map.get(k);
      if (!arr || arr.length === 0) return { removed: null, strokes: [] };
      const removed = arr.pop();
      if (arr.length === 0) map.delete(k);
      return { removed, strokes: arr.slice() };
    },
    clear(questionId) {
      const k = keyOf(questionId);
      const arr = map.get(k);
      const count = arr ? arr.length : 0;
      map.delete(k);
      return count;
    },
    clearAll() {
      map.clear();
    },
    hasStrokes(questionId) {
      const arr = map.get(keyOf(questionId));
      return Boolean(arr && arr.length > 0);
    },
  };
}

/**
 * Create a floating Canvas scratchpad controller using safe DOM helpers.
 * @param {{
 *   h: Function,
 *   icon: Function,
 *   onOpenChange?: (open: boolean) => void,
 *   getTheme?: () => string,
 * }} options
 */
export function createScratchpadController(options) {
  const { h, icon, onOpenChange, getTheme } = options;
  const store = createScratchpadStore();

  let open = false;
  let activeQuestionId = null;
  let tool = 'pen'; // 'pen' | 'eraser'
  let color = 'auto';
  let baseWidth = 3.5;

  let overlayEl = null;
  let canvasEl = null;
  let ctx2d = null;
  let toolbarEl = null;
  let resizeObserver = null;
  let activePointerId = null;
  let currentStroke = null;
  let canvasWidth = 1;
  let canvasHeight = 1;
  let dpr = 1;

  function resolveStrokeColor(strokeColor) {
    if (strokeColor && strokeColor !== 'auto') return strokeColor;
    const theme = typeof getTheme === 'function'
      ? getTheme()
      : (document.documentElement?.dataset?.theme || 'light');
    return theme === 'dark' ? '#F8FAFC' : '#0F172A';
  }

  function resizeCanvas() {
    if (!canvasEl || !overlayEl) return;
    const rect = overlayEl.getBoundingClientRect();
    const w = Math.max(1, Math.round(rect.width || window.innerWidth));
    const hPx = Math.max(1, Math.round(rect.height || window.innerHeight));
    const nextDpr = Math.min(window.devicePixelRatio || 1, 3);
    canvasWidth = w;
    canvasHeight = hPx;
    dpr = nextDpr;
    canvasEl.width = Math.round(w * nextDpr);
    canvasEl.height = Math.round(hPx * nextDpr);
    canvasEl.style.width = `${w}px`;
    canvasEl.style.height = `${hPx}px`;
    ctx2d = canvasEl.getContext('2d');
    redraw();
  }

  function drawDot(stroke, pt) {
    if (!ctx2d) return;
    const p = denormalizePoint(pt, canvasWidth, canvasHeight);
    const r = computeStrokeWidth(stroke.width, p.p, stroke.tool) / 2;
    ctx2d.save();
    ctx2d.setTransform(dpr, 0, 0, dpr, 0, 0);
    if (stroke.tool === 'eraser') {
      ctx2d.globalCompositeOperation = 'destination-out';
      ctx2d.fillStyle = 'rgba(0,0,0,1)';
    } else {
      ctx2d.globalCompositeOperation = 'source-over';
      ctx2d.fillStyle = resolveStrokeColor(stroke.color);
    }
    ctx2d.beginPath();
    ctx2d.arc(p.x, p.y, Math.max(0.75, r), 0, Math.PI * 2);
    ctx2d.fill();
    ctx2d.restore();
  }

  function drawStroke(stroke) {
    if (!ctx2d || !stroke || !Array.isArray(stroke.points) || stroke.points.length === 0) return;
    ctx2d.save();
    ctx2d.lineCap = 'round';
    ctx2d.lineJoin = 'round';
    if (stroke.tool === 'eraser') {
      ctx2d.globalCompositeOperation = 'destination-out';
      ctx2d.strokeStyle = 'rgba(0,0,0,1)';
      ctx2d.fillStyle = 'rgba(0,0,0,1)';
    } else {
      ctx2d.globalCompositeOperation = 'source-over';
      const resolved = resolveStrokeColor(stroke.color);
      ctx2d.strokeStyle = resolved;
      ctx2d.fillStyle = resolved;
    }

    if (stroke.points.length === 1) {
      const pt = denormalizePoint(stroke.points[0], canvasWidth, canvasHeight);
      const r = computeStrokeWidth(stroke.width, pt.p, stroke.tool) / 2;
      ctx2d.beginPath();
      ctx2d.arc(pt.x, pt.y, Math.max(0.75, r), 0, Math.PI * 2);
      ctx2d.fill();
    } else {
      let activeWidth = null;
      let prevPt = denormalizePoint(stroke.points[0], canvasWidth, canvasHeight);
      for (let i = 1; i < stroke.points.length; i += 1) {
        const nextPt = denormalizePoint(stroke.points[i], canvasWidth, canvasHeight);
        const avgP = (prevPt.p + nextPt.p) / 2;
        const w = Math.round(computeStrokeWidth(stroke.width, avgP, stroke.tool) * 4) / 4;
        if (activeWidth === null) {
          activeWidth = w;
          ctx2d.lineWidth = w;
          ctx2d.beginPath();
          ctx2d.moveTo(prevPt.x, prevPt.y);
          ctx2d.lineTo(nextPt.x, nextPt.y);
        } else if (w === activeWidth) {
          ctx2d.lineTo(nextPt.x, nextPt.y);
        } else {
          ctx2d.stroke();
          activeWidth = w;
          ctx2d.lineWidth = w;
          ctx2d.beginPath();
          ctx2d.moveTo(prevPt.x, prevPt.y);
          ctx2d.lineTo(nextPt.x, nextPt.y);
        }
        prevPt = nextPt;
      }
      if (activeWidth !== null) {
        ctx2d.stroke();
      }
    }
    ctx2d.restore();
  }

  function redraw() {
    if (!ctx2d) return;
    ctx2d.save();
    ctx2d.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx2d.clearRect(0, 0, canvasWidth, canvasHeight);
    const strokes = store.getStrokes(activeQuestionId);
    for (const s of strokes) {
      drawStroke(s);
    }
    if (currentStroke) {
      drawStroke(currentStroke);
    }
    ctx2d.restore();
    updateToolbarState();
  }

  function getCanvasCoords(e) {
    const rect = canvasEl.getBoundingClientRect();
    const rawPressure = e.pointerType === 'pen'
      ? (e.pressure > 0 ? e.pressure : 0.45)
      : (e.pressure > 0 && e.pressure !== 0.5 ? e.pressure : 0.5);
    return normalizePoint(e.clientX - rect.left, e.clientY - rect.top, rect.width || canvasWidth, rect.height || canvasHeight, rawPressure);
  }

  function onPointerDown(e) {
    if (activePointerId !== null) return;
    if (e.button !== undefined && e.button !== 0 && e.pointerType === 'mouse') return;
    e.preventDefault();
    activePointerId = e.pointerId;
    try {
      canvasEl.setPointerCapture(e.pointerId);
    } catch {
      // Ignore capture failure on synthetic events
    }
    const pt = getCanvasCoords(e);
    currentStroke = {
      tool,
      color,
      width: baseWidth,
      points: [pt],
    };
    drawDot(currentStroke, pt);
  }

  function onPointerMove(e) {
    if (activePointerId !== e.pointerId || !currentStroke) return;
    e.preventDefault();
    const events = typeof e.getCoalescedEvents === 'function' ? e.getCoalescedEvents() : [e];
    const lastList = events.length > 0 ? events : [e];
    for (const ev of lastList) {
      const pt = getCanvasCoords(ev);
      const prev = currentStroke.points[currentStroke.points.length - 1];
      const dx = (pt.x - prev.x) * canvasWidth;
      const dy = (pt.y - prev.y) * canvasHeight;
      if (dx * dx + dy * dy >= 1.2) {
        currentStroke.points.push(pt);
        if (ctx2d) {
          ctx2d.save();
          ctx2d.setTransform(dpr, 0, 0, dpr, 0, 0);
          ctx2d.lineCap = 'round';
          ctx2d.lineJoin = 'round';
          if (currentStroke.tool === 'eraser') {
            ctx2d.globalCompositeOperation = 'destination-out';
            ctx2d.strokeStyle = 'rgba(0,0,0,1)';
          } else {
            ctx2d.globalCompositeOperation = 'source-over';
            ctx2d.strokeStyle = resolveStrokeColor(currentStroke.color);
          }
          const a = denormalizePoint(prev, canvasWidth, canvasHeight);
          const b = denormalizePoint(pt, canvasWidth, canvasHeight);
          ctx2d.lineWidth = computeStrokeWidth(currentStroke.width, (a.p + b.p) / 2, currentStroke.tool);
          ctx2d.beginPath();
          ctx2d.moveTo(a.x, a.y);
          ctx2d.lineTo(b.x, b.y);
          ctx2d.stroke();
          ctx2d.restore();
        }
      }
    }
  }

  function finishStroke(e) {
    if (activePointerId !== e.pointerId) return;
    activePointerId = null;
    if (currentStroke) {
      store.addStroke(activeQuestionId, currentStroke);
      currentStroke = null;
      updateToolbarState();
    }
    try {
      if (canvasEl && canvasEl.hasPointerCapture?.(e.pointerId)) {
        canvasEl.releasePointerCapture(e.pointerId);
      }
    } catch {
      // Ignore release errors
    }
  }

  function updateToolbarState() {
    if (!toolbarEl) return;
    const penBtn = toolbarEl.querySelector('[data-sp-tool="pen"]');
    const eraserBtn = toolbarEl.querySelector('[data-sp-tool="eraser"]');
    if (penBtn) {
      penBtn.classList.toggle('is-active', tool === 'pen');
      penBtn.setAttribute('aria-pressed', String(tool === 'pen'));
    }
    if (eraserBtn) {
      eraserBtn.classList.toggle('is-active', tool === 'eraser');
      eraserBtn.setAttribute('aria-pressed', String(tool === 'eraser'));
    }
    toolbarEl.querySelectorAll('[data-sp-color]').forEach((btn) => {
      const active = btn.dataset.spColor === color && tool === 'pen';
      btn.classList.toggle('is-active', active);
      btn.setAttribute('aria-pressed', String(active));
    });
    toolbarEl.querySelectorAll('[data-sp-width]').forEach((btn) => {
      const active = Number(btn.dataset.spWidth) === baseWidth;
      btn.classList.toggle('is-active', active);
      btn.setAttribute('aria-pressed', String(active));
    });
    const hasAny = store.hasStrokes(activeQuestionId);
    const undoBtn = toolbarEl.querySelector('[data-sp-action="undo"]');
    const clearBtn = toolbarEl.querySelector('[data-sp-action="clear"]');
    if (undoBtn) undoBtn.disabled = !hasAny;
    if (clearBtn) clearBtn.disabled = !hasAny;
  }

  function buildOverlay() {
    if (overlayEl) return overlayEl;

    canvasEl = h('canvas', {
      className: 'scratchpad-canvas',
      'aria-label': '草稿纸画布',
    });
    canvasEl.addEventListener('pointerdown', onPointerDown);
    canvasEl.addEventListener('pointermove', onPointerMove);
    canvasEl.addEventListener('pointerup', finishStroke);
    canvasEl.addEventListener('pointercancel', finishStroke);

    toolbarEl = h(
      'div',
      {
        className: 'scratchpad-toolbar',
        role: 'toolbar',
        'aria-label': '草稿纸工具栏',
        onPointerdown: (e) => e.stopPropagation(),
      },
      h('span', { className: 'scratchpad-label' }, '草稿纸'),
      h(
        'button',
        {
          type: 'button',
          className: 'sp-btn is-active',
          dataset: { spTool: 'pen' },
          title: '画笔',
          'aria-label': '画笔',
          'aria-pressed': 'true',
          onClick: () => {
            tool = 'pen';
            updateToolbarState();
          },
        },
        icon('penTool', { size: 15 }),
      ),
      h(
        'button',
        {
          type: 'button',
          className: 'sp-btn',
          dataset: { spTool: 'eraser' },
          title: '橡皮擦',
          'aria-label': '橡皮擦',
          'aria-pressed': 'false',
          onClick: () => {
            tool = 'eraser';
            updateToolbarState();
          },
        },
        icon('eraser', { size: 15 }),
      ),
      h('span', { className: 'sp-sep', 'aria-hidden': 'true' }),
      ...SCRATCHPAD_COLORS.map((c) =>
        h('button', {
          type: 'button',
          className: `sp-color-dot sp-color-${c.id}${color === c.value ? ' is-active' : ''}`,
          dataset: { spColor: c.value },
          title: `${c.label}色`,
          'aria-label': `${c.label}色画笔`,
          'aria-pressed': String(color === c.value),
          onClick: () => {
            color = c.value;
            tool = 'pen';
            updateToolbarState();
          },
        }),
      ),
      h('span', { className: 'sp-sep', 'aria-hidden': 'true' }),
      ...SCRATCHPAD_WIDTHS.map((w) =>
        h(
          'button',
          {
            type: 'button',
            className: `sp-width-btn${baseWidth === w.value ? ' is-active' : ''}`,
            dataset: { spWidth: String(w.value) },
            title: `${w.label}笔迹`,
            'aria-pressed': String(baseWidth === w.value),
            onClick: () => {
              baseWidth = w.value;
              updateToolbarState();
            },
          },
          w.label,
        ),
      ),
      h('span', { className: 'sp-sep', 'aria-hidden': 'true' }),
      h(
        'button',
        {
          type: 'button',
          className: 'sp-btn',
          dataset: { spAction: 'undo' },
          title: '撤销一笔',
          'aria-label': '撤销一笔',
          disabled: true,
          onClick: () => {
            store.undo(activeQuestionId);
            redraw();
          },
        },
        icon('rotateCcw', { size: 15 }),
      ),
      h(
        'button',
        {
          type: 'button',
          className: 'sp-btn is-danger',
          dataset: { spAction: 'clear' },
          title: '清空本题草稿',
          'aria-label': '清空本题草稿',
          disabled: true,
          onClick: () => {
            store.clear(activeQuestionId);
            redraw();
          },
        },
        icon('trash', { size: 15 }),
      ),
      h('span', { className: 'sp-sep', 'aria-hidden': 'true' }),
      h(
        'button',
        {
          type: 'button',
          className: 'sp-btn sp-close-btn',
          title: '收起草稿纸 (Esc)',
          'aria-label': '收起草稿纸',
          onClick: () => setOpen(false),
        },
        icon('close', { size: 16 }),
      ),
    );

    overlayEl = h(
      'div',
      {
        className: 'scratchpad-overlay',
        role: 'region',
        'aria-label': '悬浮草稿纸',
        hidden: true,
      },
      canvasEl,
      toolbarEl,
    );

    document.body.appendChild(overlayEl);

    if (typeof ResizeObserver !== 'undefined') {
      resizeObserver = new ResizeObserver(() => {
        if (open) resizeCanvas();
      });
      resizeObserver.observe(overlayEl);
    } else {
      window.addEventListener('resize', handleWindowResize, { passive: true });
    }
    return overlayEl;
  }

  function handleWindowResize() {
    if (open) resizeCanvas();
  }

  function setOpen(nextOpen) {
    const val = Boolean(nextOpen);
    if (val === open) return;
    open = val;
    const el = buildOverlay();
    el.hidden = !open;
    if (open) {
      window.requestAnimationFrame(() => resizeCanvas());
    } else {
      currentStroke = null;
      activePointerId = null;
    }
    onOpenChange?.(open);
  }

  return {
    isOpen: () => open,
    setOpen,
    toggle: () => setOpen(!open),
    setQuestion(questionId) {
      const next = questionId === undefined ? null : questionId;
      if (String(next) === String(activeQuestionId)) return;
      activeQuestionId = next;
      currentStroke = null;
      activePointerId = null;
      if (open) redraw();
      else updateToolbarState();
    },
    hasStrokes: (questionId) => store.hasStrokes(questionId ?? activeQuestionId),
    refreshTheme: () => {
      if (open) redraw();
    },
    destroy() {
      open = false;
      currentStroke = null;
      activePointerId = null;
      if (resizeObserver) {
        try { resizeObserver.disconnect(); } catch { /* ignore */ }
        resizeObserver = null;
      }
      window.removeEventListener('resize', handleWindowResize);
      if (overlayEl && overlayEl.parentNode) {
        overlayEl.parentNode.removeChild(overlayEl);
      }
      overlayEl = null;
      canvasEl = null;
      ctx2d = null;
      toolbarEl = null;
    },
  };
}
