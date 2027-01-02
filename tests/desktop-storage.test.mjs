import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

const desktopUiPath = new URL('../src-tauri/src/desktop_ui.js', import.meta.url);

function findBlockEnd(source, startIndex) {
  const openBrace = source.indexOf('{', startIndex);
  assert.notEqual(openBrace, -1, 'expected opening brace for function block');
  let depth = 0;
  for (let index = openBrace; index < source.length; index++) {
    const ch = source[index];
    if (ch === '{') depth++;
    else if (ch === '}') {
      depth--;
      if (depth === 0) return index + 1;
    }
  }
  assert.fail('expected matching closing brace for function block');
}

function loadStorageHelpers(localStorage) {
  const source = readFileSync(desktopUiPath, 'utf8');
  const storedStart = source.indexOf('function stored(');
  assert.notEqual(storedStart, -1, 'expected function stored() in desktop_ui.js');
  const storeStart = source.indexOf('function store(', storedStart);
  assert.notEqual(storeStart, -1, 'expected function store() after stored() in desktop_ui.js');
  const storeEnd = findBlockEnd(source, storeStart);
  const helpersSource = source.slice(storedStart, storeEnd);

  const prefix = source.slice(0, storedStart);
  const firstStoredCall = prefix.indexOf('stored(');
  const backingMaps = [];
  for (const match of prefix.matchAll(/^\s*const\s+(\w+)\s*=\s*new Map\(\);/gm)) {
    const name = match[1];
    if (new RegExp(`\\b${name}\\b`).test(helpersSource)) {
      if (firstStoredCall !== -1) {
        assert.ok(
          match.index < firstStoredCall,
          `${name} must be initialized before the first stored() call to avoid a TDZ error`,
        );
      }
      backingMaps.push(match[0]);
    }
  }

  const snippet = `'use strict';\n${backingMaps.join('\n')}\n${helpersSource}\n({ stored, store })`;
  return vm.runInNewContext(snippet, { localStorage });
}

function memoryStorage(initial = {}) {
  const values = new Map(Object.entries(initial));
  return {
    getItem: key => values.get(key) ?? null,
    setItem: (key, value) => values.set(key, String(value)),
  };
}

test('persists and reads back values when localStorage works', () => {
  const storage = memoryStorage({ 'omnix.desktop.theme': 'system' });
  const { stored, store } = loadStorageHelpers(storage);

  assert.equal(stored('omnix.desktop.theme', 'light'), 'system');
  assert.equal(stored('omnix.missing', 'light'), 'light');
  assert.equal(stored('omnix.missing'), '');

  store('omnix.desktop.theme', 'dark');
  store('omnix.activeWorkspaceId.alex', 'ws-engineering');

  assert.equal(storage.getItem('omnix.desktop.theme'), 'dark');
  assert.equal(storage.getItem('omnix.activeWorkspaceId.alex'), 'ws-engineering');
  assert.equal(stored('omnix.desktop.theme', 'light'), 'dark');
  assert.equal(stored('omnix.activeWorkspaceId.alex', 'ws-default'), 'ws-engineering');
});

test('keeps workspace and theme preferences usable in memory when setItem throws', () => {
  const backing = new Map([['omnix.desktop.theme', 'light']]);
  const quotaError = () => Object.assign(new Error('Quota exceeded'), { name: 'QuotaExceededError' });
  const storage = {
    getItem: key => backing.get(key) ?? null,
    setItem: () => { throw quotaError(); },
  };
  const { stored, store } = loadStorageHelpers(storage);

  assert.doesNotThrow(() => store('omnix.activeWorkspaceId.alex', 'ws-product'));
  assert.doesNotThrow(() => store('omnix.activeWorkspaceId', 'ws-product'));
  assert.doesNotThrow(() => store('omnix.desktop.theme', 'dark'));

  assert.equal(stored('omnix.activeWorkspaceId.alex'), 'ws-product');
  assert.equal(stored('omnix.activeWorkspaceId'), 'ws-product');
  assert.equal(stored('omnix.desktop.theme', 'light'), 'dark');
});

test('returns in-memory value or fallback when getItem throws', () => {
  const securityError = () => Object.assign(new Error('Storage disabled'), { name: 'SecurityError' });
  let readsBlocked = false;
  const backing = new Map();
  const storage = {
    getItem: key => {
      if (readsBlocked) throw securityError();
      return backing.get(key) ?? null;
    },
    setItem: (key, value) => backing.set(key, String(value)),
  };
  const { stored, store } = loadStorageHelpers(storage);

  store('omnix.desktop.theme', 'dark');
  readsBlocked = true;

  assert.equal(stored('omnix.desktop.theme', 'light'), 'dark');
  assert.equal(stored('omnix.unwritten', 'light'), 'light');

  const fullyBlocked = loadStorageHelpers({
    getItem: () => { throw securityError(); },
    setItem: () => { throw securityError(); },
  });
  assert.equal(fullyBlocked.stored('omnix.desktop.theme', 'light'), 'light');
  assert.doesNotThrow(() => fullyBlocked.store('omnix.desktop.theme', 'dark'));
  assert.equal(fullyBlocked.stored('omnix.desktop.theme', 'light'), 'dark');
});
