import test from 'node:test';
import assert from 'node:assert/strict';
import { installWebTestGlobals } from './helpers.mjs';

installWebTestGlobals();

const {
  FLASHCARD_RATINGS,
  createFlashcardState,
  getFlashcardState,
  flipFlashcard,
  ratingFromKey,
  resolveFlashcardKeyAction,
  applyFlashcardReviewResult,
  formatNextDueHint,
  resetFlashcardViewCache,
  markFlashcardLocalReview,
  shouldSuppressFlashcardSyncEvent,
} = await import('../../app/src/main/assets/web/flashcards.js');

test('flashcard keyboard state machine gates 1-4 behind flip and supports Space/Enter', () => {
  assert.equal(FLASHCARD_RATINGS.length, 4);
  assert.equal(ratingFromKey('1'), 'AGAIN');
  assert.equal(ratingFromKey('2'), 'HARD');
  assert.equal(ratingFromKey('3'), 'GOOD');
  assert.equal(ratingFromKey('4'), 'EASY');
  assert.equal(ratingFromKey('5'), null);
  assert.equal(ratingFromKey('a'), null);

  let fc = createFlashcardState();
  assert.equal(resolveFlashcardKeyAction(fc, ' '), null);
  assert.equal(resolveFlashcardKeyAction(fc, '1'), null);

  fc = {
    ...fc,
    items: [{ id: 101, stem: 'Q1', answer: 'A' }],
  };

  assert.deepEqual(resolveFlashcardKeyAction(fc, ' '), { type: 'flip' });
  assert.deepEqual(resolveFlashcardKeyAction(fc, 'Spacebar'), { type: 'flip' });
  assert.deepEqual(resolveFlashcardKeyAction(fc, 'Enter'), { type: 'flip' });
  assert.equal(resolveFlashcardKeyAction(fc, '1'), null);
  assert.equal(resolveFlashcardKeyAction(fc, '4'), null);

  fc = flipFlashcard(fc);
  assert.equal(fc.flipped, true);
  assert.deepEqual(resolveFlashcardKeyAction(fc, '1'), { type: 'rate', rating: 'AGAIN' });
  assert.deepEqual(resolveFlashcardKeyAction(fc, '2'), { type: 'rate', rating: 'HARD' });
  assert.deepEqual(resolveFlashcardKeyAction(fc, '3'), { type: 'rate', rating: 'GOOD' });
  assert.deepEqual(resolveFlashcardKeyAction(fc, '4'), { type: 'rate', rating: 'EASY' });
  assert.deepEqual(resolveFlashcardKeyAction(fc, ' '), { type: 'flip' });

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

  const afterGood = applyFlashcardReviewResult(afterAgain, 2, 'GOOD', {
    review: { step: 2, dueAt: 9999, lastReviewedAt: 1200, reviewCount: 3, lapseCount: 0 },
    queue: { totalQuestions: 2, introducedToday: 1, dailyNewLimit: 20, nextDueAt: 9999 },
  });
  assert.deepEqual(afterGood.items.map((c) => c.id), [1]);
  assert.equal(afterGood.reviewedSession, 2);
  assert.equal(afterGood.nextDueAt, 9999);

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

test('flashcard SSE self-echo suppression preserves loadedKey and expires cleanly', () => {
  resetFlashcardViewCache({ clearData: true });
  assert.equal(shouldSuppressFlashcardSyncEvent(1000), false);

  markFlashcardLocalReview(1000);
  assert.equal(shouldSuppressFlashcardSyncEvent(2500), true);
  assert.equal(shouldSuppressFlashcardSyncEvent(5000), false);

  const fc = getFlashcardState();
  fc.loaded = true;
  fc.loadedKey = '42';
  fc.reviewedSession = 5;
  fc.forgottenTailIds = [9];
  fc.items = [{ questionId: 99, stem: 'secret' }];
  fc.reviewedCount = 4;
  fc.nextDueAt = 123456;

  resetFlashcardViewCache();
  assert.equal(getFlashcardState().loaded, false);
  assert.equal(getFlashcardState().loadedKey, '42');
  assert.equal(getFlashcardState().reviewedSession, 5);
  assert.deepEqual(getFlashcardState().forgottenTailIds, [9]);
  assert.equal(getFlashcardState().items.length, 1);

  resetFlashcardViewCache({ resetScope: true });
  assert.equal(getFlashcardState().loadedKey, null);

  resetFlashcardViewCache({ clearData: true });
  assert.equal(shouldSuppressFlashcardSyncEvent(1500), false);
  assert.deepEqual(getFlashcardState().items, []);
  assert.deepEqual(getFlashcardState().forgottenTailIds, []);
  assert.equal(getFlashcardState().reviewedCount, 0);
  assert.equal(getFlashcardState().nextDueAt, null);
});
