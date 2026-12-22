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

const { ROUTES, parseHashRoute } = await import('../../app/src/main/assets/web/state.js');
const { renderMarkdown } = await import('../../app/src/main/assets/web/markdown.js');
const {
  FLASHCARD_RATINGS,
  createFlashcardState,
  flipFlashcard,
  ratingFromKey,
  resolveFlashcardKeyAction,
  applyFlashcardReviewResult,
  formatNextDueHint,
} = await import('../../app/src/main/assets/web/flashcards.js');
const {
  sortPapers,
  filterPapersByBank,
  filterPapersByQuery,
  groupPapers,
} = await import('../../app/src/main/assets/web/papers.js');

function createStrictFakeDocument() {
  function makeNode(tag) {
    const node = {
      tagName: String(tag).toUpperCase(),
      className: '',
      children: [],
      attributes: {},
      start: 1,
      _text: '',
      appendChild(child) {
        this.children.push(child);
        return child;
      },
      setAttribute(k, v) {
        this.attributes[k] = String(v);
      },
    };
    Object.defineProperty(node, 'textContent', {
      get() {
        if (this.children.length === 0) return this._text;
        return this.children.map((c) => c.textContent).join('');
      },
      set(v) {
        this._text = String(v ?? '');
        this.children = [];
      },
    });
    Object.defineProperty(node, 'innerHTML', {
      get() {
        throw new Error('Forbidden innerHTML read');
      },
      set() {
        throw new Error('Forbidden innerHTML write');
      },
    });
    return node;
  }

  return {
    createElement: (tag) => makeNode(tag),
    createDocumentFragment: () => makeNode('#FRAGMENT'),
    createTextNode: (text) => ({
      tagName: '#TEXT',
      textContent: String(text ?? ''),
      children: [],
    }),
  };
}

test('ROUTES and parseHashRoute support flashcards and papers', () => {
  assert.ok(ROUTES.includes('flashcards'));
  assert.ok(ROUTES.includes('papers'));
  assert.equal(parseHashRoute('#/flashcards').route, 'flashcards');
  assert.equal(parseHashRoute('#/papers').route, 'papers');
});

test('flashcard keyboard state machine gates 1-4 behind flip and supports Space/Enter', () => {
  assert.equal(FLASHCARD_RATINGS.length, 4);
  assert.equal(ratingFromKey('1'), 'AGAIN');
  assert.equal(ratingFromKey('2'), 'HARD');
  assert.equal(ratingFromKey('3'), 'GOOD');
  assert.equal(ratingFromKey('4'), 'EASY');
  assert.equal(ratingFromKey('5'), null);
  assert.equal(ratingFromKey('a'), null);

  let fc = createFlashcardState();
  // Empty queue ignores all keys
  assert.equal(resolveFlashcardKeyAction(fc, ' '), null);
  assert.equal(resolveFlashcardKeyAction(fc, '1'), null);

  fc = {
    ...fc,
    items: [{ id: 101, stem: 'Q1', answer: 'A' }],
  };

  // Before flip: Space/Enter flips, 1-4 are blocked
  assert.deepEqual(resolveFlashcardKeyAction(fc, ' '), { type: 'flip' });
  assert.deepEqual(resolveFlashcardKeyAction(fc, 'Spacebar'), { type: 'flip' });
  assert.deepEqual(resolveFlashcardKeyAction(fc, 'Enter'), { type: 'flip' });
  assert.equal(resolveFlashcardKeyAction(fc, '1'), null);
  assert.equal(resolveFlashcardKeyAction(fc, '4'), null);

  // Flip reveals answer: 1-4 become active
  fc = flipFlashcard(fc);
  assert.equal(fc.flipped, true);
  assert.deepEqual(resolveFlashcardKeyAction(fc, '1'), { type: 'rate', rating: 'AGAIN' });
  assert.deepEqual(resolveFlashcardKeyAction(fc, '2'), { type: 'rate', rating: 'HARD' });
  assert.deepEqual(resolveFlashcardKeyAction(fc, '3'), { type: 'rate', rating: 'GOOD' });
  assert.deepEqual(resolveFlashcardKeyAction(fc, '4'), { type: 'rate', rating: 'EASY' });
  assert.deepEqual(resolveFlashcardKeyAction(fc, ' '), { type: 'flip' });

  // Submitting or loading locks keyboard input
  assert.equal(resolveFlashcardKeyAction({ ...fc, submitting: true }, '3'), null);
  assert.equal(resolveFlashcardKeyAction({ ...fc, loading: true }, 'Enter'), null);
});

test('applyFlashcardReviewResult requeues AGAIN to tail and advances GOOD/EASY/HARD', () => {
  const initial = {
    ...createFlashcardState(),
    items: [
      { id: 1, stem: 'Card 1', isNew: true, step: 0, reviewCount: 0, lapseCount: 0 },
      { id: 2, stem: 'Card 2', isNew: false, step: 1, reviewCount: 2, lapseCount: 0 },
    ],
    flipped: true,
    totalQuestions: 2,
    reviewedCount: 1,
    introducedToday: 0,
    dailyNewLimit: 20,
  };

  // AGAIN pushes card 1 to the tail and tracks it in forgottenTailIds
  const afterAgain = applyFlashcardReviewResult(initial, 1, 'AGAIN', {
    review: { step: 0, dueAt: 1000, lastReviewedAt: 900, reviewCount: 1, lapseCount: 1 },
    queue: { totalQuestions: 2, introducedToday: 1, dailyNewLimit: 20, nextDueAt: 1000 },
  });
  assert.deepEqual(afterAgain.items.map((c) => c.id), [2, 1]);
  assert.deepEqual(afterAgain.forgottenTailIds, [1]);
  assert.equal(afterAgain.flipped, false);
  assert.equal(afterAgain.reviewedSession, 1);
  assert.equal(afterAgain.reviewedCount, 2);
  assert.equal(afterAgain.introducedToday, 1);
  assert.equal(afterAgain.items[1].isNew, false);
  assert.equal(afterAgain.items[1].lapseCount, 1);

  // GOOD removes card 2 from active queue
  const afterGood = applyFlashcardReviewResult(afterAgain, 2, 'GOOD', {
    review: { step: 2, dueAt: 9999, lastReviewedAt: 1200, reviewCount: 3, lapseCount: 0 },
    queue: { totalQuestions: 2, introducedToday: 1, dailyNewLimit: 20, nextDueAt: 9999 },
  });
  assert.deepEqual(afterGood.items.map((c) => c.id), [1]);
  assert.equal(afterGood.reviewedSession, 2);
  assert.equal(afterGood.nextDueAt, 9999);

  // EASY on card 1 clears forgottenTailIds and empties queue
  const afterEasy = applyFlashcardReviewResult(afterGood, 1, 'EASY', {
    review: { step: 1, dueAt: 12000, lastReviewedAt: 1500, reviewCount: 2, lapseCount: 1 },
    queue: { totalQuestions: 2, introducedToday: 1, dailyNewLimit: 20, nextDueAt: 12000 },
  });
  assert.equal(afterEasy.items.length, 0);
  assert.deepEqual(afterEasy.forgottenTailIds, []);
  assert.equal(afterEasy.reviewedSession, 3);
});

test('formatNextDueHint formats relative and date strings cleanly', () => {
  const now = Date.UTC(2026, 0, 1, 8, 0, 0);
  assert.equal(formatNextDueHint(null, now), '');
  assert.equal(formatNextDueHint(now + 30_000, now), '即将到期');
  assert.equal(formatNextDueHint(now + 10 * 60_000, now), '10 分钟后');
  assert.equal(formatNextDueHint(now + 3 * 60 * 60_000, now), '3 小时后');
  assert.equal(formatNextDueHint(now + 2 * 24 * 60 * 60_000, now), '2 天后');
});

test('flashcard markdown rendering never touches innerHTML and escapes HTML payloads', () => {
  const doc = createStrictFakeDocument();
  const payload = '**重点**：<script>alert(1)</script> 和 `<img src=x onerror=alert(2)>`';
  const node = renderMarkdown(payload, { doc, className: 'fc-md' });
  assert.equal(node.className, 'md-body fc-md');
  assert.ok(node.textContent.includes('<script>alert(1)</script>'));
  assert.ok(node.textContent.includes('<img src=x onerror=alert(2)>'));
});

test('sortPapers, groupPapers, filterPapersByBank and filterPapersByQuery behave deterministically', () => {
  const sample = [
    { id: 3, bankId: 2, bankName: '外科题库', year: 2024, title: '乙卷', source: 'OFFICIAL' },
    { id: 1, bankId: 1, bankName: '内科题库', year: 2025, title: '真题一', source: 'OFFICIAL', sourceNote: '完整版' },
    { id: 2, bankId: 1, bankName: '内科题库', year: 2024, title: '甲卷', source: 'RECALLED' },
    { id: 4, bankId: 1, bankName: '内科题库', year: 2025, title: '真题二', source: 'UNVERIFIED' },
  ];

  // Year DESC, title ASC, id ASC
  const sorted = sortPapers(sample);
  assert.equal(sorted.length, 4);
  assert.equal(sorted[0].year, 2025);
  assert.equal(sorted[1].year, 2025);
  assert.ok(sorted[0].title.localeCompare(sorted[1].title, 'zh-CN') <= 0);
  assert.equal(sorted[2].year, 2024);
  assert.equal(sorted[3].year, 2024);
  assert.ok(sorted[2].title.localeCompare(sorted[3].title, 'zh-CN') <= 0);

  // Group by year DESC
  const byYear = groupPapers(sample, 'year');
  assert.deepEqual(byYear.map((g) => g.year), [2025, 2024]);
  assert.equal(byYear[0].label, '2025 年');
  assert.equal(byYear[0].count, 2);
  assert.equal(byYear[1].label, '2024 年');
  assert.equal(byYear[1].count, 2);

  // Group by bank name ASC, items inside sorted by year DESC
  const byBank = groupPapers(sample, 'bank');
  assert.deepEqual(byBank.map((g) => g.bankId), [1, 2]);
  assert.equal(byBank[0].label, '内科题库');
  assert.equal(byBank[0].count, 3);
  assert.equal(byBank[0].papers[0].year, 2025);
  assert.equal(byBank[0].papers[2].year, 2024);
  assert.equal(byBank[1].label, '外科题库');
  assert.equal(byBank[1].count, 1);

  // Bank filter
  assert.equal(filterPapersByBank(sample, 'all').length, 4);
  assert.equal(filterPapersByBank(sample, null).length, 4);
  assert.deepEqual(filterPapersByBank(sample, 2).map((p) => p.id), [3]);

  // Query filter
  assert.deepEqual(filterPapersByQuery(sample, '完整版').map((p) => p.id), [1]);
  assert.deepEqual(filterPapersByQuery(sample, '外科').map((p) => p.id), [3]);
  assert.deepEqual(filterPapersByQuery(sample, '2025').map((p) => p.year), [2025, 2025]);
  assert.equal(filterPapersByQuery(sample, '不存在的卷子').length, 0);
});
