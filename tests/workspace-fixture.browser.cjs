// Run with Node and Playwright Chromium. All API calls use synthetic data.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const source = name => fs.readFileSync(path.join(__dirname, '..', 'src-tauri', 'src', name), 'utf8');
const svg = fs.readFileSync(path.join(__dirname, '..', 'src-tauri/icons/omnix-web.svg')).toString('base64');
const { version } = require('../package.json');
const origin = 'https://www.omni-x.co.in';

function sampleTransport() {
  const workspaces = [{ id: 'studio', name: 'Studio' }, { id: 'design', name: 'Design' }];
  const tasks = {
    studio: { id: 'brief', title: 'Write the brief', status: 'planned' },
    design: { id: 'logo', title: 'Review the logo', status: 'active', description: 'Compare both sketches.' },
  };
  return {
    context: () => ({ user: 'sample', workspace: 'studio' }),
    async get(url) {
      if (url === '/workspaces' || url === '/workspaces/hierarchy') return workspaces;
      const [, scope, workspace, resource] = url.split('/');
      if (scope !== 'workspaces') return [];
      const task = tasks[workspace];
      if (!task) return [];
      if (resource === 'tasks') return [task];
      if (resource === 'activity') return [{ summary: 'Created: ' + task.title }];
      if (resource?.startsWith('search?')) return { items: [{ ...task, type: 'task', url: '/tasks?id=' + task.id }] };
      return [];
    },
  };
}

// The renderer checks its origin. Serve its documents locally and block all other requests.
// A custom transport runs in the browser, so keep its sample data inside the function.
async function openWorkspace(page, { platform = 'macos', transport = sampleTransport, start = '/dashboard' } = {}) {
  const phone = platform === 'android' || platform === 'ios';
  const css = (source('desktop_ui.css') + (phone ? '\n' + source('mobile_ui.css') : ''))
    .replace('__OMNIX_WEB_LOGO__', 'url(data:image/svg+xml;base64,' + svg + ')');
  const scripts = ['desktop_icons', 'desktop_views', 'desktop_settings_view', 'desktop_data', 'desktop_ui'];
  if (phone) scripts.push('mobile_views', 'mobile_resume');
  const assets = scripts.map(name => source(name + '.js')).join('\n');
  const html = `<!doctype html><meta charset="utf-8"><body><script>${assets}
    installOmnixDesktop(${JSON.stringify(css)}, icons, ${phone ? 'mobileViews' : 'desktopViews'}, desktopSettingsView, desktopData,
      ${transport}, () => {}, '', ${JSON.stringify(platform)}, '', ${phone ? 'mobileResume' : 'null'}, ${JSON.stringify(version)});
    </script>`;
  await page.route('**/*', route => {
    const request = route.request();
    return request.isNavigationRequest() && new URL(request.url()).origin === origin
      ? route.fulfill({ contentType: 'text/html', body: html }) : route.abort();
  });
  await page.goto(origin + start);
}

module.exports = { openWorkspace, origin };

async function check(browser) {
  const page = await browser.newPage();
  page.setDefaultTimeout(5000);
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));
  const home = page.locator('.viewport .home');
  try {
    await openWorkspace(page);
    await home.getByText('Write the brief', { exact: true }).waitFor();
    await page.locator('.workspaceButton').click();
    await page.getByRole('button', { name: 'Switch to Design', exact: true }).click();
    const task = home.getByText('Review the logo', { exact: true });
    await task.waitFor();
    assert.equal(await home.getByText('Write the brief', { exact: true }).count(), 0);
    await task.click();
    await page.waitForURL('**/tasks?id=logo');
    await page.locator('.record-detail').getByText('Compare both sketches.').waitFor();
    await page.goBack();
    await task.waitFor();
    await page.locator('.sidebar [data-action="nav:/search"]').click();
    await page.getByRole('searchbox').fill('logo');
    await page.locator('#search-results').getByText('Review the logo', { exact: true }).waitFor();
    await page.locator('.sidebar [data-action="nav:/notifications"]').click();
    await page.locator('.inbox').getByText('Created: Review the logo').waitFor();
    assert.deepEqual(errors, []);
    console.log('Workspace fixture passed: Home, switch, task, return, Search and Inbox');
  } finally { await page.close(); }
}

function searchTransport() {
  const workspaces = [{ id: 'studio', name: 'Studio' }, { id: 'design', name: 'Design' }];
  window.searchRequests = [];
  return {
    context: () => ({ user: 'sample', workspace: 'studio' }),
    async get(url) {
      if (url === '/workspaces' || url === '/workspaces/hierarchy') return workspaces;
      const { pathname, searchParams } = new URL(url, location.origin);
      if (!pathname.endsWith('/search')) return [];
      // Keep responses under the test's control, even when the caller aborts.
      const params = [pathname, searchParams.get('q'), searchParams.get('cursor') ?? '0'];
      return new Promise((resolve, reject) => window.searchRequests.push({ params, resolve, reject }));
    },
  };
}

async function checkSearchPages(browser, platform) {
  const page = await browser.newPage({ viewport: { width: platform === 'android' ? 360 : 1280, height: 780 } });
  page.setDefaultTimeout(5000);
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));
  try {
    await openWorkspace(page, { platform, start: '/search', transport: searchTransport });
    const input = page.getByRole('searchbox');
    const results = page.locator('#search-results');
    const titles = () => results.locator('button.record-row strong').allTextContents();
    const more = results.getByRole('button', { name: 'Load more results' });
    const task = { type: 'task', id: '1', title: 'Write the brief', url: '/tasks?id=1' };
    const decision = { type: 'decision', id: '1', title: 'Approve the brief', url: '/decisions?id=1' };
    async function request(query, cursor, workspace = 'studio') {
      const pending = await page.waitForFunction(() => window.searchRequests.shift());
      assert.deepEqual(await pending.evaluate(r => r.params), ['/workspaces/' + workspace + '/search', query, String(cursor)]);
      return data => pending.evaluate((r, value) => value ? r.resolve(value) : r.reject(new Error('Offline')), data);
    }

    await input.fill('brief');
    const first = await request('brief', 0);
    await first({ items: [task], pagination: { next_cursor: 17 } });
    await results.getByText(task.title, { exact: true }).waitFor();
    assert.ok(await more.isVisible(), 'A next cursor should expose Load more results');
    await more.click();
    const failed = await request('brief', 17);
    assert.ok(await results.getByRole('button', { name: 'Loading more…' }).isDisabled());
    await failed(null);
    assert.deepEqual(await titles(), [task.title]);
    await results.getByRole('button', { name: 'Retry' }).click();
    const retry = await request('brief', 17);
    if (platform === 'linux') {
      await page.locator('.segments').getByRole('button', { name: 'Decisions' }).click();
      assert.deepEqual(await titles(), []);
    }
    await retry({ items: [task, decision], pagination: { next_cursor: 17 } });
    if (platform === 'linux') {
      assert.deepEqual(await titles(), [decision.title]);
      await page.locator('.segments').getByRole('button', { name: 'All results' }).click();
    }
    assert.deepEqual(await titles(), [task.title, decision.title]);
    assert.equal(await more.count(), 0);

    await input.fill('old');
    const old = await request('old', 0);
    await old({ items: [task], pagination: { next_cursor: 3 } });
    await more.click();
    const late = await request('old', 3);
    await input.fill('new');
    const current = await request('new', 0);
    await current({ items: [decision], pagination: { next_cursor: 9 } });
    await late({ items: [task] });
    assert.deepEqual(await titles(), [decision.title]);
    await more.click();
    const cleared = await request('new', 9);
    await input.clear();
    await cleared({ items: [task], pagination: { next_cursor: 10 } });
    assert.deepEqual(await titles(), []);
    assert.equal(await more.count(), 0);
    if (platform === 'linux') {
      await input.fill('plan');
      const studio = await request('plan', 0);
      await studio({ items: [task], pagination: { next_cursor: 5 } });
      await more.click();
      const previous = await request('plan', 5);
      await page.locator('.workspaceButton').click();
      await page.getByRole('button', { name: 'Switch to Design', exact: true }).click();
      await input.fill('plan');
      const design = await request('plan', 0, 'design');
      await design({ decisions: [decision] });
      await previous({ items: [task], pagination: { next_cursor: 6 } });
      assert.deepEqual(await titles(), [decision.title]);
      assert.equal(await more.count(), 0);
    }
    assert.deepEqual(errors, []);
    console.log('Search pagination passed for ' + platform);
  } finally { await page.close(); }
}

if (require.main === module) {
  (async () => {
    const browser = await chromium.launch();
    try {
      await check(browser);
      await checkSearchPages(browser, 'linux');
      await checkSearchPages(browser, 'android');
    } finally { await browser.close(); }
  })().catch(error => { console.error(error); process.exitCode = 1; });
}
