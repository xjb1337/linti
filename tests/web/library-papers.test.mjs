import test from 'node:test';
import assert from 'node:assert/strict';
import { installWebTestGlobals } from './helpers.mjs';

installWebTestGlobals();

const {
  renderBankBrowse,
  invalidateLibraryCache,
  isLibraryRouteBankScoped,
  resetLibraryCache,
} = await import('../../app/src/main/assets/web/library.js');
const {
  sortPapers,
  filterPapersByBank,
  filterPapersByQuery,
  groupPapers,
  renderPapersView,
  resetPapersViewCache,
} = await import('../../app/src/main/assets/web/papers.js');

test('invalidateLibraryCache forces re-fetch on unchanged key and queues follow-up when in-flight', async () => {
  resetLibraryCache();
  let browseCalls = 0;
  let resolveSecond = null;
  const root = document.createElement('div');
  const ctx = {
    state: {
      route: 'bank',
      activeBankId: 1,
      bankMeta: { chapters: [] },
      banks: [{ id: 1, name: 'Test' }],
    },
    api: {
      browseQuestions: () => {
        browseCalls += 1;
        if (browseCalls === 2) {
          return new Promise((resolve) => {
            resolveSecond = resolve;
          });
        }
        return Promise.resolve({
          items: [{ id: browseCalls, type: 'SINGLE', stem: `Q${browseCalls}`, options: [], answer: 'A' }],
          total: 1,
          matchedIds: [browseCalls],
        });
      },
    },
    navigate: () => {},
    toast: () => {},
  };

  assert.equal(isLibraryRouteBankScoped('bank'), true);

  renderBankBrowse(root, ctx);
  await new Promise((r) => setImmediate(r));
  assert.equal(browseCalls, 1);

  renderBankBrowse(root, ctx);
  await new Promise((r) => setImmediate(r));
  assert.equal(browseCalls, 1);

  invalidateLibraryCache('bank');
  renderBankBrowse(root, ctx);
  assert.equal(browseCalls, 2);

  invalidateLibraryCache('bank');
  resolveSecond({
    items: [{ id: 2, type: 'SINGLE', stem: 'Q2', options: [], answer: 'A' }],
    total: 1,
    matchedIds: [2],
  });
  await new Promise((r) => setImmediate(r));
  await new Promise((r) => setImmediate(r));
  assert.equal(browseCalls, 3);

  resetLibraryCache();
});

test('papers cache reset with clearData=true drops stale items and triggers reload', async () => {
  let paperCalls = 0;
  const root = document.createElement('div');
  const ctx = {
    state: { route: 'papers', activeBankId: 1, banks: [{ id: 1, name: 'B1' }] },
    api: {
      getPapers: async () => {
        paperCalls += 1;
        return { papers: [{ id: paperCalls, title: `Paper ${paperCalls}`, questionCount: 5 }] };
      },
    },
    navigate: () => {},
    toast: () => {},
  };
  renderPapersView(root, ctx);
  await new Promise((r) => setImmediate(r));
  assert.equal(paperCalls, 1);

  resetPapersViewCache({ clearData: true });
  renderPapersView(root, ctx);
  await new Promise((r) => setImmediate(r));
  assert.equal(paperCalls, 2);
});

test('sortPapers, groupPapers, filterPapersByBank and filterPapersByQuery behave deterministically', () => {
  const sample = [
    { id: 3, bankId: 2, bankName: '外科题库', year: 2024, title: '乙卷', source: 'OFFICIAL' },
    { id: 1, bankId: 1, bankName: '内科题库', year: 2025, title: '真题一', source: 'OFFICIAL', sourceNote: '完整版' },
    { id: 2, bankId: 1, bankName: '内科题库', year: 2024, title: '甲卷', source: 'RECALLED' },
    { id: 4, bankId: 1, bankName: '内科题库', year: 2025, title: '真题二', source: 'UNVERIFIED' },
  ];

  const sorted = sortPapers(sample);
  assert.equal(sorted.length, 4);
  assert.equal(sorted[0].year, 2025);
  assert.equal(sorted[1].year, 2025);
  assert.ok(sorted[0].title.localeCompare(sorted[1].title, 'zh-CN') <= 0);
  assert.equal(sorted[2].year, 2024);
  assert.equal(sorted[3].year, 2024);
  assert.ok(sorted[2].title.localeCompare(sorted[3].title, 'zh-CN') <= 0);

  const byYear = groupPapers(sample, 'year');
  assert.deepEqual(byYear.map((g) => g.year), [2025, 2024]);
  assert.equal(byYear[0].label, '2025 年');
  assert.equal(byYear[0].count, 2);
  assert.equal(byYear[1].label, '2024 年');
  assert.equal(byYear[1].count, 2);

  const byBank = groupPapers(sample, 'bank');
  assert.deepEqual(byBank.map((g) => g.bankId), [1, 2]);
  assert.equal(byBank[0].label, '内科题库');
  assert.equal(byBank[0].count, 3);
  assert.equal(byBank[0].papers[0].year, 2025);
  assert.equal(byBank[0].papers[2].year, 2024);
  assert.equal(byBank[1].label, '外科题库');
  assert.equal(byBank[1].count, 1);

  assert.equal(filterPapersByBank(sample, 'all').length, 4);
  assert.equal(filterPapersByBank(sample, null).length, 4);
  assert.deepEqual(filterPapersByBank(sample, 2).map((p) => p.id), [3]);

  assert.deepEqual(filterPapersByQuery(sample, '完整版').map((p) => p.id), [1]);
  assert.deepEqual(filterPapersByQuery(sample, '外科').map((p) => p.id), [3]);
  assert.deepEqual(filterPapersByQuery(sample, '2025').map((p) => p.year), [2025, 2025]);
  assert.equal(filterPapersByQuery(sample, '不存在的卷子').length, 0);
});
