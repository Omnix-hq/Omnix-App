"""Check source inspector keyboard focus in Chromium with synthetic chat data.

With Python Playwright installed, run:
    python -m playwright install chromium
    python tests/source-inspector-focus.browser.py
Set TEST_CHROMIUM to use a local Chromium binary.
"""
import json
import os
from pathlib import Path

from playwright.sync_api import expect, sync_playwright


SOURCE = Path(__file__).resolve().parents[1] / "src-tauri" / "src"
URL = "https://www.omni-x.co.in/chat?conversation=fixture-thread"
FIXTURE = r"""
const workspace = { id: 'fixture-ws', name: 'Sample workspace' };
const profile = { display_name: 'Test user' };
const thread = { id: 'fixture-thread', title: 'Sample conversation' };
const policy = { label: 'S1', title: 'Policy', url: 'https://example.org/policy' };
const guide = { label: 'S2', title: 'Guide', url: 'https://example.org/guide' };
const encoder = new TextEncoder();
let stream;
window.fixture = {
  send(...events) {
    for (const event of events) stream.enqueue(encoder.encode('data: ' + JSON.stringify(event) + '\n\n'));
  },
  reorder() { this.send({ type: 'sources', sources: [guide, policy] }); },
  removeCitation(allSources) {
    this.completed = true;
    this.send({ type: 'done', content: allSources ? 'No source is available.' : 'See the guide [S2].',
                sources: allSources ? [] : [guide] });
    stream.close();
  },
};
function createSyntheticTransport() {
  return {
    context: () => ({ user: 'fixture-user', workspace: workspace.id, profile }),
    async get(url) {
      if (url === '/profile') return profile;
      if (url === '/workspaces/hierarchy') return [workspace];
      if (url === '/conversations/fixture-thread') return thread;
      if (url === '/conversations' && window.fixture.completed) {
        return new Promise(resolve => { window.fixture.finishSidebar = () => resolve([]); });
      }
      if (url.endsWith('/mentions/unread-count')) return { unread_count: 0 };
      return [];
    },
    async request(url) {
      if (url !== '/chat/stream') throw new Error('Unexpected request: ' + url);
      return new Response(new ReadableStream({
        start(controller) {
          stream = controller;
          window.fixture.send(
            { type: 'sources', sources: [policy, guide] },
            { type: 'token', text: 'See [S1]. See the policy again [S1]. See also [S2].' },
          );
        },
      }));
    },
  };
}
"""


def html(platform):
    mobile = platform in ("android", "ios")
    files = ("desktop_icons.js", "desktop_views.js", "desktop_settings_view.js",
             "desktop_data.js", "desktop_ui.js")
    styles = ("desktop_ui.css",)
    views, resume = "desktopViews", "undefined"
    if mobile:
        files += ("mobile_views.js", "mobile_resume.js")
        styles += ("mobile_ui.css",)
        views, resume = "mobileViews", "mobileResume"
    scripts = "\n".join((SOURCE / name).read_text() for name in files)
    css = json.dumps("\n".join((SOURCE / name).read_text() for name in styles))
    return ('<!doctype html><html lang="en"><meta charset="utf-8">'
            '<meta name="viewport" content="width=device-width, initial-scale=1"><body><script>'
            f'{scripts}\n{FIXTURE}\ninstallOmnixDesktop({css}, icons, {views},'
            f' desktopSettingsView, desktopData, createSyntheticTransport, () => {{}},'
            f' "", {json.dumps(platform)}, "", {resume}, "1.0.0");</script></body></html>')


def run(browser, platform, viewport):
    mobile = platform in ("android", "ios")
    page = browser.new_page(viewport=viewport, is_mobile=mobile, has_touch=mobile)
    errors = []
    page.on("pageerror", lambda error: errors.append(str(error)))
    page.route("**/*", lambda route: route.fulfill(body=html(platform), content_type="text/html")
               if route.request.url == URL else route.abort())
    try:
        page.goto(URL)
        assert page.evaluate("innerWidth") == viewport["width"]
        expect(page.get_by_role("heading", name="Sample conversation")).to_be_visible()
        page.get_by_role("textbox").fill("Where is the policy?")
        page.get_by_role("button", name="Send", exact=True).click()

        citation = page.get_by_role("button", name="Source 1: Policy", exact=True).nth(1)
        panel = page.get_by_role("dialog" if mobile else "complementary", name="Sources", exact=True)
        expect(citation).to_be_visible()
        citation.press("Enter")
        expect(panel.get_by_role("heading", name="Policy")).to_be_visible()
        if not mobile:
            close = panel.get_by_role("button", name="Close sources")
            expect(close).to_be_focused()
            page.keyboard.press("Tab")
            expect(panel.get_by_role("button", name="Evidence", exact=True)).to_be_focused()
            tabs = panel.get_by_role("button", name="All sources")
            tabs.press("Enter")
            expect(tabs).to_be_focused()
            panel.get_by_role("button", name="Guide", exact=True).press("Enter")
            expect(panel.get_by_role("heading", name="Guide")).to_be_visible()
            close.press("Enter")
            expect(citation).to_be_focused()
            citation.press("Enter")

        page.evaluate("window.fixture.reorder()")
        reordered = page.get_by_role("button", name="Source 2: Policy", exact=True).nth(1)
        expect(page.locator("button.citation").nth(1)).to_have_attribute("aria-label", "Source 2: Policy")
        page.keyboard.press("Escape")
        expect(panel).to_have_count(0)
        expect(reordered).to_be_focused()

        reordered.press("Enter")
        expect(panel).to_be_visible()
        remove_all = platform == "ios"
        page.evaluate("allSources => window.fixture.removeCitation(allSources)", remove_all)
        expect(page.locator("button.citation")).to_have_count(0 if remove_all else 1)
        page.keyboard.press("Escape")
        expect(panel).to_have_count(0)
        fallback = (page.get_by_role("textbox", name="Ask a follow-up…") if remove_all
                    else page.locator('[data-source-trigger="toolbar"]'))
        expect(fallback).to_be_focused()
        page.wait_for_function("typeof window.fixture.finishSidebar === 'function'")
        old_control = fallback.element_handle()
        page.evaluate("window.fixture.finishSidebar()")
        page.wait_for_function("control => !control.isConnected", arg=old_control)
        expect(fallback).to_be_focused()
        assert not errors, errors
        print(f"{platform}: source navigation, focus restoration, and missing citation passed")
    finally:
        page.close()


if __name__ == "__main__":
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(executable_path=os.environ.get("TEST_CHROMIUM"))
        run(browser, "linux", {"width": 1100, "height": 750})
        run(browser, "android", {"width": 390, "height": 844})
        run(browser, "ios", {"width": 390, "height": 844})
        browser.close()
