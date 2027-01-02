import test from 'node:test';
import assert from 'node:assert/strict';

const {
  normalizePoint,
  denormalizePoint,
  computeStrokeWidth,
  createScratchpadStore,
} = await import('../../app/src/main/assets/web/scratchpad.js');

test('scratchpad normalize/denormalize preserves relative coordinates across resize and clamps bounds', () => {
  const norm = normalizePoint(250, 150, 1000, 600, 0.8);
  assert.equal(norm.x, 0.25);
  assert.equal(norm.y, 0.25);
  assert.equal(norm.p, 0.8);

  const rotated = denormalizePoint(norm, 768, 1024);
  assert.equal(rotated.x, 192);
  assert.equal(rotated.y, 256);
  assert.equal(rotated.p, 0.8);

  const clamped = normalizePoint(-50, 9999, 500, 500, 99);
  assert.equal(clamped.x, 0);
  assert.equal(clamped.y, 1);
  assert.equal(clamped.p, 1.5);

  const lightPen = computeStrokeWidth(4, 0.2, 'pen');
  const heavyPen = computeStrokeWidth(4, 1.0, 'pen');
  const eraser = computeStrokeWidth(4, 0.2, 'eraser');
  assert.ok(heavyPen > lightPen);
  assert.ok(eraser > heavyPen);
});

test('scratchpad store isolates strokes per questionId and supports undo/clear', () => {
  const store = createScratchpadStore();
  assert.equal(store.hasStrokes(101), false);

  store.addStroke(101, { tool: 'pen', color: '#2563EB', width: 3, points: [{ x: 0.1, y: 0.1, p: 0.5 }] });
  store.addStroke(101, { tool: 'pen', color: '#DC2626', width: 3, points: [{ x: 0.2, y: 0.2, p: 0.7 }] });
  store.addStroke(202, { tool: 'pen', color: 'auto', width: 2, points: [{ x: 0.5, y: 0.5, p: 0.5 }] });

  assert.equal(store.getStrokes(101).length, 2);
  assert.equal(store.getStrokes(202).length, 1);
  assert.equal(store.hasStrokes(101), true);

  const undone = store.undo(101);
  assert.equal(undone.removed.color, '#DC2626');
  assert.equal(store.getStrokes(101).length, 1);
  assert.equal(store.getStrokes(202).length, 1);

  assert.equal(store.clear(101), 1);
  assert.equal(store.hasStrokes(101), false);
  assert.equal(store.hasStrokes(202), true);

  store.clearAll();
  assert.equal(store.hasStrokes(202), false);
});
