import test from 'node:test';
import assert from 'node:assert/strict';

// Minimal sessionStorage/localStorage stub installed before importing state.js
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
};

const {
  ESSAY_PREFIX_CORRECT,
  ESSAY_PREFIX_WRONG,
  ESSAY_PREFIX_PENDING,
  MISTAKE_REASONS,
  normalizeJudgeValue,
  normalizeLetters,
  gradeQuestionLocally,
  formatAnswerDisplay,
  getQuestionDisplayType,
  saveQuizSnapshot,
  loadQuizSnapshot,
  clearQuizSnapshot,
} = await import('../../app/src/main/assets/web/state.js');

const { EXAM_SHORTCUT_GROUPS, SHORTCUT_GROUPS } = await import('../../app/src/main/assets/web/shortcuts.js');

test('normalizeLetters uppercases, deduplicates, sorts, and accepts A-Z', () => {
  assert.equal(normalizeLetters('d, b a c b'), 'ABCD');
  assert.equal(normalizeLetters('z-a-f-a'), 'AFZ');
  assert.equal(normalizeLetters('  '), '');
  assert.equal(normalizeLetters(null), '');
});

test('normalizeJudgeValue handles Chinese/English symbols and rejects negated true phrases', () => {
  assert.equal(normalizeJudgeValue('true'), 'true');
  assert.equal(normalizeJudgeValue('T'), 'true');
  assert.equal(normalizeJudgeValue('正确'), 'true');
  assert.equal(normalizeJudgeValue('√'), 'true');
  assert.equal(normalizeJudgeValue('1'), 'true');

  assert.equal(normalizeJudgeValue('false'), 'false');
  assert.equal(normalizeJudgeValue('错误'), 'false');
  assert.equal(normalizeJudgeValue('不正确'), 'false');
  assert.equal(normalizeJudgeValue('不对'), 'false');
  assert.equal(normalizeJudgeValue('×'), 'false');
  assert.equal(normalizeJudgeValue('0'), 'false');

  // Must NOT misclassify negated / partial-correct phrases as true
  assert.notEqual(normalizeJudgeValue('非正确'), 'true');
  assert.notEqual(normalizeJudgeValue('不完全正确'), 'true');
  assert.equal(normalizeJudgeValue('不知道'), '');
});

test('gradeQuestionLocally handles 2D acceptedAnswers for single-blank FILL', () => {
  const q = {
    type: 'FILL',
    answer: '北京',
    acceptedAnswers: [['北京', '北京市', 'Peking']],
  };
  assert.equal(gradeQuestionLocally(q, '北京'), true);
  assert.equal(gradeQuestionLocally(q, ' 北京市 '), true);
  assert.equal(gradeQuestionLocally(q, 'peking'), true);
  // Regression: previously String(['北京', '北京市']) became '北京,北京市'
  assert.equal(gradeQuestionLocally(q, '北京,北京市'), false);
  assert.equal(gradeQuestionLocally(q, '上海'), false);
  assert.equal(gradeQuestionLocally(q, '   '), false);
});

test('gradeQuestionLocally handles 2D acceptedAnswers for multi-blank FILL and trailing separators', () => {
  const q = {
    type: 'FILL',
    answer: 'CPU；RAM',
    acceptedAnswers: [
      ['CPU', '中央处理器'],
      ['RAM', '内存'],
    ],
  };
  assert.equal(gradeQuestionLocally(q, 'CPU；内存'), true);
  assert.equal(gradeQuestionLocally(q, '中央处理器; ram；'), true);
  assert.equal(gradeQuestionLocally(q, 'CPU'), false);
  assert.equal(gradeQuestionLocally(q, 'CPU；RAM；ROM'), false);
  assert.equal(gradeQuestionLocally(q, '；'), false);
});

test('gradeQuestionLocally falls back to pipe-separated answer string and rejects empty standard answer', () => {
  const pipeQ = { type: 'FILL', answer: 'TCP|传输控制协议；UDP' };
  assert.equal(gradeQuestionLocally(pipeQ, '传输控制协议；udp'), true);
  assert.equal(gradeQuestionLocally(pipeQ, 'tcp；UDP'), true);
  assert.equal(gradeQuestionLocally(pipeQ, 'HTTP；UDP'), false);

  const emptyQ = { type: 'FILL', answer: '   ', acceptedAnswers: [] };
  assert.equal(gradeQuestionLocally(emptyQ, ''), false);
  assert.equal(gradeQuestionLocally(emptyQ, '任意内容'), false);
});

test('gradeQuestionLocally covers SINGLE, MULTI, X_PAIR, JUDGE, and ESSAY', () => {
  assert.equal(gradeQuestionLocally({ type: 'SINGLE', answer: 'B' }, 'b'), true);
  assert.equal(gradeQuestionLocally({ type: 'SINGLE', answer: 'B' }, 'A'), false);

  assert.equal(gradeQuestionLocally({ type: 'MULTI', answer: 'ACD' }, 'd, c a'), true);
  assert.equal(gradeQuestionLocally({ type: 'MULTI', answer: 'ACD' }, 'AC'), false);

  assert.equal(gradeQuestionLocally({ type: 'JUDGE', answer: 'true' }, '对'), true);
  assert.equal(gradeQuestionLocally({ type: 'JUDGE', answer: 'false' }, '非正确'), false);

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

test('getQuestionDisplayType distinguishes X_PAIR from MULTI and B-type', () => {
  assert.equal(getQuestionDisplayType({ type: 'MULTI', group: { groupType: 'SHARED_OPTIONS' } }), 'X_PAIR');
  assert.equal(getQuestionDisplayType({ type: 'SINGLE', group: { groupType: 'SHARED_OPTIONS' } }), 'SINGLE');
  assert.equal(getQuestionDisplayType({ type: 'MULTI' }), 'MULTI');
  assert.equal(getQuestionDisplayType({ type: 'MULTI', displayType: 'X_PAIR' }), 'X_PAIR');
});

test('formatAnswerDisplay and shared constants stay consistent', () => {
  assert.equal(formatAnswerDisplay({ type: 'JUDGE' }, 'true'), '正确');
  assert.equal(formatAnswerDisplay({ type: 'JUDGE' }, 'false'), '错误');
  assert.equal(formatAnswerDisplay({ type: 'ESSAY' }, `${ESSAY_PREFIX_CORRECT}`), '自评：答对');
  assert.equal(
    formatAnswerDisplay({ type: 'FILL', acceptedAnswers: [['a'], ['b']] }, '甲;乙'),
    '甲 ； 乙',
  );
  assert.equal(MISTAKE_REASONS.length, 4);

  const examOptionKeys = EXAM_SHORTCUT_GROUPS[0].items[0].keys;
  const practiceOptionKeys = SHORTCUT_GROUPS[0].items[0].keys;
  assert.deepEqual(examOptionKeys, practiceOptionKeys);
});
