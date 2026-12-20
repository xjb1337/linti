/**
 * REST API client for Linti LAN Web server.
 * Zero external dependencies; uses same-origin HttpOnly session cookies.
 */

const IMAGE_FILE_PATTERN = /^[0-9a-f]{64}\.(jpg|png)$/;
const DEFAULT_TIMEOUT_MS = 12000;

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
 *   onUnauthorized?: (err: ApiError) => void,
 *   onConnectionChange?: (connected: boolean) => void,
 * }} callbacks
 */
export function createApiClient(callbacks = {}) {
  const { onUnauthorized, onConnectionChange } = callbacks;

  /**
   * @param {string} path
   * @param {{
   *   method?: string,
   *   body?: any,
   *   timeoutMs?: number,
   *   ignoreAuthRedirect?: boolean,
   *   silentConnection?: boolean,
   * }} [options]
   */
  async function request(path, options = {}) {
    const {
      method = 'GET',
      body,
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
      },
      signal: controller.signal,
    };

    if (body !== undefined) {
      init.headers['Content-Type'] = 'application/json';
      init.body = JSON.stringify(body);
    }

    let response;
    try {
      response = await fetch(path, init);
    } catch (cause) {
      window.clearTimeout(timer);
      if (!silentConnection && typeof onConnectionChange === 'function') {
        onConnectionChange(false);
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

    if (!silentConnection && typeof onConnectionChange === 'function') {
      onConnectionChange(true);
    }

    const contentType = response.headers.get('content-type') || '';
    let payload = null;
    if (contentType.includes('application/json')) {
      try {
        payload = await response.json();
      } catch {
        payload = null;
      }
    } else {
      const text = await response.text();
      payload = text ? { raw: text } : null;
    }

    if (!response.ok) {
      const message = (payload && typeof payload.error === 'string' && payload.error)
        ? payload.error
        : `请求失败 (${response.status})`;
      const code = (payload && typeof payload.code === 'string' && payload.code)
        ? payload.code
        : `HTTP_${response.status}`;
      const apiErr = new ApiError(message, response.status, code, payload);
      if (response.status === 401 && !ignoreAuthRedirect && typeof onUnauthorized === 'function') {
        onUnauthorized(apiErr);
      }
      throw apiErr;
    }

    return payload;
  }

  return {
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

    getBanks() {
      return request('/api/banks', { method: 'GET' });
    },

    getBankMeta(bankId) {
      return request(`/api/banks/${encodeURIComponent(String(bankId))}/meta`, { method: 'GET' });
    },

    getPracticeQuestions(params) {
      const qs = new URLSearchParams();
      if (params.mode) qs.set('mode', String(params.mode));
      if (params.bankId !== undefined && params.bankId !== null) qs.set('bankId', String(params.bankId));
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
      if (typeof params.skipMastered === 'boolean') {
        qs.set('skipMastered', String(params.skipMastered));
      }
      if (typeof params.shuffleOptions === 'boolean') {
        qs.set('shuffleOptions', String(params.shuffleOptions));
      }
      return request(`/api/practice/questions?${qs.toString()}`, { method: 'GET' });
    },

    saveSequencePosition(bankId, currentIndex) {
      return request(`/api/banks/${encodeURIComponent(String(bankId))}/sequence-position`, {
        method: 'PUT',
        body: { currentIndex },
      });
    },

    submitAnswer(payload) {
      return request('/api/practice/submit', {
        method: 'POST',
        body: {
          submissionId: payload.submissionId || generateSubmissionId(),
          bankId: payload.bankId,
          questionId: payload.questionId,
          mode: payload.mode,
          answer: payload.answer,
          currentIndex: payload.currentIndex,
          roundStartedAt: payload.roundStartedAt,
          answerViewed: Boolean(payload.answerViewed),
        },
      });
    },

    toggleFavorite(questionId) {
      return request(`/api/questions/${encodeURIComponent(String(questionId))}/favorite`, {
        method: 'POST',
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

    resolveWrong(questionId) {
      return request(`/api/wrong/${encodeURIComponent(String(questionId))}/resolve`, {
        method: 'POST',
      });
    },
  };
}
