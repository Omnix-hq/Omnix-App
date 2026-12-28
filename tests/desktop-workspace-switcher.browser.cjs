// Run with Node and Playwright. All workspace data stays in this fixture.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const checkSparkPanel = require('./spark.browser.cjs');
const read = file => fs.readFileSync(path.join(__dirname, '../src-tauri/src', file), 'utf8');
const assets = ['desktop_icons', 'desktop_views', 'desktop_settings_view', 'desktop_data', 'desktop_ui']
  .map(name => read(name + '.js')).join('\n');
const logo = fs.readFileSync(path.join(__dirname, '../src-tauri/icons/omnix-web.svg')).toString('base64');
const css = read('desktop_ui.css').replace('__OMNIX_WEB_LOGO__', 'url(data:image/svg+xml;base64,' + logo + ')');

function transport() {
  return {
    context: () => ({ user: 'test', workspace: 'studio' }),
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

async function check(browser, width, theme) {
  const page = await browser.newPage({ viewport: {width, height: width === 360 ? 520 : 800} });
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));
  page.setDefaultTimeout(5000);
  const html = `<!doctype html><meta charset="utf-8"><body><script>${assets}
    localStorage.setItem('omnix.desktop.theme', '${theme}');
    installOmnixDesktop(${JSON.stringify(css)}, icons, desktopViews, desktopSettingsView, desktopData,
      ${transport}, () => {}, '', 'macos', '', null, '0.2.1');
    </script>`;
  await page.route('**/*', route => route.request().isNavigationRequest()
    ? route.fulfill({contentType: 'text/html', body: html}) : route.abort());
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
    await checkSparkPanel(browser);
    await check(browser, 1280, 'light');
    await check(browser, 360, 'dark');
  } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
