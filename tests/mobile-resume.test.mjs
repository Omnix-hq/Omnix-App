import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

const source = readFileSync(new URL('../src-tauri/src/mobile_resume.js', import.meta.url), 'utf8');
const mobileResume = vm.runInNewContext('(' + source.trim() + ')');

function memoryStorage() {
  const values = new Map();
  return {
    get length() { return values.size; },
    getItem: key => values.get(key) ?? null,
    setItem: (key, value) => values.set(key, value),
    removeItem: key => values.delete(key),
    key: index => [...values.keys()][index],
  };
}

test('drafts are isolated by account, workspace and route', () => {
  const resume = mobileResume(memoryStorage());
  resume.saveDraft('alex', 'engineering', '/chat', 'Check the rollout');
  resume.saveDraft('alex', 'engineering', '/chat?conversation=42', 'Follow up');
  resume.saveDraft('sam', 'engineering', '/chat', 'Sam’s draft');
  assert.equal(resume.draft('alex', 'engineering', '/chat'), 'Check the rollout');
  assert.equal(resume.draft('alex', 'engineering', '/chat?conversation=42'), 'Follow up');
  assert.equal(resume.draft('alex', 'product', '/chat'), undefined);

  resume.saveDraft('alex', 'engineering', '/chat', '');
  assert.equal(resume.draft('alex', 'engineering', '/chat'), undefined);
  resume.clear('alex');
  assert.equal(resume.draft('alex', 'engineering', '/chat?conversation=42'), undefined);
  assert.equal(resume.draft('sam', 'engineering', '/chat'), 'Sam’s draft');
});

test('saved pages discard expired entries and cap the number of retained views', () => {
  const resume = mobileResume(memoryStorage());
  resume.savePage('alex', 'engineering', '/expired', { updated: 0 });
  for (let index = 0; index < 10; index++) {
    resume.savePage('alex', 'engineering', '/page-' + index, { updated: Date.now() });
  }
  const pages = resume.read('alex', 'engineering').pages;
  assert.deepEqual(Object.keys(pages), Array.from({ length: 8 }, (_, index) => '/page-' + (index + 2)));
  assert.equal(resume.fresh(pages['/page-9']), true);
});

const NOW = 1_767_225_600_000;
const DAY = 24 * 60 * 60 * 1000;

// The helper reads Date.now() from its own context, so the clock is fixed there.
function resumeAt(now, storage) {
  const atTime = vm.runInNewContext(`Date.now = () => ${now}; (${source.trim()})`);
  return atTime(storage);
}

test('only a page saved less than a day ago, and not in the future, is fresh', () => {
  const resume = resumeAt(NOW, memoryStorage());
  assert.equal(resume.fresh({ updated: NOW }), true);
  assert.equal(resume.fresh({ updated: NOW - DAY + 1 }), true);
  assert.equal(resume.fresh({ updated: NOW - DAY }), false);
  assert.equal(resume.fresh({ updated: NOW + 1 }), false);
  assert.equal(resume.fresh({ updated: NOW + DAY }), false);
  for (const updated of [undefined, null, '1767225600000', Number.NaN, Infinity, -Infinity]) {
    assert.equal(resume.fresh({ updated }), false, String(updated));
  }
  assert.equal(resume.fresh(undefined), false);
  assert.equal(resume.fresh(null), false);
});

test('a page dated tomorrow is dropped without touching another account', () => {
  const storage = memoryStorage();
  const resume = resumeAt(NOW, storage);
  resume.savePage('alex', 'engineering', '/tomorrow', { updated: NOW + DAY });
  resume.savePage('sam', 'engineering', '/inbox', { updated: NOW + DAY });
  resume.saveDraft('sam', 'engineering', '/chat', 'Sam’s draft');
  resume.savePage('alex', 'engineering', '/now', { updated: NOW });

  assert.deepEqual(Object.keys(resume.read('alex', 'engineering').pages), ['/now']);
  assert.equal(resume.fresh(resume.read('alex', 'engineering').pages['/now']), true);
  assert.deepEqual(Object.keys(resume.read('sam', 'engineering').pages), ['/inbox']);
  assert.equal(resume.draft('sam', 'engineering', '/chat'), 'Sam’s draft');
});

test('clearing drafts at capacity preserves unrelated drafts and their order', () => {
  const resume = mobileResume(memoryStorage());
  const routes = Array.from({ length: 16 }, (_, i) => '/' + i);
  const saved = () => Object.keys(resume.read('alex', 'engineering.drafts'));
  for (const route of routes) resume.saveDraft('alex', 'engineering', route, 'Draft ' + route);
  resume.saveDraft('sam', 'engineering', '/4', 'Keep this');

  resume.saveDraft('alex', 'engineering', '/missing', '');
  assert.deepEqual(saved(), routes);
  resume.saveDraft('alex', 'engineering', '/16', 'New draft');
  assert.deepEqual(saved(), [...routes.slice(1), '/16']);

  resume.saveDraft('alex', 'engineering', '/4', '');
  assert.deepEqual(saved(), [...routes.slice(1).filter(route => route !== '/4'), '/16']);
  assert.equal(resume.draft('sam', 'engineering', '/4'), 'Keep this');
});
