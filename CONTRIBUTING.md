# Contributing to Omnix App

Help is welcome with documentation, accessibility, testing on different devices, and fixes to the workspace and Omux clients. The [Code of Conduct](CODE_OF_CONDUCT.md) applies to participation in the project. Use the [security policy](SECURITY.md) to report vulnerabilities privately.

## Label a contribution

When opening a PR, check exactly one box under **Change type** in the [PR template](.github/pull_request_template.md). Choose the main purpose of the change. For example, use `bug` for a fix that includes a regression test and `type: testing` for a test-only change. If you omitted the checklist, copy it back into the PR description and edit the selection. No new commit is needed.

The **Issue and PR labels** workflow applies your choice, even for forks. Editing the checklist replaces the previous change type. It also suggests areas and platforms from changed paths. Maintainers manage release overrides, priority and difficulty separately.

Bug reports and feature requests receive their template labels. Unclassified issues receive `needs-triage`. Title hints can add relevant area and platform labels. Maintainers can rerun **Actions → Issue and PR labels → Run workflow** on `main` to create missing labels without overwriting existing colors or descriptions.

For merge enforcement, require the **PR change type** commit status from GitHub Actions in the main branch ruleset after the first PR run. The workflow reads PR metadata and never runs contributor code with its write token.

## Find work or report a problem

- Browse [open issues](https://github.com/Omnix-hq/Omnix-App/issues). If an issue is already open, add any missing device details or reproduction steps there.
- For a new bug, include your app version or commit, OS and device, the affected screen or workflow, steps to reproduce, and the expected and actual behavior. For an Omux connection issue, also include the Mac host version and whether you used a local network or Tailscale.
- For a feature request, describe the task you're trying to accomplish and where the current workflow falls short. An issue is a good place to discuss substantial UI, API, or cross-platform changes before starting them.

## Triage labels

Use the [repository's current labels](https://github.com/Omnix-hq/Omnix-App/labels) and their exact names when filing or drafting an issue:

1. Choose exactly one kind label for a standalone or child issue: `bug`, `enhancement`, `documentation`, or `accessibility`. A parent issue carries no kind label.
2. Add `type: testing` when the work is verification. Use `type: tracking` only on a parent issue coordinating subissues.
3. Add each `area:` label the change touches and a `platform:` label for every platform it must be checked on.
4. Set `difficulty: beginner-friendly`, `difficulty: moderate`, or `difficulty: hard`, plus `priority: P1`, `priority: P2`, or `priority: P3`.
5. Use `good first issue` for a contained change with a clear local check, and `help wanted` for work that needs a device or crosses platform boundaries.

See the [open-source issue drafts](docs/open-source-issues.md#topics-and-labels) for worked examples, including when to use a parent issue and subissues.

## Set up a development checkout

Fork the repository, clone your fork, and create a branch from `main`. Install Node.js with npm, Rust **1.92 or later**, and the [Tauri prerequisites](https://v2.tauri.app/start/prerequisites/) for your platform. From the repository root, run the following.

```sh
npm ci
npm test
```

Use `npm run tauri -- dev` for desktop development. Follow the [build guide](docs/build.md) for Android and iOS toolchains and signing. The [repository layout](README.md#repository-layout) shows where to find shared UI and platform code. Live workspace flows require an authorized test account and data you can safely modify.

## Verify your change

Run `npm test` for Rust or shared app changes. Build and exercise the affected platform for native or device changes. For documentation, verify the changed links and check the commands against the current setup.

To exercise the workspace without an account, use Node 22 with Playwright and Chromium as in the [preview workflow](.github/workflows/screenshots.yml). Run `node tests/workspace-fixture.browser.cjs` from the repository root. Other browser tests can import `openWorkspace(page)` from that file to start on Home with two sample workspaces. For a different starting route or sample data, see the [collaboration test](tests/workspace-collaboration.browser.cjs).

| Area | What to check |
| --- | --- |
| Sign-in | Complete sign-in, cancel the browser handoff, and sign out. Keep local loopback available for desktop auth tests. |
| Workspace UI | Switch workspaces, confirm Search and Inbox use the active workspace, and open a task and return. Test source links and theme persistence when they change. |
| Mobile UI | On affected platforms, try a narrow screen, keyboard entry, and system navigation. For resume changes, reopen the app and check the last workspace or draft. |
| Omux pairing and terminals | Use a test Mac. Check pairing, cancellation, and reconnect. For terminal input changes, check that a failed send preserves the draft. |

To check the pairing link contract with both checkouts on a Mac, run `bash scripts/check-pairing-compatibility.sh /path/to/Omnix-App` from the Omux checkout. The check uses Swift and JDK 17 or newer. It exercises the iOS and Android parsers with synthetic links generated by Omux. Use a paired phone to verify device discovery and live terminal access.

Use sample data or redact private information in logs, screenshots, and screen recordings. Keep credentials, signing keys, tokens, pairing links, and real workspace data out of GitHub submissions. The [backend guide](docs/backend.md) identifies the operations that use managed services.

### Search caret in Chromium

Pull requests to `main` run a headless check that Search keeps the caret and selection when the sidebar refreshes. The test intercepts browser requests and uses a sample conversation. No Omnix account is needed.

To run the same test locally, activate a Python 3 virtual environment and run these commands from the repository root.

```sh
python -m pip install playwright==1.62.0
python -m playwright install --only-shell chromium
python tests/desktop-search-caret.browser.py
```

If you already have Chromium, skip the browser installation and set `TEST_CHROMIUM` to the executable path before running the test.

## Submit a pull request

Open a pull request against `main` with a focused diff. Explain what changed, why it matters, and how you verified it. List the platforms you tested and any you couldn't test. Link the relevant issue and include before-and-after captures for visible changes. Keep follow-up changes in the same pull request so reviewers can see the full discussion.

Contributor checks run on pull requests to `main` and cover desktop Rust tests on macOS and Windows, JavaScript checks, the Android debug build, and Swift package build and iOS source parsing. Check the results in your pull request. [Contributor checks workflow](.github/workflows/checks.yml)

## Contributor credits

After a push to `main`, the credits workflow counts commit authors and people whose pull requests were merged. It uploads the generated Markdown as a workflow artifact. Maintainers can enable automatic branch publication by setting the repository Actions variable `PUBLISH_CONTRIBUTOR_CREDITS` to `true`. Publication updates the `contributor-credits` branch. [Contributor credits](CONTRIBUTORS.md)
