// Run with Node and Playwright Chromium. All data and responses are local fixtures.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const read = file => fs.readFileSync(path.join(__dirname, '../src-tauri/src', file), 'utf8');
const items = [
  { id: '1', type: 'task', url: '/tasks?id=1', title: 'Review notes', preview: 'Keep <b>[DRAFT]</b> and [draft].' },
  { id: '2', type: 'decision', url: '/decisions?id=2', title: 'Naming', context: 'Use .* after [Draft]' },
  { id: '3', type: 'task', url: '/tasks?id=3', title: '[draft] Checklist', preview: 'Ready for review' },
];
const filterItems = [
  { id: '4', type: 'source', url: '/sources?id=4', title: 'Project brief', preview: 'Orbit goals' },
  { id: '5', type: 'file', url: '/files?id=5', title: 'Budget sheet', preview: 'Orbit costs' },
  { id: '6', type: 'document', url: '/documents?id=6', title: 'Meeting notes', preview: 'Orbit kickoff' },
  { id: '7', type: 'task', url: '/tasks?id=7', title: 'Book room', preview: 'Orbit planning' },
];

async function checkTitles(rows, expected) {
  assert.equal(await rows.count(), expected.length);
  for (const title of expected) {
    assert.ok(await rows.filter({ hasText: title }).isVisible(), 'Expected result: ' + title);
  }
}

async function check(browser, platform) {
  const dialog = platform === 'dialog';
  const phone = platform === 'android' || platform === 'ios';
  const page = await browser.newPage({ viewport: { width: phone || dialog ? 360 : 1100, height: 780 } });
  page.setDefaultTimeout(5000);
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));
  try {
    await page.route('**/*', route => route.request().isNavigationRequest()
      ? route.fulfill({ contentType: 'text/html', body: '<!doctype html><body></body>' }) : route.abort());
    await page.goto('https://www.omni-x.co.in/search');
    const assets = dialog ? ['native_search'] : ['desktop_icons', 'desktop_views', 'mobile_views',
      'desktop_settings_view', 'desktop_data', 'desktop_ui'];
    await page.addScriptTag({ content: assets.map(name => read(name + '.js')).join('\n') });
    const css = dialog ? read('native_ui.css') : read('desktop_ui.css') + (phone ? read('mobile_ui.css') : '');
    await page.evaluate(({ platform, phone, items, filterItems, css }) => {
      const api = {
        context: () => ({ user: 'sample', workspace: 'studio' }),
        sameScope: () => true,
        async get(url) {
          if (url.startsWith('/workspaces/studio/search?')) {
            const query = new URL(url, location.origin).searchParams.get('q');
            return { items: query === 'Orbit' ? filterItems : items };
          }
          if (url === '/workspaces' || url === '/workspaces/hierarchy') return [{ id: 'studio', name: 'Studio' }];
          return [];
        },
      };
      if (platform === 'dialog') {
        const element = (tag, className = '', textContent = '') =>
          Object.assign(document.createElement(tag), { className, textContent });
        document.documentElement.dataset.omnixApp = '';
        document.head.append(element('style', '', css));
        nativeSearch({ doc: document, element, api, workspaceName: () => 'Studio',
          button: (label, action) => {
            const control = element('button', '', label);
            control.addEventListener('click', action);
            return control;
          },
          link: (label, href) => Object.assign(element('a', '', label), { href }),
        }).open();
      } else {
        installOmnixDesktop(css, icons, phone ? mobileViews : desktopViews, desktopSettingsView,
          desktopData, () => api, () => {}, '', platform, '', null, '0.2.1');
      }
    }, { platform, phone, items, filterItems, css });
    const input = page.getByRole('searchbox');
    const rows = page.locator(dialog ? '.on-search-results a' : '#search-results button.record-row');
    if (dialog) {
      const allTitles = filterItems.map(item => item.title);
      await input.fill('Orbit');
      await rows.first().waitFor();
      await checkTitles(rows, allTitles);
      assert.deepEqual(await rows.locator('mark').allTextContents(), Array(4).fill('Orbit'));
      await page.getByText('Filters', { exact: true }).click();
      const type = page.getByRole('combobox', { name: 'Type', exact: true });
      await type.selectOption({ label: 'Sources' });
      await checkTitles(rows, ['Project brief', 'Budget sheet', 'Meeting notes']);
      await type.selectOption({ label: 'Tasks' });
      await checkTitles(rows, ['Book room']);
      await page.getByRole('button', { name: 'Clear filters' }).click();
      await checkTitles(rows, allTitles);
    }
    await input.fill(' [draft] ');
    await rows.nth(2).waitFor();
    if (dialog) await checkTitles(rows, items.map(item => item.title));
    assert.deepEqual(await rows.locator('mark').allTextContents(), ['[DRAFT]', '[draft]', '[Draft]']);
    assert.equal(await rows.locator('b').count(), 0);
    assert.ok((await rows.first().textContent()).includes(items[0].preview));
    await input.fill('.*');
    await rows.nth(2).waitFor();
    assert.deepEqual(await rows.locator('mark').allTextContents(), ['.*']);
    await rows.nth(2).click();
    await page.waitForURL('**/tasks?id=3');
    assert.deepEqual(errors, []);
  } finally {
    await page.close();
  }
}

async function checkSearchPreviews(browser) {
  for (const platform of ['dialog', 'android', 'ios', 'linux']) {
    await check(browser, platform);
    console.log('Search previews passed for ' + platform);
  }
}

module.exports = checkSearchPreviews;

if (require.main === module) {
  (async () => {
    const browser = await chromium.launch();
    try { await checkSearchPreviews(browser); } finally { await browser.close(); }
  })().catch(error => { console.error(error); process.exitCode = 1; });
}
