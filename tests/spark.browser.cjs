// Run with Playwright Chromium installed. Use the bundled panel with simulated Tauri responses.
const assert = require('node:assert/strict');
const { chromium } = require('playwright');
const { pathToFileURL } = require('node:url');
const path = require('node:path');

function mockPanel() {
  let tasks = [];
  const now = Math.floor(Date.now() / 1000);
  const steps = (status, at, sizes) => sizes.map(bytes => ({ outcome: { status, at, bytes } }));
  window.calls = [];
  window.__TAURI_INTERNALS__ = {
    async invoke(command, { request } = {}) {
      if (command === 'spark_status') return { scheduler_storage_blocked: false };
      if (command !== 'spark_request') throw Error(command);
      if (request.kind === 'list') return structuredClone(tasks);
      window.calls.push(request);
      if (request.kind === 'create') {
        tasks = [{
          ...request, version: 1, status: 'scheduled', expires_at: now + 86400, due_at: now + 30,
          sources: request.urls.map(url => ({ url })), activity: [],
          runs: [{ id: 'first', status: 'completed', started_at: now,
            steps: steps('baseline', now, [120, 2, 1, 1024]) }],
        }];
      } else {
        const task = tasks[0];
        if (task.version !== request.version || task.id !== request.id) throw Error('Stale task');
        task.version++;
        if (request.kind === 'edit_goal') task.goal = request.goal;
        if (request.action === 'pause') task.status = 'paused';
        if (request.action === 'resume') task.status = 'scheduled';
        if (request.action === 'run_now') {
          task.status = 'completed';
          task.runs.push({ id: 'second', status: 'completed', started_at: now + 10,
            steps: steps('changed', now + 10, [120, 1, 2, 0]) });
        }
        if (request.action === 'delete') tasks = [];
      }
      return structuredClone(tasks);
    },
  };
}

async function check(browser, width, colorScheme) {
  const page = await browser.newPage({ viewport: { width, height: 720 }, colorScheme, locale: 'en-US' });
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));
  page.setDefaultTimeout(4000);
  await page.addInitScript(mockPanel);
  await page.goto(pathToFileURL(path.resolve(__dirname, '../shell/spark.html')).href);
  const click = name => page.getByRole('button', { name, exact: true }).click();
  const fits = async () => assert.equal(await page.evaluate(() =>
    document.documentElement.scrollWidth <= innerWidth), true);
  const sources = page.locator('#sources');
  const count = page.locator('#source-count');
  assert.equal(await count.textContent(), '0 of 5');
  await click('Use quick test example');
  assert.equal(await count.textContent(), '1 of 5');
  assert.equal(await page.locator('#schedule').inputValue(), 'quick');
  assert.equal(await sources.inputValue(), 'https://example.org/');
  await fits();
  await page.locator('#sources').fill([
    'https://example.org/', 'https://example.org/shrink', 'https://example.org/grow', 'https://example.org/empty',
  ].join('\n'));
  await click('Create task');
  await click('Pause');
  await click('Resume');
  await click('Cancel task');
  await click('Back');
  await click('Edit goal');
  await page.locator('#edited-goal').fill('Compare this page');
  await click('Save goal');
  await click('Run now');
  await page.getByText('Quick test complete.', { exact: false }).waitFor();
  await page.getByText('same size, different content', { exact: false }).waitFor();
  const latest = page.locator('.evidence').first().locator('small');
  assert.match(await latest.nth(1).textContent(), / · 1 byte · −1 byte since /);
  assert.match(await latest.nth(2).textContent(), / · 2 bytes · \+1 byte since /);
  assert.match(await latest.nth(3).textContent(), / · 0 bytes · −1,024 bytes since /);
  await page.locator('summary').first().click();
  const baseline = page.locator('details[data-run="first"]');
  await baseline.getByText('Baseline saved', { exact: true }).first().waitFor();
  assert.match(await baseline.locator('small').nth(2).textContent(), / · 1 byte$/);
  assert.match(await baseline.locator('small').last().textContent(), / · 1,024 bytes$/);
  await fits();
  await click('Delete task');
  await page.locator('#dialog-submit').click();
  await page.getByText('No tasks yet').waitFor();
  assert.equal(await count.textContent(), '0 of 5');
  await sources.fill('  https://example.org/a  \n  \nhttps://example.org/b\n');
  assert.equal(await count.textContent(), '2 of 5');
  const urls = Array.from({ length: 6 }, (_, i) => 'https://example.org/' + i);
  await sources.fill(urls.join('\n'));
  assert.equal(await count.textContent(), '6 of 5 (over limit)');
  assert.equal(await sources.inputValue(), urls.join('\n'));
  await fits();
  await sources.fill(urls.slice(0, 5).join('\n'));
  assert.equal(await count.textContent(), '5 of 5');
  const calls = await page.evaluate(() => window.calls);
  assert.equal(calls[0].quick, true);
  assert.equal(calls[0].daily, false);
  assert.deepEqual(calls.map(c => c.action || c.kind), ['create','pause','resume','edit_goal','run_now','delete']);
  assert.deepEqual(errors, []);
  await page.close();
  console.log('Spark panel passed', width, colorScheme);
}

async function checkSparkPanel(browser) {
  await check(browser, 980, 'light');
  await check(browser, 440, 'dark');
}

module.exports = checkSparkPanel;

if (require.main === module) {
  (async () => {
    const browser = await chromium.launch();
    try { await checkSparkPanel(browser); } finally { await browser.close(); }
  })().catch(error => { console.error(error); process.exitCode = 1; });
}
