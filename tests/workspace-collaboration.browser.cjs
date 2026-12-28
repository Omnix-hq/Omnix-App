// Run with Node and Playwright Chromium. All API calls use synthetic data.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const source = name => fs.readFileSync(path.join(__dirname, '..', 'src-tauri', 'src', name), 'utf8');
const svg = fs.readFileSync(path.join(__dirname, '..', 'src-tauri/icons/omnix-web.svg')).toString('base64');
const css = (source('desktop_ui.css') + '\n' + source('mobile_ui.css')).replace('__OMNIX_WEB_LOGO__', 'url(data:image/svg+xml;base64,' + svg + ')');
const assets = ['desktop_icons', 'desktop_views', 'mobile_views', 'desktop_settings_view', 'desktop_data', 'desktop_ui', 'mobile_resume'].map(name => source(name+'.js')).join('\n');
const origin = 'https://www.omni-x.co.in';
function transport() {
  const photo = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=';
  const workspace = {id:'studio',name:'Studio',current_user_role:'founder'};
  window.posts = [];
  return {
    context: () => ({user:'alex',workspace:'studio'}),
    async get(url) {
      if (url === '/profile') return {user_id:'alex',avatar_url:photo};
      if (url.startsWith('/workspaces/studio/channels/team/messages')) return [
        {id:'msg1',author_user_id:'alex',author_name:'Alex',content:'Hi'},
        {id:'msg2',author_user_id:'ben',author_name:'Ben',author_avatar_url:photo,content:'Welcome'},
        {id:'msg3',author_user_id:'sam',author_name:'Sam',author_avatar_url:'https://example.invalid/photo',content:'Thanks'},
      ];
      if (url.startsWith('/integrations/github/connection')) return window.unconfigured
        ? {connected:false,configured:false} : {workspace_id:'studio',github_login:'dev',can_sync:!window.inherited,can_disconnect:!window.inherited,
            inherited:window.inherited, repository_full_name:window.bound ? 'studio/demo' : null,
            pull_requests:window.bound && url.includes('include_pull_requests=true') ? [{
              number:9,title:'Release',state:'merged',author_login:'dev',html_url:'https://github.com/studio/demo/pull/9',
            }] : []};
      if (url.startsWith('/integrations/slack/connection')) return window.confirmed
        ? {connected:true,team:'Studio',channel:'#tasks',can_disconnect:true}
        : {connected:false,confirmation:'pending',team:'Studio',channel:'#tasks'};
      if (url.startsWith('/integrations/github/repositories')) return [{full_name:'studio/demo',private:true}];
      if (url.startsWith('/integrations/github/issues')) return [{id:'launch',workspace_id:'studio',issue_number:7,state:'open',title:'Launch',repository_full_name:'studio/demo'}];
      if (url.endsWith('/channels')) return [{id:'team',name:'Team'}];
      if (url.endsWith('/members')) return [{user_id:'ben',handle:'ben_c',full_name:'Ben Chen',avatar_url:photo},
        {user_id:'sam',handle:'sam',full_name:'Sam Martin'}];
      if (url === '/workspaces' || url === '/workspaces/hierarchy') return [workspace];
      return [];
    },
    async request(url, options) {
      window.posts.push({url,body:options.body,method:options.method});
      if (url.includes('/slack/confirm')) window.confirmed = true;
      if (url.includes('/github/sync')) { window.bound = true; return {synced:1, pull_requests:1}; }
      return {id:'created',author_name:'Alex',...options.body};
    },
  };
}

async function check(browser, platform) {
  const phone = platform !== 'macos';
  const width = phone ? 360 : 1280;
  const page = await browser.newPage({viewport:{width,height:740},hasTouch:phone});
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));
  page.setDefaultTimeout(4000);
  const html = '<!doctype html><meta charset="utf-8"><body><script>' + assets +
    '\ninstallOmnixDesktop(' + JSON.stringify(css) + ', icons, ' + (phone ? 'mobileViews' : 'desktopViews') +
    ', desktopSettingsView, desktopData,' + transport.toString() +
    ', () => {}, "", "' + platform + '", "", mobileResume, "0.2.1")</script></body>';
  await page.route('**/*', route => route.request().isNavigationRequest()
    ? route.fulfill({contentType:'text/html', body:html}) : route.abort());
  const draft = page.locator('#draft');
  const list = page.getByRole('listbox');
  const button = name => page.getByRole('button',{name,exact:true});
  const lastBody = () => page.evaluate(()=>window.posts.at(-1)?.body);
  try {
    await page.goto(origin+'/conversations?id=team');
    await page.getByText('Welcome',{exact:true}).waitFor();
    await page.waitForFunction(() => [...document.querySelector('#omnix-desktop').shadowRoot.querySelectorAll('.transcript img')].filter(img => img.naturalWidth).length === 2);
    await button('Mention a teammate').click();
    await list.waitFor();
    assert.equal(await list.getByRole('option').count(),2);
    await draft.press('ArrowDown');
    await draft.press('Enter');
    assert.equal(await draft.inputValue(),'@sam ');
    assert.equal(await lastBody(),undefined);
    await draft.fill('me@example.com');
    assert.equal(await list.count(),0);
    await draft.fill('Ask @be');
    await list.getByText('Ben Chen').click();
    assert.equal(await draft.inputValue(),'Ask @ben_c ');
    await button('Send').click();
    await page.getByText('Ask @ben_c',{exact:true}).waitFor();
    assert.deepEqual((await lastBody()).mentions,[{user_id:'ben'}]);
    await page.goto(origin+'/decisions');
    await page.locator('[data-action="create"]').first().click();
    await page.locator('input[name=title]').fill('Rollout');
    const reason = page.locator('textarea[name=decision_reason]');
    await reason.fill('Review @sam');
    await list.waitFor();
    await reason.press('Escape');
    await list.waitFor({state:'hidden'});
    await reason.fill('Review @ben');
    if (phone) await list.getByText('Ben Chen').tap();
    else await reason.press('Enter');
    assert.equal(await reason.inputValue(),'Review @ben_c ');
    await button('Create decision').click();
    await page.waitForFunction(()=>window.posts.length);
    assert.deepEqual((await lastBody()).mentions,[{user_id:'ben'}]);
    await page.goto(origin+'/chat');
    await draft.fill('Find @');
    await list.getByText('Sam Martin').click();
    assert.equal(await draft.inputValue(),'Find @sam ');
    await page.goto(origin+'/integrations');
    await page.locator('[data-action="slack-confirm"]').click();
    await button('Connect').click();
    await page.locator('[data-action="slack-manage"]').waitFor();
    assert.deepEqual(await lastBody(),{confirmation:'pending'});
    await page.evaluate(()=>window.unconfigured=true);
    await button('Refresh connections').click();
    await page.getByText('Setup required').waitFor();
    assert.equal(await page.locator('[data-action="github-connect"]').count(),0);
    await page.evaluate(()=>window.unconfigured=false);
    await button('Refresh connections').click();
    await button('Choose repository').click();
    await page.locator('select[name="repository"]').selectOption('studio/demo');
    await button('Connect repository').click();
    const pull = page.locator('[data-action="external:https://github.com/studio/demo/pull/9"]');
    if (!phone) {
      await page.getByText('#7  Launch',{exact:true}).waitFor();
      await button('Pull requests').click();
    }
    await pull.waitFor();
    assert.match(await pull.innerText(), /#9\s+Release/);
    await page.getByText('Merged',{exact:true}).waitFor();
    await button('Issues').click();
    await page.getByText('#7  Launch',{exact:true}).waitFor();
    assert.equal(await page.evaluate(()=>window.posts.at(-1).url),'/integrations/github/sync?workspace_id=studio&state=all&repository=studio%2Fdemo');
    await button('Pull requests').click();
    await pull.waitFor();
    await button('Sync repository').click();
    await page.waitForFunction(() => window.posts.filter(post=>post.url.includes('/github/sync')).length === 2);
    assert.equal(await page.locator('select[name="repository"]:visible').count(),0);
    await page.evaluate(()=>window.inherited=true);
    if (phone) await page.goBack();
    else await page.locator('[data-action="nav:/integrations"]').first().click();
    await page.locator('[data-action="nav:/github"]').click();
    await pull.waitFor();
    assert.equal(await button('Issues').count(),0);
    assert.equal(await button('Sync repository').count(),0);
    assert.deepEqual(errors,[]);
    console.log(platform,'passed');
  } finally { await page.close(); }
}

(async () => {
  const browser = await chromium.launch();
  try {
    for (const platform of ['macos','android','ios']) await check(browser, platform);
  } finally { await browser.close(); }
})().catch(error => {console.error(error); process.exitCode=1;});
