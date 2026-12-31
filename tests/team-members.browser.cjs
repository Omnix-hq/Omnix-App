// Run with Node and Playwright Chromium. All member data is synthetic.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const { openWorkspace } = require('./workspace-fixture.browser.cjs');

function transport() {
  const workspaces = [
    { id: 'studio', name: 'Studio', current_user_role: 'founder' },
    { id: 'design', name: 'Design', current_user_role: 'founder' },
  ];
  const members = {
    studio: [
      { id: 'studio-uuid-1', role: 'editor' },
      { id: 'studio-uuid-2', role: 'editor' },
      { id: 'studio-uuid-3', role: 'viewer', full_name: 'Grace Hopper' },
      { id: 'studio-invite-1', role: 'editor', status: 'pending' },
    ],
    design: [
      { id: 'design-uuid-1', role: 'admin' },
      { id: 'design-uuid-2', role: 'admin' },
    ],
  };
  return {
    context: () => ({ user: 'sample', workspace: 'studio' }),
    async get(url) {
      if (url === '/workspaces' || url === '/workspaces/hierarchy') return workspaces;
      const [, scope, workspace, resource] = url.split('/');
      if (scope === 'workspaces' && resource === 'members') return members[workspace] || [];
      return [];
    },
  };
}

async function check(browser) {
  const page = await browser.newPage({ viewport: { width: 1280, height: 740 } });
  page.setDefaultTimeout(5000);
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));
  const cell = name => page.getByRole('cell', { name, exact: true });
  try {
    await openWorkspace(page, { platform: 'macos', transport, start: '/team' });
    await cell('Workspace member 1, Editor').waitFor();
    await cell('Workspace member 2, Editor').waitFor();
    await cell('Grace Hopper').waitFor();
    const table = page.locator('table').first();
    const tree = await table.ariaSnapshot();
    console.log('Members accessibility tree:\n' + tree);
    assert.match(tree, /Workspace member 1, Editor/);
    assert.match(tree, /Workspace member 2, Editor/);
    assert.equal(await page.locator('#omnix-desktop').count(), 1);
    const html = await page.evaluate(() => document.querySelector('#omnix-desktop').shadowRoot.innerHTML);
    for (const id of ['studio-uuid-1', 'studio-uuid-2', 'studio-invite-1']) {
      assert.equal(html.includes(id), false, 'rendered output must not expose ' + id);
      assert.equal(tree.includes(id), false, 'accessible tree must not expose ' + id);
    }

    // Invitations keep their plain label.
    await page.getByRole('button', { name: 'Invitations', exact: true }).click();
    await cell('Workspace member').waitFor();
    assert.equal(await cell('Workspace member 1, Editor').count(), 0);
    console.log('Invitations tree:\n' + await table.ariaSnapshot());

    // Numbering restarts in another workspace.
    await page.getByRole('button', { name: 'Members', exact: true }).click();
    await page.locator('.workspaceButton').click();
    await page.getByRole('button', { name: 'Switch to Design', exact: true }).click();
    await cell('Workspace member 1, Admin').waitFor();
    await cell('Workspace member 2, Admin').waitFor();

    assert.deepEqual(errors, []);
    console.log('Team members browser check passed');
  } finally { await page.close(); }
}

module.exports = check;

if (require.main === module) {
  (async () => {
    const browser = await chromium.launch(process.env.TEST_CHROMIUM ? { executablePath: process.env.TEST_CHROMIUM } : {});
    try { await check(browser); } finally { await browser.close(); }
  })().catch(error => { console.error(error); process.exitCode = 1; });
}
