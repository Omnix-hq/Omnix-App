// Run with Node and Playwright Chromium. All API calls use synthetic data.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const checkSearchPreviews = require('./search-preview.browser.cjs');
const source = name => fs.readFileSync(path.join(__dirname, '..', 'src-tauri', 'src', name), 'utf8');
const svg = fs.readFileSync(path.join(__dirname, '..', 'src-tauri/icons/omnix-web.svg')).toString('base64');
const css = (source('desktop_ui.css') + '\n' + source('mobile_ui.css')).replace('__OMNIX_WEB_LOGO__', 'url(data:image/svg+xml;base64,' + svg + ')');
const assets = ['desktop_icons', 'desktop_views', 'mobile_views', 'desktop_settings_view', 'desktop_data', 'desktop_ui', 'mobile_resume'].map(name => source(name+'.js')).join('\n');
const origin = 'https://www.omni-x.co.in';

function transport() {
  const account = { user:'alex', workspace:'work', profile:{display_name:'Alex'} };
  window.calls = [];
  const now = Date.now();
  const ago = days => { const d = new Date(now); d.setDate(d.getDate()-days); return d.toISOString(); };
  const decisions = [
    {id:'d1', status:'proposed', creator_name:'Maya Rao', created_at:ago(0), title:'Move the beta to Tuesday', description:'Give QA one more day to test offline mode.', decision_reason:'Testing on older phones',source_channel_id:'team'},
    {id:'d2', status:'accepted', creator_name:'Ben Chen', created_at:ago(1), title:'Use passkeys for sign-in', description:'Keep email codes as a fallback on older devices.', linked_tasks:[{id:'t1',title:'Test passkeys'}]},
    {id:'d3', status:'superseded', creator_name:'Sam Patel', created_at:ago(8), title:'Keep a single release branch', description:'Ship mobile and desktop together.'},
  ];
  return {
    context: () => account,
    async get(url) {
      window.calls.push(url);
      if (url === '/profile') return new Promise(resolve => {
        window.resolvePhoto = () => resolve({user_id:'alex',display_name:'Alex',avatar_url:'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII='});
      });
      if (url === '/workspaces/work/channels') return [
        {id:'news',name:'announcements',channel_type:'announcement',last_message_preview:'The beta is ready to try',last_message_at:ago(0)},
        {id:'team',name:'design',purpose:'Product design and feedback',last_message_preview:'The new layout works on mobile.',last_message_at:ago(0)},
        {id:'dev',name:'engineering',last_message_preview:'Release branch updated',last_message_at:ago(1),unread_count:0},
        {id:'qa',name:'testing',purpose:'Bug reports and QA'},
      ];
      if (url.startsWith('/workspaces/work/channels/team/messages')) {
        const first = {id:'m1',author_user_id:'maya',author_name:'Maya Rao',content:'How does the new inbox look on smaller screens?',created_at:ago(1),thread_reply_count:1};
        if (url.includes('thread_root_id=m1')) return [first,{id:'m3',author_user_id:'ben',author_name:'Ben Chen',content:'Just tested it on Android.',created_at:ago(0)}];
        return [first,{id:'m2',author_user_id:'ben',author_name:'Ben Chen',content:'The new layout works on mobile.',created_at:ago(0)}];
      }
      if (url === '/workspaces' && sessionStorage.getItem('slow')) {
        return new Promise((_,reject) => {
          window.denyWorkspace = () => reject(Object.assign(new Error('Access denied'),{status:403}));
        });
      }
      if (url === '/workspaces/hierarchy') return [{id:'work',name:'Studio',current_user_role:'founder',
          subspaces:[{id:'sub',name:'Design',subspaces:[{id:'nested',name:'Prototypes'}]}]}, {id:'other',name:'Research'}];
      if (url === '/workspaces') {
        if (sessionStorage.getItem('useHierarchy')) throw Object.assign(new Error('Unavailable'),{status:404});
        const spaces = [{id:'work',name:'Studio',current_user_role:'founder'}, {id:'other',name:'Research'},
          {id:'sub',name:'Design',parent_workspace_id:'work'}, {id:'nested',name:'Prototypes',parent_workspace_id:'sub'}];
        if (sessionStorage.getItem('waitForSpaces')) return new Promise(resolve => { window.showSpaces = () => resolve(spaces); });
        return spaces;
      }
      if (url === '/workspaces/work/initiatives') return [{id:'release',title:'App launch',status:'active',
        target_date:ago(0).slice(0,8)+'15',momentum:{task_count:8,complete_task_count:3}}];
      if (url === '/workspaces/work/members') return [{user_id:'alex',role:'founder',full_name:'Alex'},
        {user_id:'ben',role:'member',full_name:'Ben Chen',operational_label:'Junior'}];
      if (url.startsWith('/integrations/')) return null;
      if (url === '/workspaces/work/decisions') return decisions;
      if (url === '/workspaces/work/tasks') {
        if (window.failTasks) throw Error('Offline');
        return [1,3,4,10,20,21,22,24,29,30,70].map((day,i)=>({id:'t'+i, title:'Test '+i,owner_user_id:i===0?'alex':i===1?'ben':null,status:'complete',completed_at:ago(day)}));
      }
      if (url === '/conversations') return [
        ...[0,1,2,2,5,7,8,12,13,15,21,22,26,29,30,60,91].map((day,i)=>({id:'chat'+i,workspace_id:'work',title:'Chat '+i,created_at:ago(day),is_archived:true})),
        {id:'past', workspace_id:'work', title:'Design review notes'},
        {id:'hidden', workspace_id:'other', title:'Other workspace'},
      ];
      if (url === '/conversations/new') return {id:'new', title:'New question'};
      if (url === '/conversations/new/messages') return [{role:'user',content:'New question'}];
      if (url === '/conversations/past') return {id:'past',title:'Design review notes'};
      if (url === '/conversations/past/messages') return [{role:'user',content:'Where did we land?'},{role:'assistant',content:'The team picked the second design.'}];
      return [];
    },
    async request(url, options) {
      window.sent = options.body;
      if (url === '/workspaces/work/channels/team/messages') return {id:'sent',author_user_id:'alex',author_name:'Alex',created_at:ago(0),...options.body};
      if (url === '/workspaces/work/decisions/d1/status' && options.method === 'PATCH') {
        decisions[0].status = options.body.status;
        return decisions[0];
      }
      if (url === '/workspaces/work/decisions' && options.method === 'POST') {
        const record = {...options.body,id:'new-decision',created_at:ago(0)};
        decisions.unshift(record);
        return record;
      }
      if (url === '/connectors' || url === '/workspaces/work/members/ben') return options.body;
      if (url.startsWith('/integrations/github/connect?')) throw Object.assign(Error(),{status:403});
      if (url.startsWith('/integrations/slack/connect?')) throw Object.assign(Error(),{status:503});
      if (url !== '/chat/stream') throw Error(url);
      return new Response(new ReadableStream({
        start(controller) {
          const send = event => controller.enqueue(new TextEncoder().encode('data: '+JSON.stringify(event)+'\n'));
          options.signal.addEventListener('abort', () => controller.error(options.signal.reason), {once:true});
          window.beginStream = () => {
            send({type:'init',conversation_id:'new'});
            send({type:'token',text:'Here is'});
          };
          if (!window.deferInit) window.beginStream();
          window.nextToken = () => send({type:'token',text:' your update'});
          window.finishStream = () => { send({type:'done',content:'Here is your update.'}); controller.close(); };
        }
      }));
    },
  };
}

function workspaceHtml(theme) {
  return '<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><body><script>' + assets +
    '\nlocalStorage.setItem("omnix.desktop.theme","'+theme+'");installOmnixDesktop(' + JSON.stringify(css) + ', icons, mobileViews, desktopSettingsView, desktopData,' + transport.toString() +
    ', () => {}, "", "android", "/.well-known/omnix-control", mobileResume, "0.1.7")</script></body>';
}

async function checkInterruptedDraft(browser, action) {
  const page = await browser.newPage({viewport:{width:390,height:820},isMobile:true,hasTouch:true});
  page.setDefaultTimeout(5000);
  const errors = [];
  page.on('pageerror', error=>errors.push(error.message));
  const draft = page.locator('#draft');
  const button = name => page.getByRole('button',{name,exact:true});
  const chat = origin + '/chat';
  const thread = chat + '?conversation=new';
  try {
    await page.clock.install();
    const html = workspaceHtml('light');
    await page.route('**/*', route => [chat,thread].includes(route.request().url())
      ? route.fulfill({contentType:'text/html',body:html}) : route.abort());
    await page.goto(chat);
    await page.evaluate(() => { window.deferInit = true; });
    await draft.fill('New question');
    await button('Send').click();
    await button('Stop').waitFor();
    await draft.fill('Follow-up before init');
    await page.evaluate(() => window.beginStream());
    await page.waitForURL(thread);
    await page.getByText('Here is',{exact:true}).waitFor();
    if (action === 'stop') await button('Stop').click();
    else await page.clock.fastForward(45_001);
    await button('Send').waitFor();
    assert.equal(await button('Retry').count(), action === 'stop' ? 0 : 1);

    // Recreate the renderer so only the real mobile resume store can restore the draft.
    await page.reload();
    await page.locator('.bubble').filter({hasText:'New question'}).waitFor();
    assert.equal(await draft.inputValue(), 'Follow-up before init');
    await page.goto(chat);
    assert.equal(await draft.inputValue(), '');
    assert.deepEqual(errors,[]);
    console.log('Mobile draft after', action, 'passed');
  } finally { await page.close(); }
}

async function check(browser, width, theme) {
  const page = await browser.newPage({viewport:{width,height:width===320?568:820},isMobile:true,hasTouch:true});
  page.setDefaultTimeout(4000);
  const errors = [];
  page.on('pageerror', error=>errors.push(error.message));
  const html = workspaceHtml(theme);
  await page.route('**/*', route=>route.request().url() === origin+'/dashboard' ? route.fulfill({contentType:'text/html',body:html}) : route.abort());
  const shot = name => process.env.OMNIX_PREVIEWS ? page.screenshot({path:path.join(process.env.OMNIX_PREVIEWS, name+'-'+width+'-'+theme+'.png')}) : Promise.resolve();
  const tap = name=>page.getByRole('button',{name,exact:true}).click();
  const draft = page.locator('#draft');
  const checkSize = async()=>assert.ok(await page.locator('.phone').evaluate(node=>node.scrollWidth <= node.clientWidth && node.scrollHeight<=node.clientHeight));
  try {
    const started = performance.now();
    await page.goto(origin+'/dashboard');
    await draft.waitFor();
    assert.deepEqual(await page.evaluate(()=>window.calls.sort()),['/profile','/workspaces']);
    await checkSize();
    if (process.env.OMNIX_PREVIEWS && width === 390) {
      await require('../.github/scripts/renderer-budget.cjs')(page, 'Mobile ' + theme, started, async () => {
        await tap('Open menu');
        await tap('Close');
        await draft.waitFor();
      });
    }
    await shot('home');
    if (width === 390 && theme === 'light') {
      // A remembered workspace can render before the hierarchy response.
      await page.evaluate(()=>sessionStorage.setItem('slow','1'));
      await page.reload();
      await draft.waitFor();
      await tap('Open menu');
      await page.getByText('Design review notes').waitFor();
      await page.evaluate(()=>{ sessionStorage.removeItem('slow'); window.denyWorkspace(); });
      await page.getByText('Couldn’t open your workspace').waitFor();
      assert.equal(await page.getByText('Design review notes').isVisible(),false);
      await page.reload();
      await draft.waitFor();
    }
    if (width === 390 && theme === 'light') {
      await page.evaluate(()=>sessionStorage.setItem('waitForSpaces','1'));
      await page.reload();
      await draft.waitFor();
      await tap('Switch workspace: Studio');
      await page.getByText('Checking workspaces…').waitFor();
      await page.evaluate(()=>{ sessionStorage.removeItem('waitForSpaces'); window.showSpaces(); });
      await tap('Subspaces in Studio');
      await tap('Subspaces in Design');
      await shot('workspace-tree');
      await tap('Prototypes');
      await tap('Switch workspace: Prototypes');
      await tap('Studio');
      await draft.waitFor();
    }
    if (width === 390 && theme === 'dark') {
      await page.evaluate(()=>sessionStorage.setItem('useHierarchy','1'));
      await page.reload();
      await draft.waitFor();
      await tap('Switch workspace: Studio');
      await tap('Subspaces in Studio');
      await tap('Subspaces in Design');
      await page.getByRole('button',{name:'Prototypes'}).waitFor();
      await tap('Close');
    }
    await tap('Open menu');
    await page.evaluate(()=>window.resolvePhoto());
    await page.locator('.phone-profile img').waitFor();
    assert.ok(await page.locator('.phone-profile img').evaluate(img=>img.complete && img.naturalWidth));
    await tap('Decisions');
    await page.locator('#decision-feed').waitFor();
    await tap('Open menu');
    if (theme === 'dark') await tap('Workspace tools');
    await tap('Discussions');
    await page.getByText('announcements',{exact:true}).waitFor();
    await shot('channels');
    await checkSize();
    await tap('Unread');
    assert.equal(await page.getByText('engineering',{exact:true}).count(),0);
    await tap('All');
    await page.getByRole('searchbox',{name:'Search channels'}).fill('design');
    assert.equal(await page.locator('.room-link').count(),1);
    await page.locator('.room-link').click();
    await page.getByText('The new layout works on mobile.').waitFor();
    await checkSize();
    await shot('discussion');
    await tap('View replies to Maya Rao');
    await page.getByText('Just tested it on Android.').waitFor();
    await draft.fill('Looks good!');
    await tap('Send');
    await page.getByText('Looks good!').waitFor();
    assert.equal(await page.evaluate(()=>window.sent.parent_message_id),'m1');
    await shot('discussion-thread');
    await tap('Back');
    await page.getByText('The new layout works on mobile.').waitFor();
    await tap('Back');
    await page.locator('.room-link').first().waitFor();
    assert.equal(await page.locator('.room-link.unread').count(),0);
    await tap('Open menu');
    await tap('New chat');
    await tap('Draft a team update');
    assert.equal(await draft.inputValue(),'Draft a team update');
    await draft.press('Enter');
    assert.match(await draft.inputValue(),/\n/);
    await tap('Open menu');
    await page.getByText('Design review notes').waitFor();
    assert.equal(await page.getByText('Other workspace').count(),0);
    await shot('menu');
    await tap('Design review notes');
    await page.getByText('The team picked the second design.').waitFor();
    await shot('thread');
    await tap('Back');
    await draft.waitFor();
    assert.match(await draft.inputValue(),/Draft a team update/);
    await tap('Auto');
    await tap('Web research');
    await tap('Send');
    await page.getByText('Here is',{exact:true}).waitFor();
    const field = await draft.elementHandle();
    await page.evaluate(()=>window.nextToken());
    await page.getByText('Here is your update',{exact:true}).waitFor();
    assert.ok(await field.evaluate(node=>node.isConnected),'stream preserved composer');
    await page.evaluate(()=>window.finishStream());
    await page.getByText('Here is your update.').waitFor();
    assert.equal(await page.evaluate(()=>window.sent.search_mode),'web');
    await tap('New chat');
    await tap('Open menu');
    await tap('Workspace tools');
    await tap('Decisions');
    await page.getByText('Move the beta to Tuesday').waitFor();
    await shot('decisions');
    await tap('Proposed');
    assert.equal(await page.getByText('Use passkeys for sign-in').count(),0);
    const search = page.getByRole('searchbox',{name:'Search decisions'});
    await search.fill('older phones');
    await page.getByText('Move the beta to Tuesday').click();
    await page.getByText('Testing on older phones').waitFor();
    await shot('decision');
    await tap('Change status, Proposed');
    await tap('Approved');
    await page.getByRole('button',{name:'Change status, Approved'}).waitFor();
    await tap('Back');
    await tap('Show all');
    await tap('New decision');
    await page.getByLabel('Title',{exact:true}).fill('New sample');
    await tap('Create decision');
    await page.getByRole('heading',{name:'New sample'}).waitFor();
    await tap('Back'); await tap('Open menu');
    await tap('Workspace tools');
    if (width === 390 && theme === 'dark') {
      await page.evaluate(()=>window.failTasks=true);
      await tap('Analytics');
      await page.getByText('Available activity').waitFor();
      assert.equal(await page.locator('.activity-key strong').last().innerText(),'—');
      await page.evaluate(()=>window.failTasks=false);
      await tap('Retry');
    } else await tap('Analytics');
    await page.getByText('Workspace activity').waitFor();
    await shot('analytics');
    await checkSize();
    await tap('7 days');
    const counts = () => page.locator('.activity-key strong').allTextContents();
    assert.deepEqual(await counts(),['5','3','3']);
    await page.locator('.activity-plot button').last().click();
    assert.deepEqual(await counts(),['1','2','0']);
    await tap('Show total');
    await tap('90 days');
    await tap('Pie');
    await shot('pie');
    assert.deepEqual(await counts(),['16','4','11']);
    await tap('Numbers');
    assert.deepEqual(await page.locator('.delta').allTextContents(),['+15','+4','+11']);
    await shot('numbers');
    await tap('Open menu');
    await tap('Workspace tools');
    await tap('Tasks');
    await tap('Mine');
    await page.getByText('Test 0',{exact:true}).waitFor();
    await tap('Others');
    assert.equal(await page.getByText('Test 0',{exact:true}).count(),0);
    await page.getByText('Test 1',{exact:true}).waitFor();
    await shot('tasks');
    const tool = async name => { await tap('New chat'); await tap('Open menu'); await tap('Workspace tools'); await tap(name); };
    await tool('Initiatives');
    await tap('Progress');
    await page.getByText(/3 of 8 tasks complete/).waitFor();
    await shot('progress');
    await tap('Calendar');
    await page.locator('.month-grid button').click();
    await page.getByText('App launch').waitFor();
    await shot('calendar');
    await tap('Next month');
    await page.getByText('No target dates this month.').waitFor();
    await tool('Team');
    await page.getByText('Junior').waitFor();
    await shot('team');
    await page.getByText('Ben Chen',{exact:true}).click();
    await page.locator('select[name=role]').selectOption('team_lead');
    await page.getByLabel('Level or job title').fill('Senior');
    await tap('Save changes');
    await page.getByRole('dialog').waitFor({state:'hidden'});
    assert.deepEqual(await page.evaluate(()=>window.sent),{role:'team_lead',operational_label:'Senior'});
    await tool('Sources');
    await tap('Create');
    await shot('sources');
    await tap('Database');
    await page.getByLabel('Host',{exact:true}).fill('db.example.com');
    await page.locator('input[name=database]').fill('docs');
    await tap('Add source');
    await page.getByRole('dialog').waitFor({state:'hidden'});
    assert.equal(await page.evaluate(()=>window.sent.connector_type),'external_database');
    await tool('Integrations');
    await shot('integrations');
    await page.getByText('GitHub',{exact:true}).click();
    await page.getByText('Ask a workspace manager to connect GitHub.').waitFor();
    await page.getByText('Slack',{exact:true}).click();
    await page.getByText('Slack is not configured on this server.').waitFor();
    await checkSize();
    await tap('New chat');
    await tap('Switch workspace: Studio');
    await tap('Research');
    await page.getByRole('button',{name:'Switch workspace: Research'}).waitFor();
    assert.equal(await draft.inputValue(),'');
    await tap('Open menu');
    await tap('Workspace tools');
    await tap('Analytics');
    await page.getByText('No activity recorded for this period.').waitFor();
    assert.deepEqual(await counts(),['0','0','0']);
    await tap('Open menu');
    await tap('New chat');
    const control = page.waitForRequest(origin+'/.well-known/omnix-control');
    await tap('Omux');
    await control;
    assert.deepEqual(errors,[]);
    console.log(width,theme,'passed');
  } catch(error) { console.error(errors); await shot('fail'); throw error; }
  finally { await page.close(); }
}
async function checkLogin(browser) {
  const page = await browser.newPage({viewport:{width:360,height:720}});
  page.setDefaultTimeout(4000);
  try {
    await page.route('**/*', route=>route.fulfill({contentType:'text/html', body:
      '<!doctype html><body><form><input type="email"></form><script>window.omnixOpenShortcut = action=>window.opened=action;</script></body>'}));
    await page.goto(origin+'/login');
    await page.addScriptTag({content:'('+source('desktop_auth_ui.js')+')('+JSON.stringify(source('mobile_auth_ui.css'))+', "android")'});
    const omux = page.getByRole('button',{name:/Open Omux/});
    await omux.click();
    assert.equal(await page.evaluate(()=>window.opened),'control');
    await page.locator('form').evaluate(form=>form.replaceChildren());
    await omux.waitFor({state:'detached'});
    console.log('login shortcut passed');

    // Login can navigate in the same document. A second injection must not leave
    // the app on the hosted web layout or create a second mobile shell.
    const install = 'installOmnixDesktop(' + JSON.stringify(css) +
      ', icons, mobileViews, desktopSettingsView, desktopData,' + transport.toString() +
      ', () => {}, "", "android", "/.well-known/omnix-control", mobileResume, "0.2.0");';
    await page.addScriptTag({content:assets+'\n'+install});
    await page.evaluate(()=>history.replaceState({}, '', '/chat'));
    await page.addScriptTag({content:install});
    await page.locator('#omnix-desktop .phone .control-link').waitFor();
    assert.equal(await page.locator('#omnix-desktop').count(),1);
    assert.equal(await page.locator('.control-link').innerText(),'Omux');
    console.log('same-document sign-in and Omux shortcut passed');
  } finally { await page.close(); }
}

(async()=>{
  const browser = await chromium.launch();
  try {
    await checkSearchPreviews(browser);
    await checkLogin(browser);
    await checkInterruptedDraft(browser, 'stop');
    await checkInterruptedDraft(browser, 'timeout');
    for(const width of [390,320,430]) for(const theme of ['light','dark']) await check(browser,width,theme);
  } finally { await browser.close(); }
})().catch(e=>{console.error(e);process.exitCode=1;});
