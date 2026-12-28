// Synthetic API only. Exercise the shared desktop renderer on both browser engines.
const { chromium, webkit } = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const source = name => fs.readFileSync(path.join(__dirname, '..', 'src-tauri', 'src', name), 'utf8');
const assets = ['desktop_icons','desktop_views','desktop_settings_view','desktop_data','desktop_ui']
  .map(name => source(name + '.js')).join('\n');
const origin = 'https://www.omni-x.co.in';

function transport() {
  const mode = new URLSearchParams(location.search).get('mode');
  const workspace = { id:'studio', name:'Studio', parent_workspace_id:mode === 'child' ? 'parent' : null };
  window.reads = [];
  window.writes = [];
  window.denied = false;
  return {
    context: () => ({user:'alex', workspace:'studio'}),
    async get(url) {
      window.reads.push(url);
      if (url === '/workspaces/hierarchy') return [workspace];
      if (url === '/profile') return {user_id:'alex'};
      if (url.startsWith('/integrations/github/connection')) {
        if (window.denied) throw Object.assign(new Error(), {status:403});
        if (mode === 'slow') await new Promise(resolve => { window.allowConnection = resolve; });
        return {workspace_id: workspace.parent_workspace_id || 'studio', inherited:mode === 'child',
          repository_full_name:'studio/demo', can_sync:mode !== 'child',
          pull_requests:[{number:52, title:'Release', state:'merged', author_login:'pat'}]};
      }
      if (url.startsWith('/integrations/github/issues')) {
        if (mode === 'failure') throw Object.assign(new Error(), {status:503});
        if (mode === 'slow') await new Promise(resolve => { window.allowIssues = resolve; });
        const issues = Array.from({length:21}, (_, i) => ({
          id:'issue-' + i, workspace_id:'studio', repository_full_name:'studio/demo', issue_number:i + 1,
          title:'Report ' + (i+1), body:'<b>Preview</b>', labels:[{name:'triage'}],
          state:i === 20 ? 'closed' : 'open', author_login:i === 20 ? 'Sam' : 'Pat',
        }));
        return [...issues, {...issues[0], workspace_id:'other'}, {...issues[0], repository_full_name:'other/demo'}];
      }
      if (url.endsWith('/tasks')) return [{id:'a',title:'Launch',workspace_id:'studio'}, {id:'b',title:'Private',workspace_id:'other'}];
      return [];
    },
    async request(url, {body,method}) { window.writes.push({url,body,method}); },
  };
}

async function check(engine, platform) {
  const browser = await engine.launch();
  try {
    const page = await browser.newPage({viewport:{width:1160,height:780}});
    const errors = [];
    page.on('pageerror', error => errors.push(error.message));
    page.setDefaultTimeout(6000);
    const html = `<!doctype html><meta charset="utf-8"><body><script>${assets}
      installOmnixDesktop(${JSON.stringify(source('desktop_ui.css'))}, icons, desktopViews,
        desktopSettingsView, desktopData, ${transport.toString()}, () => {}, '', '${platform}', '', null, '0.2.1')</script>`;
    await page.route('**/*', route => route.request().isNavigationRequest()
      ? route.fulfill({contentType:'text/html', body:html}) : route.abort());
    const button = name => page.getByRole('button',{name,exact:true});
    const reads = prefix => page.evaluate(prefix => window.reads.filter(url => url.startsWith(prefix)).length, prefix);
    const search = page.locator('#github-query');
    await page.goto(origin + '/github');
    await button('Next').click();
    await page.getByText('21 results · Page 2 of 2').waitFor();
    assert.equal(await page.locator('tbody tr').count(),1);
    await page.getByText('<b>Preview</b>',{exact:true}).waitFor();
    await page.getByText('triage',{exact:true}).waitFor();
    await page.setViewportSize({width:360,height:740});
    assert.equal(await page.locator('#github-results .table-wrap').evaluate(el => el.scrollWidth <= el.clientWidth),true);
    await page.setViewportSize({width:1160,height:780});
    await search.fill('@sam');
    await button('#21 Report 21').waitFor();
    await button('Filter').click();
    await button('Open').click();
    await button('Clear filters').click();
    assert.equal(await page.locator('tbody tr').count(),20);
    assert.equal(await reads('/workspaces/studio/tasks'),0);
    await button('Link record to issue #1').click();
    await button('Continue').click();
    const select = page.locator('select[name="record"]');
    await select.selectOption('a');
    assert.equal(await select.locator('option').count(),2);
    await button('Link record').click();
    await page.locator('[data-action="nav:/tasks?id=a"]').waitFor();
    assert.deepEqual(await page.evaluate(() => window.writes),[{
      url:'/integrations/github/issues/issue-0/links?workspace_id=studio',method:'POST',body:{linked_type:'task',linked_id:'a'},
    }]);
    await button('Pull requests').click();
    assert.equal(new URL(page.url()).pathname,'/github/pulls');
    await button('#52 Release').waitFor();
    await button('Issues').click();
    assert.equal(new URL(page.url()).pathname,'/github/issues');
    assert.equal(await reads('/integrations/github/'),2);
    await page.goBack();
    await button('#52 Release').waitFor();
    await page.evaluate(() => { window.denied = true; });
    await page.goBack();
    await button('Try again').waitFor();
    assert.equal(await page.locator('tbody tr').count(),0);

    await page.goto(origin + '/github/pulls');
    await button('#52 Release').waitFor();
    assert.equal(await reads('/integrations/github/issues'),0);
    await button('Issues').click();
    await button('#1 Report 1').waitFor();
    assert.equal(await reads('/integrations/github/issues'),1);

    await page.goto(origin + '/github/issues?mode=child');
    await button('#52 Release').waitFor();
    assert.equal(await reads('/integrations/github/issues'),0);
    assert.equal(await button('Issues').count(),0);
    assert.equal(await button('Sync repository').count(),0);

    await page.goto(origin + '/github?mode=slow');
    await page.waitForFunction(() => window.allowConnection && window.allowIssues);
    assert.equal(await page.locator('tbody [data-action^="external:"]').count(),0);
    await page.evaluate(() => window.allowConnection());
    await button('Pull requests').click();
    await button('#52 Release').waitFor();
    await page.evaluate(() => window.allowIssues());
    await button('Issues').click();
    await button('#1 Report 1').waitFor();

    await page.goto(origin + '/github?mode=slow');
    await page.waitForFunction(() => window.allowConnection && window.allowIssues);
    await page.evaluate(() => window.allowConnection());
    await button('Pull requests').waitFor();
    await page.locator('[data-action="nav:/tasks"]').first().click();
    await page.getByText('Launch',{exact:true}).waitFor();
    await page.evaluate(async () => {
      window.allowIssues();
      await new Promise(resolve => requestAnimationFrame(resolve));
    });
    assert.equal(await button('#1 Report 1').count(),0);
    assert.equal(new URL(page.url()).pathname,'/tasks');

    await page.goto(origin + '/github?mode=failure');
    await button('Try again').waitFor();
    await button('Pull requests').click();
    await button('#52 Release').waitFor();
    const analytics = page.locator('[data-action="nav:/analytics"]').first();
    await analytics.hover();
    await page.waitForFunction(() => window.reads.includes('/workspaces/studio/tasks'));
    await analytics.click();
    await page.getByRole('heading',{name:'Analytics',exact:true}).waitFor();
    assert.equal(await reads('/workspaces/studio/tasks'),1);
    assert.deepEqual(errors,[]);
    console.log(platform, engine.name(), 'passed');
  } finally { await browser.close(); }
}

(async () => {
  await check(chromium, 'windows');
  await check(webkit, 'linux');
})().catch(error => {console.error(error); process.exitCode=1;});
