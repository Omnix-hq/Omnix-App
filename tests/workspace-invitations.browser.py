"""Exercise workspace onboarding in Chromium without a live account.

With Python Playwright installed, run:
    python -m playwright install chromium
    python tests/workspace-invitations.browser.py
Set TEST_CHROMIUM to use a local Chromium binary.
"""
import json
import os
from pathlib import Path

from playwright.sync_api import expect, sync_playwright


SOURCE = Path(__file__).resolve().parents[1] / "src-tauri" / "src"
URL = "https://www.omni-x.co.in/dashboard"
FIXTURE = r"""
const account = { user: 'fixture-user', profile: { display_name: 'Test user' } };
const workspace = { id: 'joined-workspace', name: 'Sample workspace' };
window.fixture = { checks: 0, accepted: [], response: 'empty' };
function createSyntheticTransport() {
  return {
    context: () => account,
    async get(url) {
      if (url === '/profile') return account.profile;
      if (url === '/workspaces/hierarchy') return [];
      if (url === '/workspace-invites') {
        window.fixture.checks++;
        if (window.fixture.response === 'failure') throw new Error('Network unavailable');
        const expired = { id: 'expired', workspace_name: 'Expired workspace', status: 'expired' };
        if (window.fixture.response === 'empty') return [expired];
        if (window.fixture.response === 'held') {
          return new Promise(resolve => { window.fixture.finish = () => resolve([]); });
        }
        return [expired, { invite_id: 'pending', workspace_name: workspace.name, status: 'pending' }];
      }
      if (url.endsWith('/mentions/unread-count')) return { unread_count: 0 };
      return [];
    },
    async request(url, options) {
      window.fixture.accepted.push([url, options.method]);
      return workspace;
    },
  };
}
"""


def html(platform):
    files = ("desktop_icons.js", "desktop_views.js", "desktop_settings_view.js",
             "desktop_data.js", "desktop_ui.js")
    scripts = "\n".join((SOURCE / name).read_text() for name in files)
    css = json.dumps((SOURCE / "desktop_ui.css").read_text())
    return ('<!doctype html><html lang="en"><meta charset="utf-8">'
            '<meta name="viewport" content="width=device-width, initial-scale=1"><body><script>'
            f'{scripts}\n{FIXTURE}\ninstallOmnixDesktop({css}, icons, desktopViews,'
            f' desktopSettingsView, desktopData, createSyntheticTransport, () => {{}},'
            f' "", {json.dumps(platform)}, "", undefined, "1.0.0");</script></body></html>')


def run(browser, platform, viewport, scenario):
    page = browser.new_page(viewport=viewport, is_mobile=platform == "android", has_touch=platform == "android")
    errors = []
    page.on("pageerror", lambda error: errors.append(str(error)))
    page.route("**/*", lambda route: route.fulfill(body=html(platform), content_type="text/html")
               if route.request.url == URL else route.abort())
    try:
        page.goto(URL)
        assert page.evaluate("innerWidth") == viewport["width"]
        setup = page.get_by_role("heading", name="Set up a workspace")
        expect(setup).to_be_visible()
        page.evaluate("response => window.fixture.response = response", scenario)
        join = page.get_by_role("button", name="Join a workspace")
        join.click()
        dialog = page.get_by_role("dialog", name="Join a workspace")
        expect(dialog).to_be_visible()
        empty = dialog.get_by_text("No pending invitations", exact=True)
        if scenario == "empty":
            expect(empty).to_be_visible()
            expect(dialog.get_by_text("Ask a workspace admin", exact=False)).to_be_visible()
            expect(dialog.get_by_text("Expired workspace", exact=True)).to_have_count(0)
            dialog.get_by_role("button", name="Back to workspace setup").click()
            expect(dialog).to_have_count(0)
            expect(setup).to_be_visible()
            expect(join).to_be_focused()
        elif scenario == "failure":
            expect(dialog.get_by_text("Couldn’t load invitations", exact=True)).to_be_visible()
            expect(empty).to_have_count(0)
            page.evaluate("window.fixture.response = 'pending'")
            dialog.get_by_role("button", name="Try again").click()
            invitation = dialog.get_by_role("button", name="Sample workspace")
            expect(invitation).to_be_focused()
            assert page.evaluate("window.fixture.checks") == 2
            invitation.click()
            page.get_by_role("button", name="Accept invitation").click()
            expect(page.get_by_role("dialog")).to_have_count(0)
            expect(setup).to_have_count(0)
            assert page.evaluate("window.fixture.accepted") == [["/workspace-invites/pending/accept", "POST"]]
            assert page.evaluate("localStorage.getItem('omnix.activeWorkspaceId.fixture-user')") == "joined-workspace"
        else:
            expect(dialog.get_by_text("Checking for invitations…", exact=True)).to_be_visible()
            page.get_by_role("button", name="Close", exact=True).click()
            page.evaluate("async () => { window.fixture.finish(); await new Promise(requestAnimationFrame); }")
            expect(dialog).to_have_count(0)
            expect(setup).to_be_visible()
        assert not errors, errors
        print(f"{platform}: {scenario} passed")
    finally:
        page.close()


if __name__ == "__main__":
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(executable_path=os.environ.get("TEST_CHROMIUM"))
        for platform, viewport in (("linux", {"width": 1100, "height": 750}),
                                   ("android", {"width": 390, "height": 844})):
            for scenario in ("empty", "failure", "held"):
                run(browser, platform, viewport, scenario)
        browser.close()
