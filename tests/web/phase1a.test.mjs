import test from 'node:test';
import assert from 'node:assert/strict';

function createMemoryStorage() {
  const map = new Map();
  return {
    getItem: (k) => (map.has(String(k)) ? map.get(String(k)) : null),
    setItem: (k, v) => map.set(String(k), String(v)),
    removeItem: (k) => map.delete(String(k)),
    clear: () => map.clear(),
  };
}

globalThis.window = {
  localStorage: createMemoryStorage(),
  sessionStorage: createMemoryStorage(),
  location: { hash: '' },
  setTimeout,
  clearTimeout,
};

const {
  enqueueOfflineSubmission,
  removeOfflineSubmission,
  loadOfflineSubmissions,
  saveOfflineSubmissions,
  shouldRefreshForSyncTopic,
  scheduleQuizSnapshotSave,
  flushQuizSnapshotSave,
  loadQuizSnapshot,
  clearQuizSnapshot,
} = await import('../../app/src/main/assets/web/state.js');

test('enqueueOfflineSubmission deduplicates by submissionId and caps queue size', () => {
  let queue = [];
  queue = enqueueOfflineSubmission(queue, {
    submissionId: 'sub-1',
    bankId: 1,
    questionId: 10,
    answer: 'A',
    queuedAt: 100,
  }, 2);
  queue = enqueueOfflineSubmission(queue, {
    submissionId: 'sub-2',
    bankId: 1,
    questionId: 20,
    answer: 'B',
    queuedAt: 200,
  }, 2);
  // Updating same submissionId replaces in place without growing queue.
  queue = enqueueOfflineSubmission(queue, {
    submissionId: 'sub-1',
    bankId: 1,
    questionId: 10,
    answer: 'C',
    queuedAt: 300,
  }, 2);
  assert.equal(queue.length, 2);
  assert.equal(queue[0].submissionId, 'sub-1');
  assert.equal(queue[0].answer, 'C');

  // Adding a 3rd distinct item trims oldest (FIFO cap = 2).
  queue = enqueueOfflineSubmission(queue, {
    submissionId: 'sub-3',
    bankId: 1,
    questionId: 30,
    answer: 'D',
    queuedAt: 400,
  }, 2);
  assert.deepEqual(queue.map((x) => x.submissionId), ['sub-2', 'sub-3']);

  queue = removeOfflineSubmission(queue, 'sub-2');
  assert.deepEqual(queue.map((x) => x.submissionId), ['sub-3']);
});

test('offline submission persistence round-trips via localStorage and clears cleanly', () => {
  window.localStorage.clear();
  assert.deepEqual(loadOfflineSubmissions(), []);

  const queued = enqueueOfflineSubmission([], {
    submissionId: 'persist-1',
    practiceSessionId: 'ps-abc',
    bankId: 5,
    questionId: 99,
    mode: 'SEQUENCE',
    answer: 'true',
    currentIndex: 3,
    roundStartedAt: 123456,
    answerViewed: false,
  });
  saveOfflineSubmissions(queued);

  const reloaded = loadOfflineSubmissions();
  assert.equal(reloaded.length, 1);
  assert.equal(reloaded[0].submissionId, 'persist-1');
  assert.equal(reloaded[0].practiceSessionId, 'ps-abc');
  assert.equal(reloaded[0].questionId, 99);
  assert.equal(reloaded[0].answer, 'true');

  saveOfflineSubmissions([]);
  assert.deepEqual(loadOfflineSubmissions(), []);
});

test('shouldRefreshForSyncTopic dispatches targeted refreshes without disrupting quiz/exam', () => {
  assert.deepEqual(shouldRefreshForSyncTopic('study', null, 'ping'), {
    summary: false,
    workbench: false,
    library: false,
    examHub: false,
  });
  assert.deepEqual(shouldRefreshForSyncTopic('study', null, 'progress'), {
    summary: true,
    workbench: true,
    library: false,
    examHub: false,
  });
  assert.deepEqual(shouldRefreshForSyncTopic('exam', null, 'exams'), {
    summary: false,
    workbench: false,
    library: false,
    examHub: true,
  });
  assert.deepEqual(shouldRefreshForSyncTopic('wrong', null, 'wrong'), {
    summary: true,
    workbench: false,
    library: true,
    examHub: false,
  });
  assert.deepEqual(shouldRefreshForSyncTopic('collections', null, 'notes'), {
    summary: false,
    workbench: false,
    library: true,
    examHub: false,
  });
  // Active exam/quiz never forces library/workbench/examHub rerenders.
  assert.deepEqual(shouldRefreshForSyncTopic('quiz', 'EXAM', 'exams'), {
    summary: false,
    workbench: false,
    library: false,
    examHub: false,
  });
  assert.deepEqual(shouldRefreshForSyncTopic('quiz', 'SEQUENCE', 'notes'), {
    summary: false,
    workbench: false,
    library: false,
    examHub: false,
  });
});

test('scheduleQuizSnapshotSave debounces writes and flushQuizSnapshotSave commits immediately', async () => {
  clearQuizSnapshot();
  scheduleQuizSnapshotSave({
    bankId: 1,
    mode: 'SEQUENCE',
    questionIds: [1, 2, 3],
    currentIndex: 0,
  }, 80);
  scheduleQuizSnapshotSave({
    bankId: 1,
    mode: 'SEQUENCE',
    questionIds: [1, 2, 3],
    currentIndex: 2,
  }, 80);
  // Before debounce timer fires, snapshot is not yet flushed.
  assert.equal(loadQuizSnapshot(), null);

  flushQuizSnapshotSave();
  const snap = loadQuizSnapshot();
  assert.ok(snap);
  assert.equal(snap.currentIndex, 2);
  clearQuizSnapshot();
});
