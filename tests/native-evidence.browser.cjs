// Run with Node and Playwright Chromium. Both answers are local fixtures.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const path = require('node:path');

async function checkNativeEvidence(browser) {
  const page = await browser.newPage({ offline: true, viewport: { width: 1100, height: 780 } });
  page.setDefaultTimeout(5000);
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));
  try {
    await page.setContent(`
      <main>
        <section aria-label="Answer sources">
          <div><button aria-controls="one">1</button><p id="one" hidden>First excerpt</p></div>
          <div><button aria-controls="two">2 <strong>   </strong></button><p id="two" hidden>Second excerpt</p></div>
          <div><button aria-controls="plan"><strong>Launch plan</strong></button><p id="plan" hidden>Ship in May</p></div>
        </section>
        <section aria-label="Answer sources">
          <div><button aria-controls="notes"><strong>Review notes</strong></button><p id="notes" hidden>Meet on Friday</p></div>
        </section>
      </main>`);
    await page.addScriptTag({ path: path.join(__dirname, '../src-tauri/src/native_evidence.js') });
    await page.evaluate(() => {
      const chat = document.querySelector('main');
      const element = (tag, className = '', textContent = '') =>
        Object.assign(document.createElement(tag), { className, textContent });
      const button = (label, action) => {
        const control = element('button', '', label);
        control.addEventListener('click', action);
        return control;
      };
      const sync = nativeEvidence({
        doc: document, element, button, mobile: matchMedia('(max-width: 820px)'), desktop: true,
      });
      // The hosted answer normally expands the chosen excerpt before syncing the inspector.
      const sources = chat.querySelectorAll('button[aria-controls]');
      for (const source of sources) {
        source.setAttribute('aria-expanded', 'false');
        source.addEventListener('click', () => {
          for (const entry of sources) {
            entry.setAttribute('aria-expanded', String(entry === source));
            document.getElementById(entry.getAttribute('aria-controls')).hidden = entry !== source;
          }
          sync(chat);
        });
      }
    });

    const panel = page.locator('aside.on-evidence');
    const card = panel.locator('.on-evidence-card');
    const list = panel.locator('.on-evidence-list');
    async function checkSource(title, excerpt) {
      assert.ok(await card.isVisible());
      assert.equal(await card.locator('h3').textContent(), title);
      assert.equal(await card.locator('p').textContent(), excerpt);
      await panel.getByRole('button', { name: 'All sources' }).click();
      assert.ok(await list.isVisible());
      assert.equal(await list.locator('button[aria-current="true"]').textContent(), title);
    }

    await page.locator('button[aria-controls="one"]').click();
    await checkSource('Source', 'First excerpt');
    await page.locator('button[aria-controls="two"]').click();
    await checkSource('Source', 'Second excerpt');
    await list.getByRole('button', { name: 'Launch plan' }).click();
    await checkSource('Launch plan', 'Ship in May');
    await page.locator('button[aria-controls="notes"]').click();
    await checkSource('Review notes', 'Meet on Friday');
    assert.deepEqual(await list.locator('button').allTextContents(), ['Review notes']);
    assert.doesNotMatch(await panel.textContent(), /First excerpt|Second excerpt|Launch plan|Ship in May/);
    assert.deepEqual(errors, []);
    console.log('Desktop evidence passed');
  } finally {
    await page.close();
  }
}

module.exports = checkNativeEvidence;

if (require.main === module) {
  (async () => {
    const browser = await chromium.launch();
    try { await checkNativeEvidence(browser); } finally { await browser.close(); }
  })().catch(error => { console.error(error); process.exitCode = 1; });
}
