// Run with Node and Playwright Chromium. No real sessions or network reads.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { chromium } = require('playwright');
const read = file => fs.readFileSync(path.join(__dirname, '../src-tauri/src', file), 'utf8');
const assets = ['desktop_icons', 'desktop_views', 'mobile_views', 'desktop_settings_view',
  'desktop_data', 'desktop_ui', 'mobile_resume'].map(name => read(name + '.js')).join('\n');
const origin = 'https://www.omni-x.co.in';

function transport() {
  const account = { user: 'test', workspace: 'studio' };
  window.reads = [];
  return {
    context: () => account,
    async get(url, { signal } = {}) {
      window.reads.push(url);
      if (url === '/profile' && location.search === '?network' && window.reads.filter(u => u === url).length === 1) {
        throw new TypeError('Load failed');
      }
      if (url === '/workspaces' || url === '/workspaces/hierarchy') {
        const mode = location.search.slice(1);
        const attempt = window.reads.filter(read => read === url).length;
        // Model a network response after the UI has joined the prefetch.
        if (mode && location.pathname === '/dashboard') await new Promise(resolve => setTimeout(resolve, 60));
        if (mode === 'stalled' && attempt === 1) {
          return new Promise((_, reject) => signal.addEventListener('abort', () => reject(signal.reason)));
        }
        if (mode === 'network' && attempt === 1) throw new TypeError('Load failed');
        if (mode === 'server' && attempt === 1) throw Object.assign(Error(), { status: 503 });
        if (mode === 'denied') throw Object.assign(Error(), { status: 403 });
        if (mode === 'expired') throw Object.assign(Error(), { status: 401 });
        if (mode === 'limited') throw Object.assign(Error(), { status: 429 });
        if (mode === 'offline' && !navigator.onLine) {
          window.failedOffline = true;
          throw new TypeError('Offline');
        }
        if (['persistent', 'foreground'].includes(mode) && attempt <= 2) throw new TypeError('Load failed');
        return new Promise(resolve => {
          window.openWorkspace = (id = 'studio') => resolve([{ id, name: 'Studio' }]);
        });
      }
      if (url === '/workspaces/studio/channels') {
        return new Promise(resolve => {
          window.openChannels = archived => resolve([{ id: 'dev', name: 'dev', is_archived: archived }]);
        });
      }
      if (url.endsWith('/channels/dev/messages')) return [{ id: 'message', author_name: 'Alex', content: 'Channel message' }];
      if (url === '/workspaces/studio/tasks') {
        return new Promise((resolve, reject) => {
          window.failTasks = () => reject(Error('Offline'));
          window.showTasks = () => resolve([{ id: 'one', title: 'Review the launch', status: 'planned' }]);
        });
      }
      return [];
    },
  };
}

async function check(browser, platform, width, reduced) {
  const phone = platform !== 'macos';
  const page = await browser.newPage({ viewport: { width, height: 740 },
    reducedMotion: reduced ? 'reduce' : 'no-preference' });
  page.setDefaultTimeout(5000);
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));
  const css = read('desktop_ui.css') + (phone ? read('mobile_ui.css') : '');
  const html = `<!doctype html><meta charset="utf-8"><body><script>${assets}
    localStorage.setItem('omnix.desktop.theme', '${reduced ? 'dark' : 'light'}');
    installOmnixDesktop(${JSON.stringify(css)}, icons, ${phone ? 'mobileViews' : 'desktopViews'},
      desktopSettingsView, desktopData, ${transport}, () => {}, '', '${platform}', '', mobileResume);
    </script>`;
  await page.route('**/*', route => route.request().isNavigationRequest()
    ? route.fulfill({ contentType: 'text/html', body: html }) : route.abort());
  const skeleton = page.locator('.viewport > .skeleton');
  const tasks = page.getByText('Review the launch', { exact: true });
  try {
    if (phone || width === 1280) {
      const count = () => page.evaluate(() => window.reads.filter(url => url === '/workspaces' || url === '/workspaces/hierarchy').length);
      const error = page.getByText('Couldn’t open your workspace', { exact: true });
      const failures = ['network', 'server', 'stalled', 'persistent', 'denied', 'expired', 'limited', 'offline'];
      if (phone) failures.push('foreground');
      for (const failure of failures) {
        if (failure === 'offline') await page.context().setOffline(true);
        await page.goto(origin + '/dashboard?' + failure);
        if (['denied', 'expired', 'limited'].includes(failure)) {
          await error.waitFor();
          if (failure === 'denied') await page.getByText(/You do not have permission/).waitFor();
          if (failure === 'expired') await page.getByText(/Your session expired/).waitFor();
          await page.evaluate(() => {
            document.dispatchEvent(new Event('visibilitychange'));
            window.dispatchEvent(new Event('online'));
          });
          assert.equal(await count(), 1);
          assert.ok(await error.isVisible());
          console.log(platform, 'startup preserved error', failure);
          continue;
        }
        if (failure === 'offline') {
          await page.getByText('Can’t reach your workspace', { exact: true }).waitFor();
          await page.waitForFunction(() => window.failedOffline);
          await page.context().setOffline(false);
        } else if (failure === 'persistent' || failure === 'foreground') {
          await error.waitFor();
          assert.equal(await count(), 2);
          if (failure === 'foreground') await page.evaluate(() => document.dispatchEvent(new Event('visibilitychange')));
          else await page.getByRole('button', { name: 'Try again' }).click();
        } else {
          await skeleton.waitFor();
        }
        await page.waitForFunction(() => !!window.openWorkspace, null, { timeout: 12000 });
        await skeleton.waitFor();
        assert.equal(await error.count(), 0);
        assert.equal(await count(), ['persistent', 'foreground'].includes(failure) ? 3 : 2);
        if (phone) assert.equal(await page.evaluate(() => window.reads.includes('/workspaces/hierarchy')), false);
        await page.evaluate(() => window.openWorkspace());
        await page.locator('#draft').waitFor();
        if (failure === 'network') {
          assert.equal(await page.evaluate(() => window.reads.filter(url => url === '/profile').length), 2);
        }
        if (phone && failure === 'network') {
          // A saved workspace stays usable while its membership is rechecked.
          await page.reload();
          await page.locator('#draft').waitFor();
          await page.waitForFunction(() => !!window.openWorkspace);
          assert.equal(await count(), 2);
          assert.equal(await error.count(), 0);
          await page.evaluate(() => window.openWorkspace());
        }
        await page.evaluate(() => localStorage.clear());
        console.log(platform, 'startup passed', failure);
      }
    }
    for (const route of ['/dashboard', '/chat?conversation=one', '/conversations', '/analytics', '/tasks?id=one', '/tasks']) {
      if (page.url().startsWith(origin)) await page.evaluate(() => localStorage.clear());
      await page.goto(origin + route);
      await skeleton.waitFor();
      assert.match(await skeleton.getAttribute('aria-label'), /^Loading /);
      assert.equal(await skeleton.locator('button, input, textarea, [tabindex]').count(), 0);
      assert.equal(await skeleton.evaluate(el => el.scrollWidth <= el.clientWidth), true, route);
      assert.equal(await skeleton.evaluate(el => getComputedStyle(el).animationName === 'none'), reduced);
      if (route === '/tasks') assert.equal(await skeleton.locator('th').count(), phone ? 0 : 5);
      if (route === '/dashboard') {
        await skeleton.locator('.sk-composer').waitFor();
        await page.evaluate(() => window.openWorkspace());
        await page.locator('#draft').waitFor();
        if (!phone) {
          await page.waitForFunction(() => !!window.showTasks);
          assert.equal(await page.locator('.two .skeleton').count(), 2);
          assert.equal(await page.getByText('No recent work yet.').count(), 0);
          await page.evaluate(() => window.showTasks());
          await tasks.waitFor();
        }
        assert.equal(await page.locator('.skeleton').count(), 0);
      }
    }
    await page.evaluate(() => window.openWorkspace());
    await page.waitForFunction(() => !!window.failTasks);
    await skeleton.waitFor();
    await page.evaluate(() => window.failTasks());
    const retry = page.getByRole('button', { name: 'Try again' });
    await retry.waitFor();
    assert.equal(await skeleton.count(), 0);
    await retry.click();
    await skeleton.waitFor();
    await page.evaluate(() => window.showTasks());
    await tasks.waitFor();
    assert.equal(await skeleton.count(), 0);
    if (phone) {
      await page.reload();
      await tasks.waitFor();
      assert.equal(await skeleton.count(), 0, 'saved tasks remain visible during revalidation');
    }
    // A saved selection can overlap the page read with workspace discovery.
    // Do not display the prefetched records when discovery selects another workspace.
    await page.evaluate(() => {
      localStorage.clear();
      localStorage.setItem('omnix.activeWorkspaceId.test', 'studio');
    });
    await page.goto(origin + '/tasks');
    await page.waitForFunction(() => !!window.showTasks);
    await page.evaluate(() => window.showTasks());
    await skeleton.waitFor();
    assert.equal(await tasks.count(), 0);
    await page.evaluate(() => window.openWorkspace('other'));
    await page.waitForFunction(() => window.reads.includes('/workspaces/other/tasks'));
    await skeleton.waitFor({state: 'detached'});
    assert.equal(await tasks.count(), 0);

    for (const archived of [true, false]) {
      await page.evaluate(() => localStorage.clear());
      await page.goto(origin + '/conversations?id=dev');
      await page.evaluate(() => window.openWorkspace());
      await page.waitForFunction(() => window.openChannels && window.reads.includes('/workspaces/studio/channels/dev/messages'));
      await skeleton.waitFor();
      await page.evaluate(value => window.openChannels(value), archived);
      await skeleton.waitFor({state: 'detached'});
      assert.equal(await page.getByText('Channel message', {exact: true}).count(), archived ? 0 : 1);
      assert.equal(await page.evaluate(() => window.reads.filter(url => url.endsWith('/messages')).length), 1);
    }
    assert.deepEqual(errors, []);
    console.log(platform, width, 'passed');
  } finally { await page.close(); }
}

(async () => {
  const browser = await chromium.launch();
  try {
    await check(browser, 'macos', 1280, false);
    await check(browser, 'macos', 360, true);
    await check(browser, 'android', 320, true);
    await check(browser, 'ios', 390, false);
  } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
