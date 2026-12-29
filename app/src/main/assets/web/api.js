/**
 * REST API client for Linti LAN Web V2 server.
 * Zero external dependencies; uses same-origin HttpOnly session cookies.
 * Implements gentle 2-strike disconnect detection and exponential backoff reconnect.
 */

const IMAGE_FILE_PATTERN = /^[0-9a-f]{64}\.(jpg|png)$/;
const DEFAULT_TIMEOUT_MS = 15000;
const AI_TIMEOUT_MS = 90000;
const RECONNECT_DELAYS_MS = [2000, 4000, 8000, 15000];

export class ApiError extends Error {
  /**
   * @param {string} message
   * @param {number} status
   * @param {string} code
   * @param {Record<string, any> | null} data
   */
  constructor(message, status = 0, code = 'NETWORK_ERROR', data = null) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
    this.data = data;
  }
}

export function generateSubmissionId() {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  const bytes = new Uint8Array(16);
  if (typeof crypto !== 'undefined' && typeof crypto.getRandomValues === 'function') {
    crypto.getRandomValues(bytes);
  } else {
    for (let i = 0; i < 16; i += 1) {
      bytes[i] = Math.floor(Math.random() * 256);
    }
  }
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}

/**
 * Validate question image URL before putting it in <img src>.
 * @param {string | undefined | null} fileName
 * @param {string | undefined | null} rawUrl
 * @returns {string | null}
 */
export function resolveSafeImageUrl(fileName, rawUrl) {
  if (typeof fileName === 'string' && IMAGE_FILE_PATTERN.test(fileName)) {
    return `/api/images/${fileName}`;
  }
  if (typeof rawUrl === 'string' && rawUrl.startsWith('/api/images/')) {
    const tail = rawUrl.slice('/api/images/'.length);
    if (IMAGE_FILE_PATTERN.test(tail)) {
      return `/api/images/${tail}`;
    }
  }
  return null;
}

/**
 * @param {{
 *   getSessionScope?: () => string | null,
 *   onUnauthorized?: (err: ApiError) => void,
 *   onConnectionChange?: (status: 'connected' | 'reconnecting' | 'disconnected', info?: { failures: number, restored: boolean }) => void,
 * }} callbacks
 */
export function createApiClient(callbacks = {}) {
  const { onUnauthorized, onConnectionChange } = callbacks;

  let consecutiveFailures = 0;
  let connectionStatus = 'connected'; // 'connected' | 'reconnecting' | 'disconnected'
  let reconnectAttempt = 0;
  let reconnectTimer = null;
  let probeInFlight = false;

  function emitConnection(nextStatus, restored = false) {
    if (nextStatus === connectionStatus && !restored) return;
    connectionStatus = nextStatus;
    if (typeof onConnectionChange === 'function') {
      onConnectionChange(nextStatus, { failures: consecutiveFailures, restored });
    }
  }

  function clearReconnectTimer() {
    if (reconnectTimer !== null) {
      window.clearTimeout(reconnectTimer);
      reconnectTimer = null;
    }
  }

  function markSuccess() {
    const wasDisconnected = connectionStatus === 'disconnected';
    consecutiveFailures = 0;
    reconnectAttempt = 0;
    clearReconnectTimer();
    emitConnection('connected', wasDisconnected);
  }

  function scheduleReconnect() {
    if (reconnectTimer !== null) return;
    const idx = Math.min(reconnectAttempt, RECONNECT_DELAYS_MS.length - 1);
    const delay = RECONNECT_DELAYS_MS[idx];
    reconnectAttempt += 1;
    reconnectTimer = window.setTimeout(async () => {
      reconnectTimer = null;
      if (connectionStatus === 'connected' || probeInFlight) return;
      probeInFlight = true;
      try {
        const res = await request('/api/auth/status', {
          method: 'GET',
          ignoreAuthRedirect: true,
          timeoutMs: 6000,
          silentConnection: false,
        });
        if (res && res.authenticated === false && typeof onUnauthorized === 'function') {
          onUnauthorized(new ApiError('会话已失效，请重新输入配对码', 401, 'UNAUTHORIZED', res));
        }
      } catch {
        // markNetworkFailure already scheduled the next backoff attempt.
      } finally {
        probeInFlight = false;
      }
    }, delay);
  }

  function markNetworkFailure() {
    consecutiveFailures += 1;
    if (consecutiveFailures >= 2) {
      emitConnection('disconnected', false);
    } else {
      emitConnection('reconnecting', false);
    }
    scheduleReconnect();
  }

  /**
   * @param {string} path
   * @param {{
   *   method?: string,
   *   body?: any,
   *   rawBody?: BodyInit,
   *   extraHeaders?: Record<string, string>,
   *   timeoutMs?: number,
   *   ignoreAuthRedirect?: boolean,
   *   silentConnection?: boolean,
   * }} [options]
   */
  async function request(path, options = {}) {
    const {
      method = 'GET',
      body,
      rawBody,
      extraHeaders,
      timeoutMs = DEFAULT_TIMEOUT_MS,
      ignoreAuthRedirect = false,
      silentConnection = false,
    } = options;

    const controller = new AbortController();
    const timer = window.setTimeout(() => controller.abort(), timeoutMs);

    /** @type {RequestInit} */
    const init = {
      method,
      credentials: 'same-origin',
      headers: {
        Accept: 'application/json',
        'X-Linti-Client': '1',
      },
      signal: controller.signal,
    };

    const scope = callbacks.getSessionScope?.();
    if (
      scope &&
      method !== 'GET' &&
      (path.startsWith('/api/exam/') || path.startsWith('/api/import/') || path.startsWith('/api/questions/'))
    ) {
      init.headers['X-Linti-Session-Scope'] = scope;
    }

    if (extraHeaders && typeof extraHeaders === 'object') {
      for (const [key, value] of Object.entries(extraHeaders)) {
        if (value !== undefined && value !== null) init.headers[key] = String(value);
      }
    }
    if (rawBody !== undefined && rawBody !== null) {
      init.body = rawBody;
    } else if (body !== undefined) {
      init.headers['Content-Type'] = 'application/json';
      init.body = JSON.stringify(body);
    }

    let response;
    let payload = null;
    try {
      response = await fetch(path, init);
      // Keep the timeout active while reading the body. A phone can sleep after headers.
      const contentType = response.headers.get('content-type') || '';
      if (contentType.includes('application/json')) {
        payload = await response.json();
      } else {
        const text = await response.text();
        payload = text ? { raw: text } : null;
      }
      if (response.ok && path === '/api/auth/status' && typeof payload?.authenticated !== 'boolean') {
        throw new Error('Missing authentication status');
      }
      if (response.ok && path === '/api/practice/submit' && typeof payload?.isCorrect !== 'boolean') {
        throw new Error('Missing grading result');
      }
    } catch (cause) {
      window.clearTimeout(timer);
      if (!silentConnection) {
        markNetworkFailure();
      }
      const aborted = cause && cause.name === 'AbortError';
      throw new ApiError(
        aborted ? '请求超时，请检查与手机的网络连接' : '无法连接到手机服务，请确认在同一局域网且服务已开启',
        0,
        aborted ? 'TIMEOUT' : 'NETWORK_ERROR',
        null,
      );
    } finally {
      window.clearTimeout(timer);
    }

    // Never launch recovery writes before validating the authenticated probe.
    const expected = response.ok && path === '/api/auth/status' && callbacks.getSessionScope?.();
    if (expected && payload?.authenticated && payload.sessionScope !== expected) {
      const changed = new ApiError('配对已变更，请重新连接', 401, 'SESSION_CHANGED', null);
      onUnauthorized?.(changed);
      clearReconnectTimer();
      throw changed;
    }
    if (response.status === 401 || (expected && payload?.authenticated === false)) {
      clearReconnectTimer();
    } else if (!silentConnection && path === '/api/auth/status' && !response.ok) {
      markNetworkFailure();
    } else if (!silentConnection) {
      markSuccess();
    }

    if (!response.ok) {
      const message = (payload && typeof payload.error === 'string' && payload.error)
        ? payload.error
        : `请求失败 (${response.status})`;
      const code = (payload && typeof payload.code === 'string' && payload.code)
        ? payload.code
        : `HTTP_${response.status}`;
      const apiErr = new ApiError(message, response.status, code, payload);
      if (payload && typeof payload === 'object') {
        if ('latestDraft' in payload) apiErr.latestDraft = payload.latestDraft ?? null;
        if ('reason' in payload) apiErr.reason = payload.reason ?? null;
        if ('activeDraft' in payload) apiErr.activeDraft = payload.activeDraft ?? null;
      }
      if (response.status === 401 && !ignoreAuthRedirect && typeof onUnauthorized === 'function') {
        onUnauthorized(apiErr);
      }
      throw apiErr;
    }

    return payload;
  }

  function appendQueryParams(qs, params) {
    if (!params || typeof params !== 'object') return;
    for (const [k, v] of Object.entries(params)) {
      if (v === undefined || v === null || v === '') continue;
      if (Array.isArray(v)) {
        if (v.length > 0) qs.set(k, v.join(','));
      } else {
        qs.set(k, String(v));
      }
    }
  }

  async function retryNow() {
    clearReconnectTimer();
    reconnectAttempt = 0;
    probeInFlight = true;
    try {
      const res = await request('/api/auth/status', {
        method: 'GET',
        ignoreAuthRedirect: true,
        timeoutMs: 6000,
        silentConnection: false,
      });
      return res;
    } finally {
      probeInFlight = false;
    }
  }

  return {
    getConnectionStatus() {
      return connectionStatus;
    },

    retryNow,

    stopReconnect() {
      clearReconnectTimer();
    },

    /* ── Auth ──────────────────────────────────────────────── */
    getAuthStatus(options = {}) {
      return request('/api/auth/status', {
        method: 'GET',
        ignoreAuthRedirect: true,
        timeoutMs: 6000,
        ...options,
      });
    },

    pair(pin) {
      return request('/api/auth/pair', {
        method: 'POST',
        body: { pin },
        ignoreAuthRedirect: true,
      });
    },

    logout() {
      return request('/api/auth/logout', {
        method: 'POST',
        ignoreAuthRedirect: true,
      });
    },

    /* ── Summary & Banks ───────────────────────────────────── */
    getSummary() {
      return request('/api/summary', { method: 'GET' });
    },

    getBanks() {
      return request('/api/banks', { method: 'GET' });
    },

    getBankMeta(bankId) {
      return request(`/api/banks/${encodeURIComponent(String(bankId))}/meta`, { method: 'GET' });
    },

    saveSequencePosition(bankId, currentIndex, updatedAt = null) {
      const body = { currentIndex };
      if (updatedAt !== null && updatedAt !== undefined && Number.isFinite(Number(updatedAt))) {
        body.updatedAt = Math.floor(Number(updatedAt));
      }
      return request(`/api/banks/${encodeURIComponent(String(bankId))}/sequence-position`, {
        method: 'PUT',
        body,
      });
    },

    /* ── Browse / Wrong / Collections ──────────────────────── */
    browseQuestions(params = {}) {
      const qs = new URLSearchParams();
      appendQueryParams(qs, params);
      const query = qs.toString();
      return request(query ? `/api/questions/browse?${query}` : '/api/questions/browse', { method: 'GET' });
    },

    getWrongList(params = {}) {
      const qs = new URLSearchParams();
      appendQueryParams(qs, params);
      const query = qs.toString();
      return request(query ? `/api/wrong?${query}` : '/api/wrong', { method: 'GET' });
    },

    resolveWrong(questionId) {
      return request(`/api/wrong/${encodeURIComponent(String(questionId))}/resolve`, {
        method: 'POST',
      });
    },

    batchResolveWrong(questionIds) {
      return request('/api/wrong/batch-resolve', {
        method: 'POST',
        body: { questionIds: Array.isArray(questionIds) ? questionIds : [] },
      });
    },

    getCollections(params = {}) {
      const qs = new URLSearchParams();
      appendQueryParams(qs, params);
      const query = qs.toString();
      return request(query ? `/api/collections?${query}` : '/api/collections', { method: 'GET' });
    },

    batchRestoreMastered(questionIds) {
      return request('/api/mastered/batch-restore', {
        method: 'POST',
        body: { questionIds: Array.isArray(questionIds) ? questionIds : [] },
      });
    },

    /* ── Practice Sessions & Submission ────────────────────── */
    getPracticeQuestions(params = {}) {
      const qs = new URLSearchParams();
      if (params.mode) qs.set('mode', String(params.mode));
      if (params.bankId !== undefined && params.bankId !== null && params.bankId !== '') {
        qs.set('bankId', String(params.bankId));
      }
      if (params.chapterId !== undefined && params.chapterId !== null && params.chapterId !== '') {
        qs.set('chapterId', String(params.chapterId));
      }
      if (Array.isArray(params.types) && params.types.length > 0) {
        qs.set('types', params.types.join(','));
      } else if (typeof params.types === 'string' && params.types.trim()) {
        qs.set('types', params.types.trim());
      }
      if (params.tag) qs.set('tag', String(params.tag));
      if (params.count !== undefined && params.count !== null && Number(params.count) > 0) {
        qs.set('count', String(params.count));
      }
      if (Array.isArray(params.questionIds) && params.questionIds.length > 0) {
        qs.set('questionIds', params.questionIds.join(','));
      } else if (typeof params.questionIds === 'string' && params.questionIds.trim()) {
        qs.set('questionIds', params.questionIds.trim());
      }
      if (typeof params.skipMastered === 'boolean') {
        qs.set('skipMastered', String(params.skipMastered));
      }
      if (typeof params.shuffleOptions === 'boolean') {
        qs.set('shuffleOptions', String(params.shuffleOptions));
      }
      if (params.practiceSessionId) {
        qs.set('practiceSessionId', String(params.practiceSessionId));
      }
      if (params.paperId !== undefined && params.paperId !== null && params.paperId !== '') {
        qs.set('paperId', String(params.paperId));
      }
      if (params.shuffleSeed !== undefined && params.shuffleSeed !== null && params.shuffleSeed !== '') {
        qs.set('shuffleSeed', String(params.shuffleSeed));
      }
      return request(`/api/practice/questions?${qs.toString()}`, { method: 'GET' });
    },

    createPracticeSession(payload = {}) {
      const body = {
        shuffleOptions: Boolean(payload.shuffleOptions),
      };
      if (Array.isArray(payload.questionIds) && payload.questionIds.length > 0) {
        body.questionIds = payload.questionIds;
      }
      if (payload.paperId !== undefined && payload.paperId !== null && payload.paperId !== '') {
        body.paperId = Number(payload.paperId);
      }
      if (typeof payload.skipMastered === 'boolean') {
        body.skipMastered = payload.skipMastered;
      }
      if (payload.bankId !== undefined && payload.bankId !== null && payload.bankId !== '') {
        body.bankId = payload.bankId;
      }
      if (payload.mode) {
        body.mode = String(payload.mode);
      }
      if (payload.practiceSessionId) {
        body.practiceSessionId = String(payload.practiceSessionId);
      }
      if (payload.shuffleSeed !== undefined && payload.shuffleSeed !== null && payload.shuffleSeed !== '') {
        body.shuffleSeed = String(payload.shuffleSeed);
      }
      return request('/api/practice/session', {
        method: 'POST',
        body,
      });
    },

    submitAnswer(payload) {
      const body = {
        submissionId: payload.submissionId || generateSubmissionId(),
        sessionScope: payload.sessionScope || undefined,
        bankId: payload.bankId,
        questionId: payload.questionId,
        mode: payload.mode,
        answer: payload.answer,
        currentIndex: payload.currentIndex,
        roundStartedAt: payload.roundStartedAt,
        answerViewed: Boolean(payload.answerViewed),
      };
      if (payload.practiceSessionId) {
        body.practiceSessionId = String(payload.practiceSessionId);
      }
      return request('/api/practice/submit', {
        method: 'POST',
        body,
      });
    },

    /* ── Question Annotations & States ─────────────────────── */
    toggleFavorite(questionId) {
      return request(`/api/questions/${encodeURIComponent(String(questionId))}/favorite`, {
        method: 'POST',
      });
    },

    setFavorite(questionId, favorite) {
      return request(`/api/questions/${encodeURIComponent(String(questionId))}/favorite`, {
        method: 'PUT',
        body: { favorite: Boolean(favorite) },
      });
    },

    saveNote(questionId, content) {
      return request(`/api/questions/${encodeURIComponent(String(questionId))}/note`, {
        method: 'PUT',
        body: { content },
      });
    },

    setMastered(questionId, mastered) {
      return request(`/api/questions/${encodeURIComponent(String(questionId))}/mastered`, {
        method: 'PUT',
        body: { mastered: Boolean(mastered) },
      });
    },

    addQuestionHighlight(questionId, span) {
      return request(`/api/questions/${encodeURIComponent(String(questionId))}/highlights`, {
        method: 'POST',
        body: {
          start: Number(span?.start),
          end: Number(span?.end),
          color: String(span?.color || 'YELLOW').toUpperCase(),
        },
      });
    },

    clearQuestionHighlights(questionId) {
      return request(`/api/questions/${encodeURIComponent(String(questionId))}/highlights`, {
        method: 'DELETE',
      });
    },

    replaceQuestionHighlights(questionId, highlights) {
      return request(`/api/questions/${encodeURIComponent(String(questionId))}/highlights`, {
        method: 'PUT',
        body: {
          highlights: Array.isArray(highlights)
            ? highlights.map((span) => ({
              start: Number(span?.start),
              end: Number(span?.end),
              color: String(span?.color || 'YELLOW').toUpperCase(),
            }))
            : [],
        },
      });
    },

    setQuestionReview(questionId, needsReview, reason = null) {
      return request(`/api/questions/${encodeURIComponent(String(questionId))}/review`, {
        method: 'PUT',
        body: {
          needsReview: Boolean(needsReview),
          reason: reason !== undefined && reason !== null ? String(reason) : null,
        },
      });
    },

    getStats(bankId) {
      const qs = new URLSearchParams();
      if (bankId !== undefined && bankId !== null && bankId !== '') {
        qs.set('bankId', String(bankId));
      }
      const query = qs.toString();
      return request(query ? `/api/stats?${query}` : '/api/stats', { method: 'GET' });
    },

    setMistakeReason(questionId, reason) {
      return request(`/api/questions/${encodeURIComponent(String(questionId))}/mistake-reason`, {
        method: 'PUT',
        body: { reason: reason || null },
      });
    },

    /* ── AI Explanation & Follow-up (90s timeout) ──────────── */
    getAiExplanation(questionId) {
      return request(`/api/questions/${encodeURIComponent(String(questionId))}/ai-explanation`, {
        method: 'GET',
      });
    },

    generateAiExplanation(questionId) {
      return request(`/api/questions/${encodeURIComponent(String(questionId))}/ai-explanation/generate`, {
        method: 'POST',
        timeoutMs: AI_TIMEOUT_MS,
      });
    },

    askAiFollowUp(questionId, payload = {}) {
      const body = {
        preset: payload.preset || null,
        prompt: payload.prompt !== undefined && payload.prompt !== null ? String(payload.prompt) : null,
        baseExplanation: payload.baseExplanation !== undefined && payload.baseExplanation !== null
          ? String(payload.baseExplanation)
          : null,
        history: Array.isArray(payload.history)
          ? payload.history.map((m) => ({
            role: m.role === 'ASSISTANT' ? 'ASSISTANT' : 'USER',
            content: String(m.content ?? ''),
          }))
          : [],
      };
      return request(`/api/questions/${encodeURIComponent(String(questionId))}/ai-followup`, {
        method: 'POST',
        body,
        timeoutMs: AI_TIMEOUT_MS,
      });
    },

    /* ── Exam Mode ─────────────────────────────────────────── */
    getExamSetup(bankId) {
      const qs = new URLSearchParams();
      if (bankId !== undefined && bankId !== null && bankId !== '') {
        qs.set('bankId', String(bankId));
      }
      const query = qs.toString();
      return request(query ? `/api/exam/setup?${query}` : '/api/exam/setup', { method: 'GET' });
    },

    getExamDrafts() {
      return request('/api/exam/drafts', { method: 'GET' });
    },

    getExamDraft(bankId) {
      const qs = new URLSearchParams();
      if (bankId !== undefined && bankId !== null && bankId !== '') {
        qs.set('bankId', String(bankId));
      }
      const query = qs.toString();
      return request(query ? `/api/exam/draft?${query}` : '/api/exam/draft', { method: 'GET' });
    },

    startExam(bankId, config, paperId = null) {
      /** @type {Record<string, any>} */
      const body = {};
      if (bankId !== undefined && bankId !== null && bankId !== '') {
        body.bankId = bankId;
      }
      if (config !== undefined && config !== null) {
        body.config = config;
      }
      if (paperId !== undefined && paperId !== null && paperId !== '') {
        body.paperId = Number(paperId);
      }
      return request('/api/exam/start', {
        method: 'POST',
        body,
        timeoutMs: 30000,
      });
    },

    saveExamDraft(draftId, payload = {}) {
      const body = {
        bankId: payload.bankId,
        baseRevision: Number(payload.baseRevision ?? payload.revision ?? 0),
        answers: payload.answers && typeof payload.answers === 'object' ? payload.answers : {},
        committedIds: Array.isArray(payload.committedIds) ? payload.committedIds : [],
        flaggedIds: Array.isArray(payload.flaggedIds) ? payload.flaggedIds : [],
        bookmarkedIds: Array.isArray(payload.bookmarkedIds) ? payload.bookmarkedIds : [],
        currentIndex: Math.max(0, Number(payload.currentIndex ?? 0)),
      };
      if (payload.revision !== undefined && payload.revision !== null) {
        body.revision = Number(payload.revision);
      }
      return request(`/api/exam/drafts/${encodeURIComponent(String(draftId))}`, {
        method: 'PUT',
        body,
      });
    },

    discardExamDraft(draftId) {
      return request(`/api/exam/drafts/${encodeURIComponent(String(draftId))}`, {
        method: 'DELETE',
      });
    },

    submitExam(draftId, payload = {}) {
      const body = {
        bankId: payload.bankId,
        baseRevision: Number(payload.baseRevision ?? 0),
        autoSubmitted: Boolean(payload.autoSubmitted),
      };
      if (payload.answers && typeof payload.answers === 'object') {
        body.answers = payload.answers;
      }
      if (Array.isArray(payload.committedIds)) {
        body.committedIds = payload.committedIds;
      }
      if (Array.isArray(payload.flaggedIds)) {
        body.flaggedIds = payload.flaggedIds;
      }
      if (Array.isArray(payload.bookmarkedIds)) {
        body.bookmarkedIds = payload.bookmarkedIds;
      }
      return request(`/api/exam/drafts/${encodeURIComponent(String(draftId))}/submit`, {
        method: 'POST',
        body,
        timeoutMs: 30000,
      });
    },

    getExamHistory() {
      return request('/api/exam/history', { method: 'GET' });
    },

    getExamHistoryDetail(sessionId) {
      return request(`/api/exam/history/${encodeURIComponent(String(sessionId))}`, {
        method: 'GET',
      });
    },

    deleteExamHistory(sessionId) {
      return request(`/api/exam/history/${encodeURIComponent(String(sessionId))}`, {
        method: 'DELETE',
      });
    },

    clearExamHistory() {
      return request('/api/exam/history', { method: 'DELETE' });
    },

    getExamPaperReview(sessionId) {
      return request(`/api/exam/history/${encodeURIComponent(String(sessionId))}/paper`, {
        method: 'GET',
      });
    },

    /* ── Flashcards & Past Papers (Phase 2) ────────────────── */
    getDueFlashcards(bankId = null, tailIds = []) {
      const qs = new URLSearchParams();
      if (bankId !== undefined && bankId !== null && bankId !== '') {
        qs.set('bankId', String(bankId));
      }
      if (Array.isArray(tailIds) && tailIds.length > 0) {
        qs.set('tailIds', tailIds.join(','));
      }
      const query = qs.toString();
      return request(query ? `/api/flashcards/due?${query}` : '/api/flashcards/due', {
        method: 'GET',
      });
    },

    reviewFlashcard(questionId, rating, options = {}) {
      /** @type {Record<string, any>} */
      const body = { rating: String(rating || '').toUpperCase() };
      if (options.bankId !== undefined && options.bankId !== null && options.bankId !== '') {
        body.bankId = Number(options.bankId);
      }
      if (Array.isArray(options.tailIds) && options.tailIds.length > 0) {
        body.tailIds = options.tailIds;
      }
      return request(`/api/flashcards/${encodeURIComponent(String(questionId))}/review`, {
        method: 'POST',
        body,
      });
    },

    getPapers(bankId = null) {
      const qs = new URLSearchParams();
      if (bankId !== undefined && bankId !== null && bankId !== '') {
        qs.set('bankId', String(bankId));
      }
      const query = qs.toString();
      return request(query ? `/api/papers?${query}` : '/api/papers', { method: 'GET' });
    },

    /* ── Import Studio (A7) ────────────────────────────────── */
    getImportOverview() {
      return request('/api/import/overview', { method: 'GET' });
    },

    getImportSessions() {
      return request('/api/import/sessions', { method: 'GET' });
    },

    getImportSession(jobId) {
      return request(`/api/import/sessions/${encodeURIComponent(String(jobId))}`, { method: 'GET' });
    },

    getImportTasks() {
      return request('/api/import/tasks', { method: 'GET' });
    },

    getRecentImported() {
      return request('/api/import/recent', { method: 'GET' });
    },

    enqueuePasteImport(payload = {}) {
      return request('/api/import/paste', {
        method: 'POST',
        body: {
          text: String(payload.text ?? ''),
          method: String(payload.method || 'LOCAL').toUpperCase(),
        },
      });
    },

    uploadImportFile(file, method = 'LOCAL') {
      const fileName = encodeURIComponent(String(file?.name || 'upload.bin'));
      return request('/api/import/upload', {
        method: 'POST',
        rawBody: file,
        extraHeaders: {
          'Content-Type': (file && file.type) || 'application/octet-stream',
          'X-Linti-File-Name': fileName,
          'X-Linti-Import-Method': String(method || 'LOCAL').toUpperCase(),
        },
        timeoutMs: 120000,
      });
    },

    updateImportTarget(jobId, payload = {}) {
      return request(`/api/import/sessions/${encodeURIComponent(String(jobId))}/target`, {
        method: 'PUT',
        body: {
          baseRevision: Number(payload.baseRevision ?? 0),
          bankId: payload.bankId === null || payload.bankId === undefined ? null : Number(payload.bankId),
          chapterId: payload.chapterId === null || payload.chapterId === undefined ? null : Number(payload.chapterId),
          newBankName: payload.newBankName === null || payload.newBankName === undefined ? null : String(payload.newBankName),
        },
      });
    },

    updateImportDraft(jobId, index, payload = {}) {
      const body = { ...payload, baseRevision: Number(payload.baseRevision ?? 0) };
      return request(
        `/api/import/sessions/${encodeURIComponent(String(jobId))}/drafts/${encodeURIComponent(String(index))}`,
        { method: 'PUT', body },
      );
    },

    confirmImportDraft(jobId, index, payload = {}) {
      return request(
        `/api/import/sessions/${encodeURIComponent(String(jobId))}/drafts/${encodeURIComponent(String(index))}/confirm`,
        {
          method: 'POST',
          body: {
            baseRevision: Number(payload.baseRevision ?? 0),
            bankId: payload.bankId === null || payload.bankId === undefined ? null : Number(payload.bankId),
            chapterId: payload.chapterId === null || payload.chapterId === undefined ? null : Number(payload.chapterId),
            newBankName: payload.newBankName === null || payload.newBankName === undefined ? null : String(payload.newBankName),
          },
        },
      );
    },

    skipImportDraft(jobId, index, payload = {}) {
      return request(
        `/api/import/sessions/${encodeURIComponent(String(jobId))}/drafts/${encodeURIComponent(String(index))}/skip`,
        {
          method: 'POST',
          body: { baseRevision: Number(payload.baseRevision ?? 0) },
        },
      );
    },

    confirmImportSession(jobId, payload = {}) {
      const body = {
        baseRevision: Number(payload.baseRevision ?? 0),
        bankId: payload.bankId === null || payload.bankId === undefined ? null : Number(payload.bankId),
        chapterId: payload.chapterId === null || payload.chapterId === undefined ? null : Number(payload.chapterId),
        newBankName: payload.newBankName === null || payload.newBankName === undefined ? null : String(payload.newBankName),
      };
      if (Array.isArray(payload.indices)) body.indices = payload.indices;
      return request(`/api/import/sessions/${encodeURIComponent(String(jobId))}/confirm`, {
        method: 'POST',
        body,
      });
    },

    skipImportDuplicates(jobId, payload = {}) {
      return request(`/api/import/sessions/${encodeURIComponent(String(jobId))}/skip-duplicates`, {
        method: 'POST',
        body: { baseRevision: Number(payload.baseRevision ?? 0) },
      });
    },

    deleteImportSession(jobId) {
      return request(`/api/import/sessions/${encodeURIComponent(String(jobId))}`, { method: 'DELETE' });
    },

    getQuestionEdit(questionId) {
      return request(`/api/questions/${encodeURIComponent(String(questionId))}/edit`, { method: 'GET' });
    },

    saveQuestionEdit(questionId, payload = {}) {
      return request(`/api/questions/${encodeURIComponent(String(questionId))}/edit`, {
        method: 'PUT',
        body: payload,
      });
    },

    /* ── Lightweight SSE Sync Stream ───────────────────────── */
    subscribeEvents({ sinceRev = 0, onEvent, onStatus, now = () => Date.now() } = {}) {
      if (typeof EventSource === 'undefined') {
        return { close() {} };
      }
      const AUTH_PROBE_COOLDOWN_MS = 60_000;
      const DEGRADED_RETRY_DELAY_MS = 60_000;
      const DEGRADED_MESSAGE = '实时同步连接数已满或受限，仍可手动刷新';

      let closed = false;
      let es = null;
      let retryTimer = null;
      let retryIdx = 0;
      let consecutiveErrors = 0;
      let probingAuth = false;
      let authValidConfirmed = false;
      let lastAuthProbeAt = 0;
      let lastRev = Number(sinceRev || 0);

      function clearRetry() {
        if (retryTimer !== null) {
          window.clearTimeout(retryTimer);
          retryTimer = null;
        }
      }

      function schedule(delayOverride = null) {
        if (closed || retryTimer !== null) return;
        const delay = typeof delayOverride === 'number'
          ? delayOverride
          : RECONNECT_DELAYS_MS[Math.min(retryIdx, RECONNECT_DELAYS_MS.length - 1)];
        if (typeof delayOverride !== 'number') {
          retryIdx += 1;
        }
        retryTimer = window.setTimeout(() => {
          retryTimer = null;
          if (!closed) connect();
        }, delay);
      }

      function emitDegraded() {
        onStatus?.('degraded', {
          consecutiveErrors,
          reason: 'SSE_RESTRICTED',
          message: DEGRADED_MESSAGE,
        });
      }

      async function probeAuthOnFailure() {
        if (probingAuth || closed) return;
        probingAuth = true;
        let nextDelay = null;
        try {
          const payload = await request('/api/auth/status', {
            ignoreAuthRedirect: true,
            silentConnection: true,
          });
          if (closed) return;
          if (payload && payload.authenticated === false) {
            closed = true;
            clearRetry();
            onUnauthorized?.(new ApiError('会话已失效，请重新配对', 401, 'UNAUTHORIZED', payload));
            return;
          }
          if (payload && payload.authenticated === true) {
            authValidConfirmed = true;
            lastAuthProbeAt = now();
            emitDegraded();
            nextDelay = DEGRADED_RETRY_DELAY_MS;
          }
        } catch (err) {
          if (err?.code === 'SESSION_CHANGED' || err?.status === 401) {
            closed = true;
            clearRetry();
            return;
          }
        } finally {
          probingAuth = false;
        }
        if (!closed) schedule(nextDelay);
      }

      function handleFailure() {
        if (closed) return;
        consecutiveErrors += 1;
        const currentNow = now();
        if (authValidConfirmed && currentNow - lastAuthProbeAt < AUTH_PROBE_COOLDOWN_MS) {
          emitDegraded();
          schedule(DEGRADED_RETRY_DELAY_MS);
          return;
        }
        onStatus?.('error', { consecutiveErrors, reason: null, message: '' });
        probeAuthOnFailure();
      }

      function connect() {
        if (closed) return;
        const qs = new URLSearchParams();
        if (Number.isFinite(lastRev) && lastRev > 0) qs.set('sinceRev', String(lastRev));
        const url = qs.toString() ? `/api/events?${qs.toString()}` : '/api/events';
        try {
          es = new EventSource(url, { withCredentials: true });
        } catch {
          handleFailure();
          return;
        }
        es.onopen = () => {
          retryIdx = 0;
          consecutiveErrors = 0;
          authValidConfirmed = false;
          lastAuthProbeAt = 0;
          onStatus?.('open', { consecutiveErrors: 0, reason: null, message: '' });
        };
        es.addEventListener('sync', (ev) => {
          let data = null;
          try {
            data = ev && ev.data ? JSON.parse(ev.data) : null;
          } catch {
            data = null;
          }
          if (data && Number.isFinite(Number(data.rev))) {
            lastRev = Math.max(lastRev, Number(data.rev));
          }
          onEvent?.(data || { rev: lastRev, topic: 'unknown' });
        });
        es.onerror = () => {
          if (es) {
            try { es.close(); } catch { /* ignore */ }
            es = null;
          }
          handleFailure();
        };
      }

      connect();

      return {
        getLastRev: () => lastRev,
        close() {
          closed = true;
          clearRetry();
          if (es) {
            try { es.close(); } catch { /* ignore */ }
            es = null;
          }
        },
      };
    },
  };
}
