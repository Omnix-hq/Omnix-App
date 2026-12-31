import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

const source = name => readFileSync(new URL('../src-tauri/src/' + name + '.js', import.meta.url), 'utf8');
function settingsViews(intl = Intl) {
  const settings = vm.runInNewContext('(' + source('desktop_settings_view') + ')', { Intl: intl })({});
  const nativeSettings = vm.runInNewContext('(' + source('native_settings') + ')', {
    Intl: intl, AbortController, URLSearchParams, location: { search: '' },
    matchMedia: () => ({ matches: false, addEventListener() {} }),
  });
  return { settings, nativeSettings };
}
const views = settingsViews();

async function nativeAvatar(name, photo, { nativeSettings } = views) {
  const elements = new Map();
  function element(tag, classes = '') {
    const listeners = new Map();
    let content = '', src;
    const node = {
      tag, dataset: {}, children: [], isConnected: true,
      setAttribute() {},
      addEventListener(type, listener) { listeners.set(type, listener); },
      dispatchEvent(event) { listeners.get(event.type)?.(event); },
      get textContent() { return content; },
      set textContent(value) { content = String(value); this.children = []; },
      srcAssignments: 0,
      get src() { return src; },
      set src(value) { src = value; this.srcAssignments++; },
      append(...nodes) { this.children.push(...nodes); },
      replaceChildren(...nodes) { this.children = nodes; },
      querySelector: selector => elements.get(selector),
      querySelectorAll: () => [],
    };
    for (const key of classes.split(' ')) elements.set('.' + key, node);
    return node;
  }
  const sync = nativeSettings({
    doc: { documentElement: { dataset: {}, hasAttribute: () => false } },
    element, button: () => element('button'), link: () => element('a'),
    api: {
      context: () => ({ user: 'sample' }),
      get: async () => ({ display_name: name, avatar_url: photo }),
    },
  });
  sync(element('main'), '/settings');
  await new Promise(resolve => setImmediate(resolve));
  return elements.get('.on-profile-avatar');
}

const panel = (name, photo, { settings } = views) => settings.panel({ section: 'Personal info', data: { name, photo } });

for (const [name, expected] of [
  ['👩🏽‍💻 Alex', '👩🏽‍💻A'],
  ['e\u0301mile', 'E\u0301'],
  ['  ada   lovelace byron ', 'AL'],
]) {
  test('Profile initials preserve the first grapheme of each of up to two words: ' + name, async () => {
    assert.equal((await nativeAvatar(name)).textContent, expected);
    assert.ok(panel(name).includes('>' + expected + '</span>'));
  });
}

test('A saved profile image takes precedence over initials', async () => {
  const photo = 'https://example.test/photo.png';
  const avatar = await nativeAvatar('Ada Lovelace', photo);
  assert.equal(avatar.children[0].tag, 'img');
  assert.equal(avatar.children[0].src, photo);
  const html = panel('Ada Lovelace', photo);
  assert.ok(html.includes('src="' + photo + '"'));
  assert.ok(!html.includes('profile-picture initials'));
});

test('Without Intl.Segmenter, initials keep full code points and composed accents', async () => {
  const legacy = settingsViews({});
  for (const [name, expected] of [
    ['🌱 Lee', '🌱L'],
    ['e\u0301mile Torres', 'ÉT'],
    ['ada lovelace', 'AL'],
  ]) {
    assert.equal((await nativeAvatar(name, undefined, legacy)).textContent, expected);
    assert.ok(panel(name, undefined, legacy).includes('>' + expected + '</span>'));
  }
});

for (const name of ['👩🏽‍💻 Alex', 'e\u0301mile Torres', 'Ada Lovelace']) {
  test('Failed photo falls back to the same initials as no photo: ' + name, async () => {
    const photo = 'https://example.test/photo.png';
    const expected = (await nativeAvatar(name)).textContent;
    const avatar = await nativeAvatar(name, photo);
    const image = avatar.children[0];
    image.dispatchEvent({ type: 'error' });
    assert.equal(avatar.textContent, expected);
    assert.equal(avatar.children.length, 0);
    assert.equal(image.src, photo);
    assert.equal(image.srcAssignments, 1);
  });
}

test('Successful photo remains rendered', async () => {
  const photo = 'https://example.test/photo.png';
  const avatar = await nativeAvatar('Ada Lovelace', photo);
  const image = avatar.children[0];
  image.dispatchEvent({ type: 'load' });
  assert.equal(avatar.children[0], image);
  assert.equal(image.src, photo);
  assert.equal(image.srcAssignments, 1);
});

test('Disallowed photo URL still shows initials', async () => {
  const avatar = await nativeAvatar('Ada Lovelace', 'http://example.test/photo.png');
  assert.equal(avatar.textContent, 'AL');
  assert.equal(avatar.children.length, 0);
});
