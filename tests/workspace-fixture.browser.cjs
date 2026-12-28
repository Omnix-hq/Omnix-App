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

if (require.main === module) {
  (async () => {
    const browser = await chromium.launch();
    try { await check(browser); } finally { await browser.close(); }
  })().catch(error => { console.error(error); process.exitCode = 1; });
}
