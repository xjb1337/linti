/**
 * LAN Import Studio (A7): Web 端与手机 ImportOcrCoordinator 并行队列、
 * 待校对草稿会话、原图/PDF 页预览、单草稿编辑/确认/跳过/批量确认/查重、
 * 以及已入库单题快速编辑与标记已复核。
 *
 * Strictly safe DOM construction via h()/icon() + patchRoot/patchChildren;
 * never uses raw HTML string APIs or dynamic code execution.
 */

import {
  h,
  icon,
  QUESTION_DISPLAY_TYPES,
  TYPE_LABELS,
  TYPE_SHORT_LABELS,
  TYPE_ORDER,
  renderHighlightedText,
} from './state.js';
import { patchChildren, patchRoot } from './dom-patch.js';
import { resolveSafeImageUrl } from './api.js';

const POLL_ACTIVE_MS = 1500;
const POLL_IDLE_MS = 5000;
const AUTOSAVE_DEBOUNCE_MS = 900;
const MAX_UPLOAD_BYTES = 20 * 1024 * 1024;
const MAX_TEXT_BYTES = 2 * 1024 * 1024;
const MAX_PASTE_CHARS = 200_000;
const ALLOWED_UPLOAD_PATTERN = /\.(pdf|docx?|xlsx?|csv|txt|jpe?g|png|webp|bmp|gif|heic|heif)$/i;

const studioState = {
  loaded: false,
  loading: false,
  error: '',
  notice: '',
  sessions: [],
  tasks: [],
  activeCount: 0,
  banks: [],
  recentQuestions: [],
  selectedSessionId: null,
  session: null,
  selectedDraftIndex: 0,
  draftForm: null,
  draftDirty: false,
  saveTimer: null,
  saving: false,
  tab: 'form', // form | list (narrow screens)
  previewPage: 1,
  previewScale: 1,
  pasteText: '',
  pasteMethod: 'LOCAL',
  uploadMethod: 'LOCAL',
  busy: false,
  conflict: false,
  importedResult: null,
  editingQuestion: null,
  editingForm: null,
  editBusy: false,
  chaptersByBank: new Map(),
  pollTimer: null,
  pollBusy: false,
  wasActive: false,
  lastErrorAt: 0,
  dragActive: false,
};

/* ── Public lifecycle ─────────────────────────────────────────── */

export function stopImportStudioPolling() {
  if (studioState.pollTimer !== null) {
    window.clearTimeout(studioState.pollTimer);
    studioState.pollTimer = null;
  }
}

export function resetImportStudioCache() {
  stopImportStudioPolling();
  studioState.loaded = false;
  studioState.sessions = [];
  studioState.tasks = [];
  studioState.activeCount = 0;
  studioState.session = null;
  studioState.selectedSessionId = null;
  studioState.draftForm = null;
  studioState.draftDirty = false;
  studioState.importedResult = null;
  studioState.editingQuestion = null;
  studioState.editingForm = null;
}

function schedulePoll(ctx) {
  stopImportStudioPolling();
  if (ctx?.state?.route !== 'import' || ctx?.state?.view !== 'app') return;
  const delay = studioState.activeCount > 0 ? POLL_ACTIVE_MS : POLL_IDLE_MS;
  studioState.pollTimer = window.setTimeout(() => {
    studioState.pollTimer = null;
    pollImportStudio(ctx);
  }, delay);
}

async function pollImportStudio(ctx) {
  if (studioState.pollBusy || studioState.loading || ctx?.state?.route !== 'import') return;
  studioState.pollBusy = true;
  try {
    const overview = await ctx.api.getImportOverview();
    await applyOverview(ctx, overview, { silent: true });
    if (ctx.state.route === 'import') {
      rerenderStudio(ctx);
    }
  } catch (err) {
    if (err.status !== 401) {
      studioState.error = err.message || '刷新导题进度失败';
      if (Date.now() - studioState.lastErrorAt > 15000) {
        studioState.lastErrorAt = Date.now();
      }
    }
  } finally {
    studioState.pollBusy = false;
    schedulePoll(ctx);
  }
}

async function refreshOverview(ctx, { forceSession = false } = {}) {
  if (studioState.loading) return;
  studioState.loading = true;
  studioState.error = '';
  rerenderStudio(ctx);
  try {
    const overview = await ctx.api.getImportOverview();
    studioState.loaded = true;
    await applyOverview(ctx, overview, { forceSession });
  } catch (err) {
    if (err.status !== 401) {
      studioState.error = err.message || '加载导题工作台失败';
    }
  } finally {
    studioState.loading = false;
    schedulePoll(ctx);
    rerenderStudio(ctx);
  }
}

async function applyOverview(ctx, overview, { silent = false, forceSession = false } = {}) {
  const prevActive = studioState.activeCount;
  studioState.tasks = Array.isArray(overview?.tasks) ? overview.tasks : [];
  studioState.activeCount = Number(overview?.activeCount) || 0;
  studioState.sessions = Array.isArray(overview?.sessions) ? overview.sessions : [];
  studioState.banks = Array.isArray(overview?.banks) ? overview.banks : studioState.banks;
  studioState.recentQuestions = Array.isArray(overview?.recentQuestions)
    ? overview.recentQuestions
    : studioState.recentQuestions;

  if (prevActive > 0 && studioState.activeCount === 0 && silent) {
    studioState.notice = '后台导入任务已完成，待校对会话已刷新';
  }

  const currentSummary = studioState.sessions.find((s) => Number(s.id) === Number(studioState.selectedSessionId));
  if (!currentSummary) {
    if (studioState.selectedSessionId !== null) {
      studioState.selectedSessionId = null;
      studioState.session = null;
      studioState.draftForm = null;
      studioState.draftDirty = false;
    }
    if (studioState.sessions.length > 0) {
      studioState.selectedSessionId = Number(studioState.sessions[0].id);
      await loadSession(ctx, studioState.selectedSessionId, { silent: true });
    }
  } else if (
    forceSession ||
    (studioState.session && Number(studioState.session.id) === Number(currentSummary.id) &&
      Number(currentSummary.revision) !== Number(studioState.session.revision))
  ) {
    if (!studioState.draftDirty && !studioState.saving) {
      await loadSession(ctx, currentSummary.id, { silent: true });
    } else {
      studioState.conflict = true;
    }
  } else if (!studioState.session) {
    await loadSession(ctx, studioState.selectedSessionId, { silent: true });
  }
}

async function loadSession(ctx, jobId, { silent = false } = {}) {
  if (jobId === null || jobId === undefined) return;
  try {
    const data = await ctx.api.getImportSession(jobId);
    studioState.session = data;
    studioState.conflict = false;
    const drafts = Array.isArray(data?.drafts) ? data.drafts : [];
    if (studioState.selectedDraftIndex >= drafts.length) {
      studioState.selectedDraftIndex = Math.max(0, drafts.length - 1);
    }
    const draft = drafts[studioState.selectedDraftIndex];
    studioState.draftForm = draft ? draftToForm(draft) : null;
    studioState.draftDirty = false;
    studioState.previewPage = Number(draft?.sourcePage) || 1;
    studioState.previewScale = 1;
    await ensureChapters(ctx, data?.targetBankId);
  } catch (err) {
    if (err.status === 404) {
      studioState.session = null;
      studioState.draftForm = null;
      studioState.selectedSessionId = null;
      studioState.notice = '该待校对会话已在手机端入库或删除';
    } else if (!silent && err.status !== 401) {
      ctx.toast(err.message || '加载校对会话失败', 'error');
    }
  }
}

async function ensureChapters(ctx, bankId) {
  if (bankId === null || bankId === undefined || bankId === '') return;
  const key = String(bankId);
  if (studioState.chaptersByBank.has(key)) return;
  try {
    const meta = await ctx.api.getBankMeta(bankId);
    studioState.chaptersByBank.set(key, Array.isArray(meta?.chapters) ? meta.chapters : []);
  } catch {
    studioState.chaptersByBank.set(key, []);
  }
}

/* ── Form model helpers ───────────────────────────────────────── */

function draftToForm(draft) {
  return {
    sourceNumber: draft?.sourceNumber || '',
    type: draft?.type || 'SINGLE',
    stem: draft?.stem || '',
    options: Array.isArray(draft?.options) ? draft.options.map((o) => ({ label: o.label || '', text: o.text || '' })) : [],
    answer: draft?.answer || '',
    acceptedAnswers: Array.isArray(draft?.acceptedAnswers)
      ? draft.acceptedAnswers.map((group) => (Array.isArray(group) ? group.slice() : []))
      : [],
    explanation: draft?.explanation || '',
    tags: draft?.tags || '',
    knowledgePoint: draft?.knowledgePoint || '',
  };
}

function formToPayload(form) {
  return {
    sourceNumber: String(form.sourceNumber || '').trim(),
    type: String(form.type || 'SINGLE'),
    stem: String(form.stem || ''),
    options: (form.options || []).map((o) => ({ label: String(o.label || '').trim(), text: String(o.text || '') })),
    answer: String(form.answer || ''),
    acceptedAnswers: (form.acceptedAnswers || []).map((group) => (group || []).map((v) => String(v ?? ''))),
    explanation: String(form.explanation || ''),
    tags: String(form.tags || '').trim() || null,
    knowledgePoint: String(form.knowledgePoint || '').trim(),
  };
}

function acceptedAnswersToText(groups) {
  if (!Array.isArray(groups) || groups.length === 0) return '';
  return groups.map((group) => (Array.isArray(group) ? group.join(' | ') : '')).join('\n');
}

function parseAcceptedAnswersText(text) {
  const lines = String(text || '').split('\n').map((line) => line.trim()).filter(Boolean);
  if (lines.length === 0) return [];
  return lines.map((line) =>
    line.split('|').map((part) => part.trim()).filter(Boolean),
  );
}

function currentDraft() {
  return studioState.session?.drafts?.[studioState.selectedDraftIndex] || null;
}

function currentSummary() {
  return studioState.sessions.find((s) => Number(s.id) === Number(studioState.selectedSessionId)) || null;
}

function targetPayload() {
  const session = studioState.session;
  if (!session) return {};
  return {
    baseRevision: Number(session.revision) || 0,
    bankId: session.targetBankId ?? null,
    chapterId: session.targetChapterId ?? null,
    newBankName: session.newBankName ?? '',
  };
}

function setFormField(key, value) {
  if (!studioState.draftForm) return;
  studioState.draftForm[key] = value;
  studioState.draftDirty = true;
}

function rerenderStudio(ctx) {
  if (ctx?.state?.route !== 'import') return;
  if (typeof ctx.rerender === 'function') {
    ctx.rerender();
    return;
  }
  const main = document.getElementById('main-canvas');
  if (main) renderImportStudio(main, ctx);
}

/* ── API mutations ────────────────────────────────────────────── */

function clearSaveTimer() {
  if (studioState.saveTimer !== null) {
    window.clearTimeout(studioState.saveTimer);
    studioState.saveTimer = null;
  }
}

function scheduleDraftSave(ctx) {
  clearSaveTimer();
  studioState.saveTimer = window.setTimeout(() => {
    studioState.saveTimer = null;
    saveDraft(ctx, { silent: true });
  }, AUTOSAVE_DEBOUNCE_MS);
}

async function saveDraft(ctx, { silent = false } = {}) {
  clearSaveTimer();
  const session = studioState.session;
  const form = studioState.draftForm;
  if (!session || !form || studioState.saving || studioState.conflict) return false;
  const payloadSnapshot = JSON.stringify(formToPayload(form));
  studioState.saving = true;
  try {
    const res = await ctx.api.updateImportDraft(session.id, studioState.selectedDraftIndex, {
      ...formToPayload(form),
      baseRevision: Number(session.revision) || 0,
    });
    if (res?.session) {
      studioState.session = res.session;
      const serverDraft = res.session.drafts?.[studioState.selectedDraftIndex];
      if (serverDraft && JSON.stringify(formToPayload(studioState.draftForm)) === payloadSnapshot) {
        studioState.draftForm = draftToForm(serverDraft);
        studioState.draftDirty = false;
      } else {
        studioState.draftDirty = true;
      }
    }
    if (!silent) {
      studioState.notice = '草稿已保存';
    }
    return true;
  } catch (err) {
    if (err.status === 409 && err.code === 'REVISION_CONFLICT') {
      studioState.conflict = true;
      studioState.notice = '草稿已在手机端或其他页面修改，请刷新最新版本后再保存';
      if (!silent) ctx.toast('版本冲突：请刷新最新草稿', 'error');
    } else if (err.status !== 401) {
      if (!silent) ctx.toast(err.message || '保存草稿失败', 'error');
      studioState.error = err.message || '保存草稿失败';
    }
    return false;
  } finally {
    studioState.saving = false;
    if (!silent) rerenderStudio(ctx);
  }
}

function applySessionMutation(ctx, res, { advanceAfterConfirm = false } = {}) {
  if (Array.isArray(res?.questions) && res.questions.length > 0) {
    studioState.importedResult = {
      bankId: res.bankId,
      questionIds: Array.isArray(res.questionIds) ? res.questionIds : res.questions.map((q) => q.id),
      questions: res.questions,
      remainingCount: Number(res.remainingCount) || 0,
    };
  }
  if (res?.session) {
    studioState.session = res.session;
    studioState.conflict = false;
    const drafts = Array.isArray(res.session.drafts) ? res.session.drafts : [];
    if (drafts.length === 0) {
      studioState.session = null;
      studioState.selectedSessionId = null;
      studioState.draftForm = null;
      studioState.draftDirty = false;
      return;
    }
    if (advanceAfterConfirm || studioState.selectedDraftIndex >= drafts.length) {
      const nextIndex = findNextDraftIndex(drafts, studioState.selectedDraftIndex);
      studioState.selectedDraftIndex = nextIndex;
    }
    studioState.draftForm = draftToForm(drafts[studioState.selectedDraftIndex]);
    studioState.draftDirty = false;
    studioState.previewPage = Number(drafts[studioState.selectedDraftIndex]?.sourcePage) || 1;
  } else {
    studioState.session = null;
    studioState.selectedSessionId = null;
    studioState.draftForm = null;
    studioState.draftDirty = false;
  }
}

function findNextDraftIndex(drafts, fromIndex) {
  if (!drafts.length) return 0;
  for (let offset = 1; offset <= drafts.length; offset += 1) {
    const idx = (fromIndex + offset) % drafts.length;
    if (drafts[idx]?.needsReview || drafts[idx]?.blockingReason) return idx;
  }
  return Math.min(fromIndex + 1, drafts.length - 1);
}

async function confirmSelectedDraft(ctx, { advance = true } = {}) {
  if (studioState.busy || !studioState.session) return;
  if (studioState.draftDirty) {
    const saved = await saveDraft(ctx, { silent: true });
    if (!saved) {
      ctx.toast('草稿未保存成功，无法确认入库', 'error');
      rerenderStudio(ctx);
      return;
    }
  }
  studioState.busy = true;
  studioState.error = '';
  try {
    const session = studioState.session;
    const res = await ctx.api.confirmImportDraft(session.id, studioState.selectedDraftIndex, targetPayload());
    applySessionMutation(ctx, res, { advanceAfterConfirm: advance });
    studioState.notice = res?.questions?.length
      ? `已入库 ${res.questions.length} 题${res.remainingCount > 0 ? `，剩余 ${res.remainingCount} 题待校对` : ''}`
      : '已确认入库';
    await refreshOverview(ctx);
  } catch (err) {
    if (err.status === 409) {
      studioState.conflict = true;
      studioState.notice = '版本冲突：草稿已在其他端修改，请刷新后再确认';
    } else if (err.status !== 401) {
      studioState.error = err.message || '确认入库失败';
    }
  } finally {
    studioState.busy = false;
    rerenderStudio(ctx);
  }
}

async function skipSelectedDraft(ctx) {
  if (studioState.busy || !studioState.session) return;
  studioState.busy = true;
  try {
    const res = await ctx.api.skipImportDraft(studioState.session.id, studioState.selectedDraftIndex, {
      baseRevision: Number(studioState.session.revision) || 0,
    });
    applySessionMutation(ctx, res, { advanceAfterConfirm: true });
    studioState.notice = '已跳过此题';
    await refreshOverview(ctx);
  } catch (err) {
    if (err.status === 409) studioState.conflict = true;
    else if (err.status !== 401) studioState.error = err.message || '跳过失败';
  } finally {
    studioState.busy = false;
    rerenderStudio(ctx);
  }
}

async function confirmAllDrafts(ctx) {
  if (studioState.busy || !studioState.session) return;
  if (studioState.draftDirty) {
    const saved = await saveDraft(ctx, { silent: true });
    if (!saved) return;
  }
  studioState.busy = true;
  try {
    const res = await ctx.api.confirmImportSession(studioState.session.id, targetPayload());
    applySessionMutation(ctx, res);
    studioState.notice = `本次入库 ${res?.confirmedCount ?? res?.questions?.length ?? 0} 题` +
      ((res?.skippedCount ?? 0) > 0 ? `，跳过 ${res.skippedCount} 题` : '');
    await refreshOverview(ctx);
  } catch (err) {
    if (err.status === 409) studioState.conflict = true;
    else if (err.status !== 401) studioState.error = err.message || '批量确认失败';
  } finally {
    studioState.busy = false;
    rerenderStudio(ctx);
  }
}

async function skipDuplicateDrafts(ctx) {
  if (studioState.busy || !studioState.session) return;
  studioState.busy = true;
  try {
    const res = await ctx.api.skipImportDuplicates(studioState.session.id, {
      baseRevision: Number(studioState.session.revision) || 0,
    });
    applySessionMutation(ctx, res);
    studioState.notice = `已跳过 ${res?.removedCount ?? 0} 道重复题`;
    await refreshOverview(ctx);
  } catch (err) {
    if (err.status === 409) studioState.conflict = true;
    else if (err.status !== 401) studioState.error = err.message || '跳过重复题失败';
  } finally {
    studioState.busy = false;
    rerenderStudio(ctx);
  }
}

async function deleteSelectedSession(ctx) {
  if (studioState.busy || !studioState.session) return;
  if (typeof window.confirm === 'function' && !window.confirm('删除该待校对会话？未入库草稿将丢失。')) return;
  studioState.busy = true;
  try {
    await ctx.api.deleteImportSession(studioState.session.id);
    studioState.session = null;
    studioState.selectedSessionId = null;
    studioState.draftForm = null;
    studioState.draftDirty = false;
    studioState.notice = '已删除待校对会话';
    await refreshOverview(ctx);
  } catch (err) {
    if (err.status !== 401) studioState.error = err.message || '删除会话失败';
  } finally {
    studioState.busy = false;
    rerenderStudio(ctx);
  }
}

async function updateTarget(ctx, patch) {
  if (!studioState.session || studioState.busy) return;
  if (studioState.draftDirty) {
    const saved = await saveDraft(ctx, { silent: true });
    if (!saved) return;
  }
  studioState.busy = true;
  try {
    const session = studioState.session;
    const nextBankId = 'bankId' in patch ? patch.bankId : session.targetBankId;
    const nextChapterId = 'chapterId' in patch ? patch.chapterId : session.targetChapterId;
    const nextBankName = 'newBankName' in patch ? patch.newBankName : session.newBankName;
    const res = await ctx.api.updateImportTarget(session.id, {
      baseRevision: Number(session.revision) || 0,
      bankId: nextBankId,
      chapterId: nextChapterId,
      newBankName: nextBankName,
    });
    if (res?.session) studioState.session = res.session;
    await ensureChapters(ctx, nextBankId);
    studioState.notice = '入库目标已更新';
  } catch (err) {
    if (err.status === 409) studioState.conflict = true;
    else if (err.status !== 401) studioState.error = err.message || '更新入库目标失败';
  } finally {
    studioState.busy = false;
    rerenderStudio(ctx);
  }
}

async function selectDraft(ctx, index) {
  if (!studioState.session || index < 0 || index >= (studioState.session.drafts?.length || 0)) return;
  if (studioState.draftDirty) {
    const saved = await saveDraft(ctx, { silent: true });
    if (!saved && studioState.conflict) {
      rerenderStudio(ctx);
      return;
    }
  }
  studioState.selectedDraftIndex = index;
  const draft = studioState.session.drafts[index];
  studioState.draftForm = draftToForm(draft);
  studioState.draftDirty = false;
  studioState.previewPage = Number(draft?.sourcePage) || 1;
  studioState.previewScale = 1;
  studioState.tab = 'form';
  rerenderStudio(ctx);
}

async function selectSession(ctx, jobId) {
  if (studioState.draftDirty) {
    await saveDraft(ctx, { silent: true });
  }
  studioState.selectedSessionId = Number(jobId);
  studioState.selectedDraftIndex = 0;
  studioState.session = null;
  studioState.draftForm = null;
  studioState.draftDirty = false;
  studioState.importedResult = null;
  await loadSession(ctx, jobId);
  rerenderStudio(ctx);
}

/* ── Enqueue (paste / upload) ─────────────────────────────────── */

function validateClientFile(file) {
  if (!file || !file.name) return '文件为空';
  if (!ALLOWED_UPLOAD_PATTERN.test(file.name)) {
    return `不支持的文件类型：${file.name}`;
  }
  if (Number(file.size) <= 0) return `${file.name} 是空文件`;
  const textLike = /\.(txt|csv)$/i.test(file.name);
  const limit = textLike ? MAX_TEXT_BYTES : MAX_UPLOAD_BYTES;
  if (Number(file.size) > limit) {
    return `${file.name} 超过大小上限（${Math.round(limit / 1024 / 1024)}MB）`;
  }
  return '';
}

async function uploadFiles(ctx, fileList) {
  const files = Array.from(fileList || []);
  if (files.length === 0) return;
  const invalid = files.map(validateClientFile).filter(Boolean);
  if (invalid.length > 0) {
    studioState.error = invalid[0];
    ctx.toast(invalid[0], 'error');
    rerenderStudio(ctx);
    return;
  }
  studioState.error = '';
  studioState.busy = true;
  let enqueued = 0;
  try {
    for (const file of files.slice(0, 10)) {
      try {
        await ctx.api.uploadImportFile(file, studioState.uploadMethod);
        enqueued += 1;
      } catch (err) {
        if (err.status === 401) return;
        studioState.error = `${file.name} 上传失败：${err.message || '请重试'}`;
      }
    }
    if (enqueued > 0) {
      studioState.notice = `已入队 ${enqueued} 个文件，与手机端共用并行导入队列`;
      ctx.toast(studioState.notice, 'success');
    }
    await refreshOverview(ctx);
  } finally {
    studioState.busy = false;
    rerenderStudio(ctx);
  }
}

async function enqueuePaste(ctx) {
  const text = studioState.pasteText || '';
  if (!text.trim()) {
    ctx.toast('请先粘贴题目文本', 'info');
    return;
  }
  if (text.length > MAX_PASTE_CHARS) {
    ctx.toast(`粘贴文本过长（最多 ${MAX_PASTE_CHARS} 字符）`, 'error');
    return;
  }
  studioState.busy = true;
  studioState.error = '';
  try {
    await ctx.api.enqueuePasteImport({ text, method: studioState.pasteMethod });
    studioState.pasteText = '';
    studioState.notice = '粘贴文本已入队，解析完成后会出现在待校对列表';
    ctx.toast(studioState.notice, 'success');
    await refreshOverview(ctx);
  } catch (err) {
    if (err.status !== 401) studioState.error = err.message || '文本入队失败';
  } finally {
    studioState.busy = false;
    rerenderStudio(ctx);
  }
}

/* ── Quick edit of imported question ──────────────────────────── */

async function openQuestionEditor(ctx, questionId) {
  studioState.editBusy = true;
  try {
    const data = await ctx.api.getQuestionEdit(questionId);
    studioState.editingQuestion = data;
    studioState.editingForm = {
      sourceNumber: data.sourceNumber || '',
      type: data.type || 'SINGLE',
      stem: data.stem || '',
      options: Array.isArray(data.options) ? data.options.map((o) => ({ label: o.label || '', text: o.text || '' })) : [],
      answer: data.answer || '',
      acceptedAnswers: Array.isArray(data.acceptedAnswers) ? data.acceptedAnswers : [],
      explanation: data.explanation || '',
      tags: data.tags || '',
      knowledgePoint: data.knowledgePoint || '',
    };
  } catch (err) {
    if (err.status !== 401) ctx.toast(err.message || '加载题目失败', 'error');
  } finally {
    studioState.editBusy = false;
    rerenderStudio(ctx);
  }
}

async function saveQuestionEditor(ctx) {
  const question = studioState.editingQuestion;
  const form = studioState.editingForm;
  if (!question || !form || studioState.editBusy) return;
  studioState.editBusy = true;
  try {
    const updated = await ctx.api.saveQuestionEdit(question.id, formToPayload(form));
    studioState.editingQuestion = updated;
    studioState.notice = `已保存题目 #${updated.id}`;
    ctx.toast('题目已保存', 'success');
    const recent = await ctx.api.getRecentImported();
    studioState.recentQuestions = Array.isArray(recent?.questions) ? recent.questions : studioState.recentQuestions;
    if (studioState.importedResult?.questions) {
      studioState.importedResult.questions = studioState.importedResult.questions.map((q) =>
        Number(q.id) === Number(updated.id)
          ? { ...q, stem: updated.stem, type: updated.type, needsReview: updated.needsReview }
          : q,
      );
    }
  } catch (err) {
    if (err.status !== 401) ctx.toast(err.message || '保存题目失败', 'error');
  } finally {
    studioState.editBusy = false;
    rerenderStudio(ctx);
  }
}

async function markQuestionReviewed(ctx, questionId) {
  try {
    await ctx.api.setQuestionReview(questionId, false);
    studioState.notice = `已标记题目 #${questionId} 为已复核`;
    ctx.toast('已标记已复核', 'success');
    studioState.recentQuestions = studioState.recentQuestions.map((q) =>
      Number(q.id) === Number(questionId) ? { ...q, needsReview: false } : q,
    );
    if (studioState.importedResult?.questions) {
      studioState.importedResult.questions = studioState.importedResult.questions.map((q) =>
        Number(q.id) === Number(questionId) ? { ...q, needsReview: false } : q,
      );
    }
    if (studioState.editingQuestion && Number(studioState.editingQuestion.id) === Number(questionId)) {
      studioState.editingQuestion = { ...studioState.editingQuestion, needsReview: false };
    }
  } catch (err) {
    if (err.status !== 401) ctx.toast(err.message || '标记复核失败', 'error');
  } finally {
    rerenderStudio(ctx);
  }
}

/* ── Rendering ────────────────────────────────────────────────── */

function renderTypeBadge(type) {
  const label = TYPE_SHORT_LABELS[type] || type;
  return h('span', { className: `lib-badge is-type${type === 'X_PAIR' ? ' type-badge-xpair' : ''}` }, label);
}

function renderTaskBar() {
  if (!studioState.tasks.length) return null;
  const active = studioState.activeCount;
  return h(
    'section',
    {
      className: 'w2-import-taskbar',
      'aria-live': 'polite',
      dataset: { patchKey: 'import-taskbar' },
    },
    h(
      'div',
      { className: 'w2-import-taskbar-head' },
      icon('clipboardCheck', { size: 16 }),
      h('strong', null, active > 0 ? `并行导入队列 · ${active} 个进行中` : `最近导入任务 · ${studioState.tasks.length}`),
      h('span', { className: 'w2-import-taskbar-hint' }, '与手机端 ImportOcrCoordinator 共用队列'),
    ),
    h(
      'div',
      { className: 'w2-import-task-list' },
      ...studioState.tasks.map((task) =>
        h(
          'div',
          { className: `w2-import-task is-${String(task.status || '').toLowerCase()}` },
          h('span', { className: 'w2-import-task-name' }, task.fileName || '导入任务'),
          h(
            'span',
            { className: 'w2-import-task-progress' },
            task.status === 'QUEUED'
              ? `排队中${task.queuePosition ? `（第 ${task.queuePosition} 位）` : ''}`
              : task.status === 'FAILED'
                ? (task.error || '导入失败')
                : (task.progressText || '正在处理…'),
          ),
          task.status === 'RUNNING'
            ? h('span', { className: 'w2-import-progress-bar', 'aria-hidden': 'true' }, h('span', { className: 'w2-import-progress-fill' }))
            : null,
        ),
      ),
    ),
  );
}

function renderEnqueueCard(ctx, fileInput) {
  const openFilePicker = () => {
    const liveInput = document.getElementById('w2-import-file-input') || fileInput;
    if (liveInput && typeof liveInput.click === 'function') liveInput.click();
  };
  const dropzone = h(
    'div',
    {
      className: `w2-dropzone${studioState.dragActive ? ' is-dragover' : ''}`,
      role: 'button',
      tabindex: '0',
      onClick: openFilePicker,
      onKeydown: (e) => {
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault();
          openFilePicker();
        }
      },
      onDragover: (e) => {
        e.preventDefault();
        if (!studioState.dragActive) {
          studioState.dragActive = true;
          rerenderStudio(ctx);
        }
      },
      onDragleave: () => {
        if (studioState.dragActive) {
          studioState.dragActive = false;
          rerenderStudio(ctx);
        }
      },
      onDrop: (e) => {
        e.preventDefault();
        studioState.dragActive = false;
        if (e.dataTransfer?.files?.length) uploadFiles(ctx, e.dataTransfer.files);
        else rerenderStudio(ctx);
      },
    },
    h('span', { className: 'w2-dropzone-icon' }, icon('fileText', { size: 26 })),
    h('div', { className: 'w2-dropzone-title' }, '拖拽文件到此处，或点击选择'),
    h('div', { className: 'w2-dropzone-sub' }, 'PDF / Word / Excel / CSV / TXT / 图片（单文件最大 20MB，文本 2MB）'),
  );

  return h(
    'section',
    { className: 'card w2-import-enqueue', dataset: { patchKey: 'import-enqueue' } },
    h(
      'div',
      { className: 'w2-import-enqueue-col' },
      h('div', { className: 'w2-import-enqueue-head' }, h('h2', null, '上传文件'), h('span', null, '进入手机并行队列')),
      dropzone,
      h(
        'div',
        { className: 'w2-import-method-row' },
        h('label', { className: 'w2-field-inline' },
          h('span', null, '识别方式'),
          h(
            'select',
            {
              className: 'lib-select',
              'aria-label': '文件识别方式',
              value: studioState.uploadMethod,
              onChange: (e) => {
                studioState.uploadMethod = e.target.value;
              },
            },
            h('option', { value: 'LOCAL', selected: studioState.uploadMethod === 'LOCAL' }, '本地优先'),
            h('option', { value: 'AI', selected: studioState.uploadMethod === 'AI' }, 'AI 识别'),
          ),
        ),
        h('span', { className: 'w2-import-method-note' }, '图片固定走多模态 AI；PDF 自动判断文字层 / 扫描页'),
      ),
    ),
    h(
      'div',
      { className: 'w2-import-enqueue-col' },
      h('div', { className: 'w2-import-enqueue-head' }, h('h2', null, '粘贴文本'), h('span', null, '一键入队')),
      h(
        'textarea',
        {
          className: 'w2-paste-textarea',
          rows: '4',
          placeholder: '粘贴题目文本（支持多题、选项、答案与解析）…',
          value: studioState.pasteText,
          'aria-label': '粘贴题目文本',
          'data-patch-key': 'import-paste-text',
          onInput: (e) => {
            studioState.pasteText = e.target.value;
          },
        },
      ),
      h(
        'div',
        { className: 'w2-import-method-row' },
        h('label', { className: 'w2-field-inline' },
          h('span', null, '解析方式'),
          h(
            'select',
            {
              className: 'lib-select',
              'aria-label': '文本解析方式',
              onChange: (e) => {
                studioState.pasteMethod = e.target.value;
              },
            },
            h('option', { value: 'LOCAL', selected: studioState.pasteMethod === 'LOCAL' }, '本地解析'),
            h('option', { value: 'AI', selected: studioState.pasteMethod === 'AI' }, 'AI 解析'),
          ),
        ),
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-primary btn-sm',
            disabled: studioState.busy,
            onClick: () => enqueuePaste(ctx),
          },
          icon('send', { size: 14 }),
          '一键入队',
        ),
      ),
    ),
  );
}

function renderSessionList(ctx) {
  const sessions = studioState.sessions;
  return h(
    'aside',
    { className: 'w2-import-sessions', 'aria-label': '待校对会话列表' },
    h(
      'div',
      { className: 'w2-import-sessions-head' },
      h('h2', null, `待校对会话 ${sessions.length}`),
      h(
        'button',
        {
          type: 'button',
          className: 'icon-btn icon-btn-sm',
          title: '刷新',
          'aria-label': '刷新待校对会话',
          disabled: studioState.loading,
          onClick: () => refreshOverview(ctx, { forceSession: true }),
        },
        icon('refresh', { size: 15 }),
      ),
    ),
    sessions.length === 0
      ? h('div', { className: 'w2-import-sessions-empty' }, '暂无待校对会话。上传文件或粘贴文本后会自动出现在这里。')
      : h(
          'div',
          { className: 'w2-import-session-list' },
          ...sessions.map((s) => {
            const selected = Number(s.id) === Number(studioState.selectedSessionId);
            return h(
              'button',
              {
                type: 'button',
                className: `w2-import-session${selected ? ' is-selected' : ''}`,
                dataset: { patchKey: `import-session-${s.id}` },
                onClick: () => selectSession(ctx, s.id),
              },
              h('span', { className: 'w2-import-session-name' }, s.fileName || `会话 #${s.id}`),
              h(
                'span',
                { className: 'w2-import-session-meta' },
                s.corrupt
                  ? '草稿损坏'
                  : `${s.draftCount ?? s.recognizedCount ?? 0} 题 · 待确认 ${s.pendingCount ?? 0}` +
                    ((s.blockingCount ?? 0) > 0 ? ` · 需修正 ${s.blockingCount}` : ''),
              ),
              h(
                'span',
                { className: 'w2-import-session-tags' },
                h('span', { className: 'lib-badge is-bank' }, String(s.method || 'LOCAL')),
                s.ocrSource ? h('span', { className: 'lib-badge is-ai' }, String(s.ocrSource)) : null,
                s.hasPreview ? h('span', { className: 'lib-badge is-type' }, '可预览') : null,
              ),
            );
          }),
        ),
    h(
      'div',
      { className: 'w2-import-recent' },
      h('div', { className: 'w2-import-sessions-head' }, h('h2', null, '最近入库')),
      studioState.recentQuestions.length === 0
        ? h('div', { className: 'w2-import-sessions-empty' }, '暂无入库记录')
        : h(
            'div',
            { className: 'w2-import-recent-list' },
            ...studioState.recentQuestions.slice(0, 8).map((q) =>
              h(
                'div',
                { className: 'w2-import-recent-row', dataset: { patchKey: `recent-q-${q.id}` } },
                h(
                  'div',
                  { className: 'w2-import-recent-text' },
                  h('span', { className: 'w2-import-recent-stem' }, q.stem || `题目 #${q.id}`),
                  h(
                    'span',
                    { className: 'w2-import-recent-meta' },
                    `#${q.id} · ${q.bankName || '题库'}${q.needsReview ? ' · 待复核' : ''}`,
                  ),
                ),
                h(
                  'button',
                  {
                    type: 'button',
                    className: 'btn btn-ghost btn-xs',
                    onClick: () => openQuestionEditor(ctx, q.id),
                  },
                  icon('edit', { size: 12 }),
                  '编辑',
                ),
              ),
            ),
          ),
    ),
  );
}

function renderPreviewPane(ctx, draft) {
  const session = studioState.session;
  const preview = session?.preview || { type: 'none', pageCount: 0, pages: [] };
  const pageCount = Number(preview.pageCount) || 0;
  const currentPage = Math.min(Math.max(1, studioState.previewPage || 1), Math.max(1, pageCount));
  const previewUrl = preview.pages?.find((p) => Number(p.page) === currentPage)?.url || null;
  const draftImages = Array.isArray(draft?.images) ? draft.images : [];

  const imageNodes = [];
  if (preview.type !== 'none' && pageCount > 0 && previewUrl) {
    imageNodes.push(
      h('img', {
        className: 'w2-preview-image',
        src: `${previewUrl}?rev=${encodeURIComponent(String(session?.revision || 0))}`,
        alt: preview.type === 'pdf' ? `PDF 第 ${currentPage} 页` : `原图第 ${currentPage} 张`,
        style: {
          transform: `scale(${studioState.previewScale})`,
          transformOrigin: 'top center',
          transition: 'transform 120ms ease-out',
        },
      }),
    );
  } else if (draftImages.length > 0) {
    for (const img of draftImages) {
      const url = resolveSafeImageUrl(img.fileName, img.url);
      if (!url) continue;
      imageNodes.push(
        h(
          'button',
          {
            type: 'button',
            className: 'w2-preview-thumb-btn',
            onClick: () => ctx.openLightbox?.({ url, fileName: img.fileName || '' }),
          },
          h('img', { className: 'w2-preview-image', src: url, alt: '题目配图', loading: 'lazy' }),
        ),
      );
    }
  } else if (draft?.rawSnippet) {
    imageNodes.push(
      h(
        'pre',
        { className: 'w2-preview-snippet' },
        renderHighlightedText(draft.rawSnippet, [], String(draft.stem || '').trim()),
      ),
    );
  } else {
    imageNodes.push(
      h('div', { className: 'w2-preview-empty' },
        icon('eye', { size: 26 }),
        h('span', null, '当前草稿没有原图、PDF 页或识别片段'),
      ),
    );
  }

  return h(
    'section',
    { className: 'w2-import-preview', 'aria-label': '原文对照预览' },
    h(
      'div',
      { className: 'w2-preview-head' },
      h('h3', null, preview.type === 'pdf' ? 'PDF 原页' : preview.type === 'image' ? '原图 / 识别页' : (draft?.rawSnippet ? '识别原文' : '原文预览')),
      preview.type !== 'none' && pageCount > 0
        ? h(
            'div',
            { className: 'w2-preview-controls' },
            h(
              'button',
              {
                type: 'button',
                className: 'icon-btn icon-btn-sm',
                disabled: currentPage <= 1,
                'aria-label': '上一页',
                onClick: () => {
                  studioState.previewPage = Math.max(1, currentPage - 1);
                  studioState.previewScale = 1;
                  rerenderStudio(ctx);
                },
              },
              icon('back', { size: 14 }),
            ),
            h('span', { className: 'w2-preview-page' }, `${currentPage} / ${pageCount}`),
            h(
              'button',
              {
                type: 'button',
                className: 'icon-btn icon-btn-sm',
                disabled: currentPage >= pageCount,
                'aria-label': '下一页',
                onClick: () => {
                  studioState.previewPage = Math.min(pageCount, currentPage + 1);
                  studioState.previewScale = 1;
                  rerenderStudio(ctx);
                },
              },
              icon('next', { size: 14 }),
            ),
            h(
              'button',
              {
                type: 'button',
                className: 'icon-btn icon-btn-sm',
                'aria-label': '缩小',
                disabled: studioState.previewScale <= 1,
                onClick: () => {
                  studioState.previewScale = Math.max(1, Number(studioState.previewScale) - 0.25);
                  rerenderStudio(ctx);
                },
              },
              icon('zoomOut', { size: 14 }),
            ),
            h('span', { className: 'w2-preview-zoom' }, `${Math.round(studioState.previewScale * 100)}%`),
            h(
              'button',
              {
                type: 'button',
                className: 'icon-btn icon-btn-sm',
                'aria-label': '放大',
                disabled: studioState.previewScale >= 4,
                onClick: () => {
                  studioState.previewScale = Math.min(4, Number(studioState.previewScale) + 0.25);
                  rerenderStudio(ctx);
                },
              },
              icon('zoomIn', { size: 14 }),
            ),
          )
        : null,
    ),
    h('div', { className: `w2-preview-canvas is-${preview.type || 'none'}` }, ...imageNodes),
    h(
      'div',
      { className: 'w2-preview-foot' },
      h('span', null, draft?.sourcePage ? `本题来源：第 ${draft.sourcePage} 页` : '暂未定位来源页'),
      h('span', null, '滚轮/按钮缩放，仅用于校对对照'),
    ),
  );
}

function renderDraftChips(ctx, drafts) {
  return h(
    'div',
    { className: 'w2-draft-chips', role: 'tablist', 'aria-label': '草稿快速切换' },
    ...drafts.map((draft, index) => {
      const selected = index === studioState.selectedDraftIndex;
      const needsFix = Boolean(draft.blockingReason);
      const pending = Boolean(draft.needsReview);
      return h(
        'button',
        {
          type: 'button',
          role: 'tab',
          'aria-selected': String(selected),
          className: `w2-draft-chip${selected ? ' is-selected' : ''}${needsFix ? ' is-blocking' : pending ? ' is-pending' : ' is-confirmed'}`,
          dataset: { patchKey: `import-draft-chip-${index}` },
          onClick: () => selectDraft(ctx, index),
        },
        needsFix ? '!' : pending ? '?' : '✓',
        h('span', null, ` #${draft.sourceNumber || (index + 1)}`),
      );
    }),
  );
}

function renderDraftForm(ctx, draft) {
  const form = studioState.draftForm;
  if (!draft || !form) return h('div', { className: 'empty-card' }, '暂无可编辑草稿');
  const type = String(form.type || 'SINGLE');
  const isChoice = type === 'SINGLE' || type === 'MULTI';
  const isFill = type === 'FILL';

  const optionsEditor = isChoice
    ? h(
        'div',
        { className: 'w2-options-editor' },
        ...(form.options || []).map((option, index) =>
          h(
            'div',
            { className: 'w2-option-row', dataset: { patchKey: `import-option-${index}` } },
            h('input', {
              className: 'w2-input w2-option-label-input',
              value: option.label || '',
              placeholder: 'A',
              'aria-label': `选项 ${index + 1} 字母`,
              onInput: (e) => {
                form.options[index].label = e.target.value;
                studioState.draftDirty = true;
                scheduleDraftSave(ctx);
              },
            }),
            h('input', {
              className: 'w2-input w2-option-text-input',
              value: option.text || '',
              placeholder: `选项 ${index + 1} 内容`,
              'aria-label': `选项 ${index + 1} 内容`,
              onInput: (e) => {
                form.options[index].text = e.target.value;
                studioState.draftDirty = true;
                scheduleDraftSave(ctx);
              },
            }),
            h(
              'button',
              {
                type: 'button',
                className: 'icon-btn icon-btn-sm',
                'aria-label': '删除选项',
                onClick: () => {
                  form.options.splice(index, 1);
                  studioState.draftDirty = true;
                  rerenderStudio(ctx);
                },
              },
              icon('close', { size: 14 }),
            ),
          ),
        ),
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-ghost btn-xs',
            onClick: () => {
              if (!Array.isArray(form.options)) form.options = [];
              if (form.options.length >= 8) return;
              const nextLabel = String.fromCharCode(65 + form.options.length);
              form.options.push({ label: nextLabel, text: '' });
              studioState.draftDirty = true;
              rerenderStudio(ctx);
            },
          },
          icon('plus', { size: 12 }),
          '添加选项',
        ),
      )
    : null;

  return h(
    'div',
    { className: 'w2-import-form-inner' },
    h(
      'div',
      { className: 'w2-draft-summary-row' },
      renderTypeBadge(type),
      draft.duplicate
        ? h('span', { className: 'lib-badge is-wrong' }, `重复题 · ${draft.duplicate.reason === 'EXISTING_IN_BANK' ? '题库已有' : '批次重复'}`)
        : null,
      draft.blockingReason
        ? h('span', { className: 'w2-blocking-reason' }, draft.blockingReason)
        : null,
      h(
        'span',
        { className: `w2-draft-state ${draft.needsReview ? 'is-pending' : 'is-confirmed'}` },
        draft.needsReview ? '待确认' : '已确认',
      ),
    ),
    h(
      'div',
      { className: 'w2-form-grid' },
      h(
        'label',
        { className: 'w2-field' },
        h('span', null, '题号'),
        h('input', {
          className: 'w2-input',
          value: form.sourceNumber || '',
          'data-patch-key': 'import-source-number',
          onInput: (e) => {
            setFormField('sourceNumber', e.target.value);
            scheduleDraftSave(ctx);
          },
        }),
      ),
      h(
        'label',
        { className: 'w2-field' },
        h('span', null, '题型'),
        h(
          'select',
          {
            className: 'w2-input',
            'aria-label': '题型',
            'data-patch-key': 'import-type',
            onChange: (e) => {
              const nextType = e.target.value;
              form.type = nextType;
              if ((nextType === 'SINGLE' || nextType === 'MULTI') && (!form.options || form.options.length < 2)) {
                form.options = [
                  { label: 'A', text: form.options?.[0]?.text || '' },
                  { label: 'B', text: form.options?.[1]?.text || '' },
                ];
              }
              if (nextType === 'JUDGE' && !form.answer) form.answer = 'true';
              studioState.draftDirty = true;
              rerenderStudio(ctx);
            },
          },
          ...QUESTION_DISPLAY_TYPES.filter((t) => t !== 'X_PAIR').map((t) =>
            h('option', { value: t, selected: type === t }, TYPE_LABELS[t] || t),
          ),
        ),
      ),
    ),
    h(
      'label',
      { className: 'w2-field' },
      h('span', null, '题干'),
      h('textarea', {
        className: 'w2-input w2-textarea',
        rows: '4',
        value: form.stem || '',
        'data-patch-key': 'import-stem',
        onInput: (e) => {
          setFormField('stem', e.target.value);
          scheduleDraftSave(ctx);
        },
      }),
    ),
    optionsEditor,
    h(
      'div',
      { className: 'w2-form-grid' },
      h(
        'label',
        { className: 'w2-field' },
        h('span', null, type === 'JUDGE' ? '答案（true / false）' : '答案'),
        h('input', {
          className: 'w2-input',
          value: form.answer || '',
          placeholder: type === 'MULTI' ? '如 ABC' : type === 'JUDGE' ? 'true / false' : '如 A 或填空答案',
          'data-patch-key': 'import-answer',
          onInput: (e) => {
            setFormField('answer', e.target.value);
            scheduleDraftSave(ctx);
          },
        }),
      ),
      h(
        'label',
        { className: 'w2-field' },
        h('span', null, '知识点'),
        h('input', {
          className: 'w2-input',
          value: form.knowledgePoint || '',
          'data-patch-key': 'import-knowledge',
          onInput: (e) => {
            setFormField('knowledgePoint', e.target.value);
            scheduleDraftSave(ctx);
          },
        }),
      ),
    ),
    isFill
      ? h(
          'label',
          { className: 'w2-field' },
          h('span', null, '可接受答案（每空一行，多个别名用 | 分隔）'),
          h('textarea', {
            className: 'w2-input w2-textarea',
            rows: '2',
            value: acceptedAnswersToText(form.acceptedAnswers),
            'data-patch-key': 'import-accepted',
            onInput: (e) => {
              form.acceptedAnswers = parseAcceptedAnswersText(e.target.value);
              studioState.draftDirty = true;
              scheduleDraftSave(ctx);
            },
          }),
        )
      : null,
    h(
      'label',
      { className: 'w2-field' },
      h('span', null, '解析'),
      h('textarea', {
        className: 'w2-input w2-textarea',
        rows: '3',
        value: form.explanation || '',
        'data-patch-key': 'import-explanation',
        onInput: (e) => {
          setFormField('explanation', e.target.value);
          scheduleDraftSave(ctx);
        },
      }),
    ),
    h(
      'label',
      { className: 'w2-field' },
      h('span', null, '标签'),
      h('input', {
        className: 'w2-input',
        value: form.tags || '',
        placeholder: '用空格或逗号分隔',
        'data-patch-key': 'import-tags',
        onInput: (e) => {
          setFormField('tags', e.target.value);
          scheduleDraftSave(ctx);
        },
      }),
    ),
  );
}

function renderTargetControls(ctx) {
  const session = studioState.session;
  if (!session) return null;
  const banks = studioState.banks;
  const targetBankId = session.targetBankId ?? null;
  const chapters = targetBankId !== null
    ? (studioState.chaptersByBank.get(String(targetBankId)) || [])
    : [];
  return h(
    'div',
    { className: 'w2-import-target' },
    h(
      'label',
      { className: 'w2-field-inline' },
      h('span', null, '入库到'),
      h(
        'select',
        {
          className: 'lib-select',
          'aria-label': '目标题库',
          value: targetBankId === null ? '' : String(targetBankId),
          onChange: (e) => {
            const next = e.target.value ? Number(e.target.value) : null;
            updateTarget(ctx, {
              bankId: next,
              chapterId: null,
              newBankName: next === null ? (session.newBankName || session.fileName.replace(/\.[^.]+$/, '')) : '',
            });
          },
        },
        h('option', { value: '', selected: targetBankId === null }, '新建题库'),
        ...banks.map((b) =>
          h('option', { value: String(b.id), selected: Number(b.id) === Number(targetBankId) }, b.name),
        ),
      ),
    ),
    targetBankId === null
      ? h(
          'label',
          { className: 'w2-field-inline' },
          h('span', null, '新题库名'),
          h('input', {
            className: 'w2-input',
            value: session.newBankName || '',
            placeholder: '例如：内科学复习题集',
            'data-patch-key': 'import-new-bank-name',
            onChange: (e) => {
              updateTarget(ctx, { bankId: null, chapterId: null, newBankName: e.target.value });
            },
            onBlur: (e) => {
              if (e.target.value !== (session.newBankName || '')) {
                updateTarget(ctx, { bankId: null, chapterId: null, newBankName: e.target.value });
              }
            },
          }),
        )
      : h(
          'label',
          { className: 'w2-field-inline' },
          h('span', null, '章节'),
          h(
            'select',
            {
              className: 'lib-select',
              'aria-label': '目标章节',
              value: session.targetChapterId === null || session.targetChapterId === undefined ? '' : String(session.targetChapterId),
              onChange: (e) => {
                const next = e.target.value ? Number(e.target.value) : null;
                updateTarget(ctx, { bankId: targetBankId, chapterId: next, newBankName: '' });
              },
            },
            h('option', { value: '', selected: session.targetChapterId == null }, '未分类'),
            ...chapters.map((ch) =>
              h('option', { value: String(ch.id), selected: Number(ch.id) === Number(session.targetChapterId) }, ch.name),
            ),
          ),
        ),
  );
}

function renderImportedResult(ctx) {
  const result = studioState.importedResult;
  if (!result || !Array.isArray(result.questions) || result.questions.length === 0) return null;
  const bankName = studioState.banks.find((b) => Number(b.id) === Number(result.bankId))?.name || `题库 #${result.bankId}`;
  return h(
    'section',
    { className: 'card w2-import-result', dataset: { patchKey: 'import-result' } },
    h(
      'div',
      { className: 'w2-import-result-head' },
      icon('checkCircle', { size: 17 }),
      h('strong', null, `已入库 ${result.questions.length} 题 → ${bankName}`),
      h(
        'button',
        { type: 'button', className: 'icon-btn icon-btn-sm', 'aria-label': '关闭入库结果', onClick: () => {
          studioState.importedResult = null;
          rerenderStudio(ctx);
        } },
        icon('close', { size: 14 }),
      ),
    ),
    h(
      'div',
      { className: 'w2-import-result-list' },
      ...result.questions.map((q) =>
        h(
          'div',
          { className: 'w2-import-result-row', dataset: { patchKey: `result-q-${q.id}` } },
          h(
            'div',
            { className: 'w2-import-result-text' },
            h('span', { className: 'w2-import-result-stem' }, q.stem || `题目 #${q.id}`),
            h('span', { className: 'w2-import-result-meta' }, `#${q.id} · ${TYPE_LABELS[q.type] || q.type}${q.needsReview ? ' · 待复核' : ''}`),
          ),
          h(
            'button',
            { type: 'button', className: 'btn btn-secondary btn-xs', onClick: () => openQuestionEditor(ctx, q.id) },
            icon('edit', { size: 12 }),
            '快速编辑',
          ),
          q.needsReview
            ? h(
                'button',
                { type: 'button', className: 'btn btn-ghost btn-xs', onClick: () => markQuestionReviewed(ctx, q.id) },
                icon('check', { size: 12 }),
                '标记已复核',
              )
            : h('span', { className: 'lib-badge is-type' }, '已复核'),
        ),
      ),
    ),
  );
}

function renderQuickEdit(ctx) {
  const question = studioState.editingQuestion;
  const form = studioState.editingForm;
  if (!question || !form) return null;
  const type = String(form.type || question.type || 'SINGLE');
  const isChoice = type === 'SINGLE' || type === 'MULTI';
  return h(
    'section',
    { className: 'card w2-quick-edit', dataset: { patchKey: 'import-quick-edit' } },
    h(
      'div',
      { className: 'w2-quick-edit-head' },
      icon('edit', { size: 16 }),
      h('strong', null, `快速编辑已入库题目 #${question.id}`),
      question.needsReview ? h('span', { className: 'lib-badge is-warn' }, '待复核') : h('span', { className: 'lib-badge is-type' }, '已复核'),
      h('span', { className: 'w2-spacer' }),
      question.needsReview
        ? h(
            'button',
            { type: 'button', className: 'btn btn-secondary btn-xs', disabled: studioState.editBusy, onClick: () => markQuestionReviewed(ctx, question.id) },
            '标记已复核',
          )
        : null,
      h(
        'button',
        { type: 'button', className: 'btn btn-primary btn-xs', disabled: studioState.editBusy, onClick: () => saveQuestionEditor(ctx) },
        studioState.editBusy ? '保存中…' : '保存修改',
      ),
      h(
        'button',
        {
          type: 'button',
          className: 'icon-btn icon-btn-sm',
          'aria-label': '关闭快速编辑',
          onClick: () => {
            studioState.editingQuestion = null;
            studioState.editingForm = null;
            rerenderStudio(ctx);
          },
        },
        icon('close', { size: 14 }),
      ),
    ),
    h(
      'div',
      { className: 'w2-form-grid' },
      h(
        'label',
        { className: 'w2-field' },
        h('span', null, '题型'),
        h(
          'select',
          {
            className: 'w2-input',
            onChange: (e) => {
              form.type = e.target.value;
              if ((form.type === 'SINGLE' || form.type === 'MULTI') && (!form.options || form.options.length < 2)) {
                form.options = [{ label: 'A', text: '' }, { label: 'B', text: '' }];
              }
              rerenderStudio(ctx);
            },
          },
          ...QUESTION_DISPLAY_TYPES.filter((t) => t !== 'X_PAIR').map((t) =>
            h('option', { value: t, selected: type === t }, TYPE_LABELS[t] || t),
          ),
        ),
      ),
      h(
        'label',
        { className: 'w2-field' },
        h('span', null, '答案'),
        h('input', {
          className: 'w2-input',
          value: form.answer || '',
          onInput: (e) => { form.answer = e.target.value; },
        }),
      ),
    ),
    h(
      'label',
      { className: 'w2-field' },
      h('span', null, '题干'),
      h('textarea', {
        className: 'w2-input w2-textarea',
        rows: '3',
        value: form.stem || '',
        onInput: (e) => { form.stem = e.target.value; },
      }),
    ),
    isChoice && Array.isArray(form.options) && form.options.length > 0
      ? h(
          'div',
          { className: 'w2-options-editor' },
          ...form.options.map((option, index) =>
            h(
              'div',
              { className: 'w2-option-row' },
              h('input', {
                className: 'w2-input w2-option-label-input',
                value: option.label || '',
                'aria-label': `选项 ${index + 1} 字母`,
                onInput: (e) => { option.label = e.target.value; },
              }),
              h('input', {
                className: 'w2-input w2-option-text-input',
                value: option.text || '',
                'aria-label': `选项 ${index + 1} 内容`,
                onInput: (e) => { option.text = e.target.value; },
              }),
            ),
          ),
        )
      : null,
    h(
      'label',
      { className: 'w2-field' },
      h('span', null, '解析'),
      h('textarea', {
        className: 'w2-input w2-textarea',
        rows: '2',
        value: form.explanation || '',
        onInput: (e) => { form.explanation = e.target.value; },
      }),
    ),
  );
}

function renderEditor(ctx) {
  const session = studioState.session;
  if (!session) {
    return h(
      'section',
      { className: 'w2-import-editor' },
      renderImportedResult(ctx),
      renderQuickEdit(ctx),
      h(
        'div',
        { className: 'empty-card w2-import-empty' },
        icon('clipboardCheck', { size: 30, className: 'empty-icon' }),
        h('div', { className: 'empty-title' }, '选择一个待校对会话开始校对'),
        h('div', { className: 'empty-sub' }, '也可以在左侧粘贴文本或拖拽文件入队，进度会实时同步到本页。'),
      ),
    );
  }

  const drafts = Array.isArray(session.drafts) ? session.drafts : [];
  const draft = drafts[studioState.selectedDraftIndex] || null;
  const dupCount = Number(session.duplicates?.total) || 0;
  const blockingCount = Number(session.blockingCount) || 0;
  const pendingCount = Number(session.pendingCount) || 0;

  return h(
    'section',
    { className: 'w2-import-editor' },
    h(
      'div',
      { className: 'w2-import-editor-head' },
      h(
        'div',
        { className: 'w2-import-editor-title' },
        h('h2', null, session.fileName || `会话 #${session.id}`),
        h(
          'span',
          { className: 'w2-import-editor-meta' },
          `${drafts.length} 题 · 需修正 ${blockingCount} · 待确认 ${pendingCount}` +
            (dupCount > 0 ? ` · 重复 ${dupCount}` : '') +
            ` · rev ${session.revision}`,
        ),
      ),
      h(
        'div',
        { className: 'w2-import-editor-actions' },
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-secondary btn-sm',
            disabled: studioState.busy || studioState.saving,
            onClick: () => refreshOverview(ctx, { forceSession: true }),
          },
          icon('refresh', { size: 14 }),
          '刷新',
        ),
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-secondary btn-sm',
            disabled: studioState.busy || dupCount === 0,
            onClick: () => skipDuplicateDrafts(ctx),
          },
          icon('copy', { size: 14 }),
          `跳过重复 ${dupCount}`,
        ),
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-primary btn-sm',
            disabled: studioState.busy || drafts.length === 0,
            onClick: () => confirmAllDrafts(ctx),
          },
          icon('checkSquare', { size: 14 }),
          '批量确认入库',
        ),
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-ghost btn-sm is-danger',
            disabled: studioState.busy,
            onClick: () => deleteSelectedSession(ctx),
          },
          icon('trash', { size: 14 }),
          '删除会话',
        ),
      ),
    ),
    renderTargetControls(ctx),
    h(
      'div',
      { className: 'w2-import-banners' },
      studioState.conflict
        ? h(
            'div',
            { className: 'w2-import-banner is-warn' },
            icon('alert', { size: 15 }),
            h('span', null, '草稿已在手机端或其他页面修改。请刷新最新版本后再继续编辑。'),
            h(
              'button',
              {
                type: 'button',
                className: 'btn btn-secondary btn-xs',
                onClick: async () => {
                  studioState.conflict = false;
                  studioState.draftDirty = false;
                  await loadSession(ctx, session.id, { silent: true });
                  rerenderStudio(ctx);
                },
              },
              '刷新最新',
            ),
          )
        : null,
      studioState.error
        ? h('div', { className: 'w2-import-banner is-error' }, icon('alert', { size: 15 }), h('span', null, studioState.error))
        : null,
      studioState.notice
        ? h('div', { className: 'w2-import-banner is-info' }, icon('info', { size: 15 }), h('span', null, studioState.notice))
        : null,
    ),
    renderImportedResult(ctx),
    renderQuickEdit(ctx),
    drafts.length === 0
      ? h('div', { className: 'empty-card' }, '该会话已没有待校对草稿')
      : h(
          'div',
          { className: 'w2-import-panes' },
          renderPreviewPane(ctx, draft),
          h(
            'div',
            { className: 'w2-import-form' },
            renderDraftChips(ctx, drafts),
            h(
              'div',
              { className: 'w2-draft-nav' },
              h(
                'button',
                {
                  type: 'button',
                  className: 'btn btn-secondary btn-sm',
                  disabled: studioState.selectedDraftIndex <= 0,
                  onClick: () => selectDraft(ctx, studioState.selectedDraftIndex - 1),
                },
                icon('back', { size: 14 }),
                '上一题',
              ),
              h(
                'span',
                { className: 'w2-draft-nav-info' },
                `第 ${studioState.selectedDraftIndex + 1} / ${drafts.length} 题`,
              ),
              h(
                'button',
                {
                  type: 'button',
                  className: 'btn btn-secondary btn-sm',
                  disabled: studioState.selectedDraftIndex >= drafts.length - 1,
                  onClick: () => selectDraft(ctx, studioState.selectedDraftIndex + 1),
                },
                '下一题',
                icon('next', { size: 14 }),
              ),
            ),
            renderDraftForm(ctx, draft),
            h(
              'div',
              { className: 'w2-import-form-actions' },
              h(
                'button',
                {
                  type: 'button',
                  className: 'btn btn-secondary btn-sm',
                  disabled: studioState.saving || studioState.busy || studioState.conflict,
                  onClick: () => saveDraft(ctx, { silent: false }),
                },
                studioState.saving ? '保存中…' : '保存草稿',
              ),
              h(
                'button',
                {
                  type: 'button',
                  className: 'btn btn-ghost btn-sm',
                  disabled: studioState.busy,
                  onClick: () => skipSelectedDraft(ctx),
                },
                icon('slash', { size: 14 }),
                '跳过此题',
              ),
              h('span', { className: 'w2-spacer' }),
              h(
                'button',
                {
                  type: 'button',
                  className: 'btn btn-secondary btn-sm',
                  disabled: studioState.busy,
                  onClick: () => confirmSelectedDraft(ctx, { advance: false }),
                },
                icon('check', { size: 14 }),
                '确认入库',
              ),
              h(
                'button',
                {
                  type: 'button',
                  className: 'btn btn-primary btn-sm',
                  disabled: studioState.busy,
                  onClick: () => confirmSelectedDraft(ctx, { advance: true }),
                },
                icon('arrowRight', { size: 14 }),
                '确认并下一题',
              ),
            ),
          ),
        ),
  );
}

/**
 * Render the Import Studio into `root`. Uses patchRoot so polling / autosave /
 * task updates never destroy focused inputs or scroll position.
 */
export function renderImportStudio(root, ctx) {
  const fileInput = h('input', {
    id: 'w2-import-file-input',
    type: 'file',
    multiple: true,
    accept: '.pdf,.doc,.docx,.xls,.xlsx,.csv,.txt,.jpg,.jpeg,.png,.webp,.bmp,.gif,.heic,.heif',
    hidden: true,
    'aria-label': '选择导入文件',
    onChange: (e) => {
      const files = e.target.files;
      if (files && files.length > 0) uploadFiles(ctx, files);
      e.target.value = '';
    },
  });

  const page = h(
    'div',
    { className: 'w2-import-page' },
    h(
      'header',
      { className: 'w2-import-header' },
      h(
        'div',
        { className: 'w2-import-title-wrap' },
        h('h1', { className: 'lib-page-title' }, '电脑导题 · 校对工作台'),
        h('p', { className: 'w2-import-subtitle' }, '与手机端共用导入队列与待校对草稿：拖拽文件或粘贴文本入队，实时对照原图/PDF 页校对并入库。'),
      ),
      h(
        'div',
        { className: 'w2-import-header-actions' },
        h('span', { className: 'w2-import-keyhint' }, 'Ctrl / ⌘ + K 唤起命令面板'),
        h(
          'button',
          {
            type: 'button',
            className: 'btn btn-secondary btn-sm',
            disabled: studioState.loading,
            onClick: () => refreshOverview(ctx, { forceSession: true }),
          },
          icon('refresh', { size: 14 }),
          studioState.loading ? '刷新中…' : '刷新',
        ),
      ),
    ),
    renderEnqueueCard(ctx, fileInput),
    fileInput,
    renderTaskBar(),
    h('div', { className: 'w2-import-workspace' }, renderSessionList(ctx), renderEditor(ctx)),
  );

  patchRoot(root, page);

  if (!studioState.loaded && !studioState.loading) {
    refreshOverview(ctx);
  } else {
    schedulePoll(ctx);
  }
}
