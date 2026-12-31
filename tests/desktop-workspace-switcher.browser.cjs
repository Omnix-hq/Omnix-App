// Run with Node and Playwright. All workspace data stays in this fixture.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const checkNativeEvidence = require('./native-evidence.browser.cjs');
const checkSparkPanel = require('./spark.browser.cjs');
const checkTeamMembers = require('./team-members.browser.cjs');
const read = file => fs.readFileSync(path.join(__dirname, '../src-tauri/src', file), 'utf8');
const assets = ['desktop_icons', 'desktop_views', 'desktop_settings_view', 'desktop_data', 'desktop_ui']
  .map(name => read(name + '.js')).join('\n');
const logo = fs.readFileSync(path.join(__dirname, '../src-tauri/icons/omnix-web.svg')).toString('base64');
const css = read('desktop_ui.css').replace('__OMNIX_WEB_LOGO__', 'url(data:image/svg+xml;base64,' + logo + ')');

function transport() {
  return {
    context: () => ({ user: 'test', workspace: 'studio' }),
    async request(url, { body, signal, workspace }) {
      if (url !== '/chat/stream') throw Error(url);
      const response = new Response(new ReadableStream({
        start(controller) {
          const send = event => controller.enqueue(new TextEncoder().encode('data: ' + JSON.stringify(event) + '\n'));
          const stream = {
            body, signal, workspace, send,
            finish(content) {
              send({ type: 'done', content });
              controller.close();
            },
          };
          window.stream = stream;
          signal.addEventListener('abort', () => {
            if (!stream.delayAbort) controller.error(signal.reason);
          }, { once: true });
        },
      }));
      window.stream.readerBody = response.body;
      return response;
    },
    async get(url) {
      if (url === '/workspaces/hierarchy') return [
        { id: 'studio', name: 'Studio', member_count: 3, subspaces: [
          { id: 'design', name: 'Design', subspaces: [{ id: 'logos', name: 'Logos' }] },
          { id: 'ops', name: 'Deployment & Infrastructure' },
        ] },
        { id: 'research', name: 'Research', member_count: 1 },
        { id: 'lab', name: 'Lab', parent_workspace_id: 'research' },
        { id: 'other', name: 'Operations' },
      ];
      if (url.endsWith('/tasks')) return [{ id: 'one', title: url.includes('/design/') ? 'Design task' : 'Studio task', status: 'planned' }];
      return [];
    },
  };
}

async function setup(page, theme) {
  const html = `<!doctype html><meta charset="utf-8"><body><script>${assets}
    localStorage.setItem('omnix.desktop.theme', '${theme}');
    installOmnixDesktop(${JSON.stringify(css)}, icons, desktopViews, desktopSettingsView, desktopData,
      ${transport}, () => {}, '', 'macos', '', null, '0.2.1');
    </script>`;
  await page.route('**/*', route => route.request().isNavigationRequest()
    ? route.fulfill({contentType: 'text/html', body: html}) : route.abort());
}

async function checkChat(browser) {
  const page = await browser.newPage();
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));
  page.setDefaultTimeout(5000);
  const draft = page.locator('#draft');
  const button = name => page.getByRole('button', { name, exact: true });
  const send = async text => {
    await draft.fill(text);
    await button('Send').click();
    await button('Stop').waitFor();
  };
  try {
    await page.clock.install();
    await setup(page, 'light');
    await page.goto('https://www.omni-x.co.in/chat');
    await send('First question');
    await page.evaluate(() => {
      window.stream.send({ type: 'init', conversation_id: 'first' });
      window.stream.send({ type: 'token', text: 'Partial answer' });
    });
    await page.getByText('Partial answer', { exact: true }).waitFor();
    await draft.fill('Second question');
    await button('Stop').click();
    await button('Send').waitFor();
    assert.equal(await button('Retry').count(), 0);
    assert.equal(await page.locator('#feedback').textContent(), 'Response stopped.');
    assert.equal(await page.locator('.answer').textContent(), 'Partial answer');
    assert.equal(await draft.inputValue(), 'Second question');

    await button('Send').click();
    await button('Stop').waitFor();
    await draft.fill('Keep this follow-up');
    // Advance past the 45-second read timeout without a wall-clock wait.
    await page.clock.fastForward(45_001);
    await button('Retry').waitFor();
    assert.equal(await draft.inputValue(), 'Keep this follow-up');
    await button('Retry').click();
    await button('Stop').waitFor();
    assert.equal(await page.evaluate(() => window.stream.body.message), 'Second question');
    await page.evaluate(() => window.stream.finish('Retried answer'));
    await page.getByText('Retried answer', { exact: true }).waitFor();
    assert.equal(await draft.inputValue(), 'Keep this follow-up');
    assert.equal(await page.locator('.bubble').count(), 2);

    // Deliver a queued response even after the old workspace has been left.
    await button('New chat').click();
    await send('Studio question');
    await page.evaluate(() => { window.stream.delayAbort = true; });
    await button('Switch workspace').click();
    await button('Switch to Research').click();
    await page.getByRole('textbox', { name: 'Ask about Research…' }).fill('Research draft');
    assert.equal(await page.evaluate(() => window.stream.workspace), 'studio');
    assert.ok(await page.evaluate(() => window.stream.signal.aborted));
    await page.evaluate(() => {
      window.stream.send({ type: 'init', conversation_id: 'late' });
      window.stream.finish('Late Studio answer');
    });
    await page.waitForFunction(() => !window.stream.readerBody.locked);
    assert.equal(await button('Retry').count(), 0);
    assert.equal(new URL(page.url()).search, '');
    assert.equal(await page.getByText('Late Studio answer').count(), 0);
    assert.equal(await draft.inputValue(), 'Research draft');
    assert.deepEqual(errors, []);
    console.log('Chat stream passed');
  } finally { await page.close(); }
}

async function check(browser, width, theme) {
  const page = await browser.newPage({ viewport: {width, height: width === 360 ? 520 : 800} });
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));
  page.setDefaultTimeout(5000);
  await setup(page, theme);
  const dialog = page.locator('dialog');
  const option = name => dialog.getByRole('button', {name, exact: true});
  const trigger = page.locator('.workspaceButton');
  const search = dialog.getByLabel('Find a workspace');
  const expand = option('Subspaces in Studio');
  const design = option('Switch to Design');
  try {
    const started = performance.now();
    await page.goto('https://www.omni-x.co.in/dashboard');
    await page.getByText('Studio task', {exact: true}).waitFor();
    if (process.env.OMNIX_PREVIEWS) {
      await require('../.github/scripts/renderer-budget.cjs')(page, 'Desktop ' + width, started, async () => {
        await trigger.click();
        await search.waitFor();
        await page.keyboard.press('Escape');
        await dialog.waitFor({state: 'hidden'});
      });
    }
    await page.locator('#draft').fill('Keep this draft');
    await trigger.click();
    await search.waitFor();
    assert.ok(await page.locator('.viewport .home').isVisible());
    assert.ok(await page.locator('.crumb button').isVisible());
    assert.ok(await search.evaluate(el => el.matches(':focus')));
    assert.equal(await dialog.locator('[data-action^="workspace:"]:visible').count(), 3);
    assert.equal(await expand.getAttribute('aria-expanded'), 'false');
    assert.equal(await design.count(), 0);
    assert.equal(await option('Subspaces in Operations').count(), 0);
    if (process.env.OMNIX_PREVIEWS) await page.screenshot({path: path.join(process.env.OMNIX_PREVIEWS, theme + '-closed.png')});
    await expand.click();
    await design.waitFor();
    assert.equal(await expand.getAttribute('aria-expanded'), 'true');
    assert.equal(await option('Switch to Lab').count(), 0);
    assert.equal(await option('Switch to Logos').count(), 0);
    assert.equal(await option('Switch to Studio').getAttribute('aria-pressed'), 'true');
    await option('Subspaces in Design').click();
    await option('Switch to Logos').waitFor();
    assert.ok(await dialog.evaluate(el => el.scrollWidth <= el.clientWidth && el.getBoundingClientRect().bottom <= innerHeight));
    if (process.env.OMNIX_PREVIEWS) await page.screenshot({path: path.join(process.env.OMNIX_PREVIEWS, theme + '-open.png')});
    await expand.click();
    assert.equal(await design.count(), 0);
    await search.fill('infrastructure');
    assert.equal(await option('Switch to Research').count(), 0);
    assert.equal(await option('Switch to Deployment & Infrastructure').count(), 0);
    await expand.click();
    await option('Switch to Deployment & Infrastructure').waitFor();
    assert.equal(await design.count(), 0);
    await search.fill('missing');
    await dialog.getByText('No workspaces match your search.').waitFor();
    await option('Close').click();
    assert.equal(await page.locator('#draft').inputValue(), 'Keep this draft');
    await trigger.click();
    assert.equal(await search.inputValue(), '');
    assert.equal(await design.count(), 0);
    await page.keyboard.press('Escape');
    await dialog.waitFor({state: 'hidden'});
    await page.locator('.workspaceButton:focus').waitFor();
    await page.locator('.sidebar [data-action="nav:/tasks"]').click();
    await page.getByText('Studio task', {exact: true}).click();
    await page.waitForURL('**/tasks?id=one');
    await trigger.click();
    await expand.click();
    await design.click();
    await page.waitForURL('**/tasks');
    await page.getByText('Design task', {exact: true}).waitFor();
    assert.equal(await page.getByText('Studio task', {exact: true}).count(), 0);
    assert.equal(await page.evaluate(() => localStorage.getItem('omnix.activeWorkspaceId.test')), 'design');
    await trigger.click();
    await option('Manage workspaces').click();
    await page.waitForURL('**/workspace');
    assert.deepEqual(errors, []);
    console.log(theme, width, 'passed');
  } finally { await page.close(); }
}

(async () => {
  const browser = await chromium.launch();
  try {
    await checkNativeEvidence(browser);
    await checkSparkPanel(browser);
    await check(browser, 1280, 'light');
    await check(browser, 360, 'dark');
    await checkChat(browser);
    await checkTeamMembers(browser);
  } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
