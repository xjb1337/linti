import test from 'node:test';
import assert from 'node:assert/strict';
import { createMemoryStorage } from './helpers.mjs';

globalThis.window = {
  localStorage: createMemoryStorage(),
  sessionStorage: createMemoryStorage(),
  location: { hash: '' },
  setTimeout,
  clearTimeout,
};

const {
  ESSAY_PREFIX_CORRECT,
  ESSAY_PREFIX_WRONG,
  ESSAY_PREFIX_PENDING,
  normalizeJudgeValue,
  normalizeLetters,
  gradeQuestionLocally,
  formatAnswerDisplay,
  formatShortDate,
  getQuestionDisplayType,
  isQuestionFlagged,
  saveQuizSnapshot,
  scheduleQuizSnapshotSave,
  flushQuizSnapshotSave,
  loadQuizSnapshot,
  clearQuizSnapshot,
  enqueueOfflineSubmission,
  removeOfflineSubmission,
  loadOfflineSubmissions,
  saveOfflineSubmissions,
  shouldRefreshForSyncTopic,
  parseHashRoute,
} = await import('../../app/src/main/assets/web/state.js');

test('normalizeLetters uppercases, deduplicates, sorts, applies NFKC, and accepts A-Z', () => {
  assert.equal(normalizeLetters('d, b a c b'), 'ABCD');
  assert.equal(normalizeLetters('z-a-f-a'), 'AFZ');
  assert.equal(normalizeLetters('ａ，Ｃ、Ｂ'), 'ABC');
  assert.equal(normalizeLetters('ＤＢ'), 'BD');
  assert.equal(normalizeLetters('  '), '');
  assert.equal(normalizeLetters(null), '');
});

test('normalizeJudgeValue matches Kotlin AnswerNormalizer for symbols, punctuation, NFKC, and negatives', () => {
  assert.equal(normalizeJudgeValue('true'), 'true');
  assert.equal(normalizeJudgeValue('T'), 'true');
  assert.equal(normalizeJudgeValue('Ｔ'), 'true');
  assert.equal(normalizeJudgeValue('正确。'), 'true');
  assert.equal(normalizeJudgeValue('  对！ '), 'true');
  assert.equal(normalizeJudgeValue('√；'), 'true');
  assert.equal(normalizeJudgeValue('是.'), 'true');
  assert.equal(normalizeJudgeValue('该说法正确'), 'true');

  assert.equal(normalizeJudgeValue('false'), 'false');
  assert.equal(normalizeJudgeValue('Ｆ'), 'false');
  assert.equal(normalizeJudgeValue('错误。'), 'false');
  assert.equal(normalizeJudgeValue('不正确'), 'false');
  assert.equal(normalizeJudgeValue('非正确'), 'false');
  assert.equal(normalizeJudgeValue('不完全正确'), 'false');
  assert.equal(normalizeJudgeValue('不准确'), 'false');
  assert.equal(normalizeJudgeValue('不对'), 'false');
  assert.equal(normalizeJudgeValue('说法有误！'), 'false');
  assert.equal(normalizeJudgeValue('结论错误但前半句正确'), 'false');
  assert.equal(normalizeJudgeValue('×'), 'false');

  assert.equal(normalizeJudgeValue('1'), '');
  assert.equal(normalizeJudgeValue('0'), '');
  assert.equal(normalizeJudgeValue('不知道'), '');
  assert.equal(normalizeJudgeValue('  ；。 '), '');
});

test('gradeQuestionLocally handles 2D acceptedAnswers for single-blank FILL without rewriting separators', () => {
  const q = {
    type: 'FILL',
    answer: '北京',
    acceptedAnswers: [['北京', '北京市', 'Peking']],
  };
  assert.equal(gradeQuestionLocally(q, '北京'), true);
  assert.equal(gradeQuestionLocally(q, ' 北京市 '), true);
  assert.equal(gradeQuestionLocally(q, 'Ｐｅｋｉｎｇ'), true);
  assert.equal(gradeQuestionLocally(q, '北京,北京市'), false);
  assert.equal(gradeQuestionLocally(q, '上海'), false);
  assert.equal(gradeQuestionLocally(q, '   '), false);

  const semiQ = {
    type: 'FILL',
    answer: 'foo bar',
    acceptedAnswers: [['foo bar']],
  };
  assert.equal(gradeQuestionLocally(semiQ, 'foo;bar'), false);
  assert.equal(gradeQuestionLocally(semiQ, 'foo；bar'), false);
  assert.equal(gradeQuestionLocally(semiQ, 'foo\nbar'), true);
  const literalSemiQ = {
    type: 'FILL',
    answer: 'a;b',
    acceptedAnswers: [['a;b']],
  };
  assert.equal(gradeQuestionLocally(literalSemiQ, 'a;b'), true);
  assert.equal(gradeQuestionLocally(literalSemiQ, 'a b'), false);
});

test('gradeQuestionLocally handles 2D acceptedAnswers for multi-blank FILL, trailing separators, and empty slots', () => {
  const q = {
    type: 'FILL',
    answer: 'CPU；RAM',
    acceptedAnswers: [
      ['CPU', '中央处理器'],
      ['RAM', '内存'],
    ],
  };
  assert.equal(gradeQuestionLocally(q, 'CPU；内存'), true);
  assert.equal(gradeQuestionLocally(q, '中央处理器; ｒａｍ；'), true);
  assert.equal(gradeQuestionLocally(q, 'CPU'), false);
  assert.equal(gradeQuestionLocally(q, 'CPU；RAM；ROM'), false);
  assert.equal(gradeQuestionLocally(q, '；'), false);

  const emptySlotQ = {
    type: 'FILL',
    answer: '；RAM',
    acceptedAnswers: [
      [],
      ['RAM'],
    ],
  };
  assert.equal(gradeQuestionLocally(emptySlotQ, 'RAM'), false);
  assert.equal(gradeQuestionLocally(emptySlotQ, '；RAM'), false);
  assert.equal(gradeQuestionLocally(emptySlotQ, 'x；RAM'), false);
});

test('gradeQuestionLocally compares whole correctAnswer when acceptedAnswers is empty', () => {
  const wholeQ = { type: 'FILL', answer: 'TCP|传输控制协议；UDP' };
  assert.equal(gradeQuestionLocally(wholeQ, 'tcp|传输控制协议；udp'), true);
  assert.equal(gradeQuestionLocally(wholeQ, 'ｔｃｐ|传输控制协议；ｕｄｐ'), true);
  assert.equal(gradeQuestionLocally(wholeQ, '传输控制协议；udp'), false);
  assert.equal(gradeQuestionLocally(wholeQ, 'tcp；UDP'), false);

  const emptyQ = { type: 'FILL', answer: '   ', acceptedAnswers: [] };
  assert.equal(gradeQuestionLocally(emptyQ, ''), false);
  assert.equal(gradeQuestionLocally(emptyQ, '任意内容'), false);
});

test('gradeQuestionLocally covers SINGLE, MULTI, X_PAIR, JUDGE, and ESSAY', () => {
  assert.equal(gradeQuestionLocally({ type: 'SINGLE', answer: 'B' }, 'b'), true);
  assert.equal(gradeQuestionLocally({ type: 'SINGLE', answer: 'B' }, 'ｂ'), true);
  assert.equal(gradeQuestionLocally({ type: 'SINGLE', answer: 'B' }, 'A'), false);

  assert.equal(gradeQuestionLocally({ type: 'MULTI', answer: 'ACD' }, 'd, c a'), true);
  assert.equal(gradeQuestionLocally({ type: 'MULTI', answer: 'ACD' }, 'ｄ，ｃ ａ'), true);
  assert.equal(gradeQuestionLocally({ type: 'MULTI', answer: 'ACD' }, 'AC'), false);

  assert.equal(gradeQuestionLocally({ type: 'JUDGE', answer: 'true' }, '对'), true);
  assert.equal(gradeQuestionLocally({ type: 'JUDGE', answer: 'false' }, '非正确'), true);
  assert.equal(gradeQuestionLocally({ type: 'JUDGE', answer: 'true' }, '非正确'), false);

  assert.equal(gradeQuestionLocally({ type: 'ESSAY', answer: '要点' }, `${ESSAY_PREFIX_CORRECT}作答`), true);
  assert.equal(gradeQuestionLocally({ type: 'ESSAY', answer: '要点' }, `${ESSAY_PREFIX_WRONG}作答`), false);
  assert.equal(gradeQuestionLocally({ type: 'ESSAY', answer: '要点' }, `${ESSAY_PREFIX_PENDING}作答`), false);
});

test('quiz snapshot persists practiceSessionId, shuffleOptions, and shuffleSeed', () => {
  clearQuizSnapshot();
  saveQuizSnapshot({
    bankId: 7,
    bankName: '测试题库',
    mode: 'RANDOM',
    practiceSessionId: 'ps-12345678',
    shuffleOptions: true,
    shuffleSeed: '9876543210123',
    questionIds: [11, 22, 33],
    currentIndex: 1,
    eliminatedByQuestion: new Map([[11, new Set(['A', 'C'])]]),
    multiDraftByQuestion: new Map([[22, new Set(['B', 'D'])]]),
  });

  const loaded = loadQuizSnapshot();
  assert.ok(loaded);
  assert.equal(loaded.bankId, 7);
  assert.equal(loaded.practiceSessionId, 'ps-12345678');
  assert.equal(loaded.shuffleOptions, true);
  assert.equal(loaded.shuffleSeed, '9876543210123');
  assert.deepEqual(loaded.questionIds, [11, 22, 33]);
  assert.equal(loaded.currentIndex, 1);
  assert.deepEqual(loaded.eliminated['11'], ['A', 'C']);
  assert.deepEqual(loaded.multiDraft['22'], ['B', 'D']);

  clearQuizSnapshot();
  assert.equal(loadQuizSnapshot(), null);
});

test('scheduleQuizSnapshotSave debounces writes and flushQuizSnapshotSave commits immediately', () => {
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
  assert.equal(loadQuizSnapshot(), null);

  flushQuizSnapshotSave();
  const snap = loadQuizSnapshot();
  assert.ok(snap);
  assert.equal(snap.currentIndex, 2);
  clearQuizSnapshot();
});

test('getQuestionDisplayType distinguishes X_PAIR from MULTI and B-type', () => {
  assert.equal(getQuestionDisplayType({ type: 'MULTI', group: { groupType: 'SHARED_OPTIONS' } }), 'X_PAIR');
  assert.equal(getQuestionDisplayType({ type: 'SINGLE', group: { groupType: 'SHARED_OPTIONS' } }), 'SINGLE');
  assert.equal(getQuestionDisplayType({ type: 'MULTI' }), 'MULTI');
  assert.equal(getQuestionDisplayType({ type: 'MULTI', displayType: 'X_PAIR' }), 'X_PAIR');
});

test('formatAnswerDisplay formats JUDGE, ESSAY, and multi-blank FILL answers', () => {
  assert.equal(formatAnswerDisplay({ type: 'JUDGE' }, 'true'), '正确');
  assert.equal(formatAnswerDisplay({ type: 'JUDGE' }, 'false'), '错误');
  assert.equal(formatAnswerDisplay({ type: 'ESSAY' }, `${ESSAY_PREFIX_CORRECT}`), '自评：答对');
  assert.equal(
    formatAnswerDisplay({ type: 'FILL', acceptedAnswers: [['a'], ['b']] }, '甲;乙'),
    '甲 ； 乙',
  );
});

test('shared isQuestionFlagged and formatShortDate helpers handle Sets, arrays, timestamps, and ISO dates', () => {
  assert.equal(isQuestionFlagged(42, new Set([42])), true);
  assert.equal(isQuestionFlagged('42', new Set([42])), true);
  assert.equal(isQuestionFlagged(42, ['42']), true);
  assert.equal(isQuestionFlagged(99, new Set([42])), false);
  assert.equal(isQuestionFlagged(null, new Set([42])), false);

  assert.equal(formatShortDate('2026-04-09'), '4/9');
  assert.equal(formatShortDate('2026-12-23'), '12/23');
  const d = new Date(2026, 4, 7);
  assert.equal(formatShortDate(d.getTime()), '5/7');
  assert.equal(formatShortDate(0), '');
  assert.equal(formatShortDate('bad'), 'bad');
});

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

test('parseHashRoute parses stats route', () => {
  assert.equal(parseHashRoute('#/stats').route, 'stats');
});
