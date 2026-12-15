# Omnix App open-source issue drafts

These 25 drafts include 3 parent issues and 22 standalone contributions. Each draft identifies a starting point in the current code or docs and a way to verify the change. Cases described as coverage are test gaps. They do not assume a known failure on each platform.

## Topics and labels

Repository topics and issue labels serve different purposes. Topics are discovery metadata set from the repository's **About** panel: `tauri`, `rust`, `android`, `ios`, `macos`, `windows`, `workspace`, `developer-tools`, and `open-source`. They are not issue labels. The README badges describe platforms and project metadata. [GitHub repository topics](https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/customizing-your-repository/classifying-your-repository-with-topics)

Issue labels classify the work. Use the exact names below; they match the [repository's current labels](https://github.com/Omnix-hq/Omnix-App/labels), so filing these drafts needs no label changes on GitHub. The short procedure in [CONTRIBUTING.md](../CONTRIBUTING.md#triage-labels) covers the same steps for a new issue.

| Group | Labels |
| --- | --- |
| Kind | `bug`, `enhancement`, `documentation`, `accessibility`, `question`, `duplicate`, `invalid`, `wontfix` |
| Type | `type: testing`, `type: tracking` |
| Area | `area: workspace`, `area: control`, `area: onboarding`, `area: ci`, `area: packaging` |
| Platform | `platform: Android`, `platform: iOS`, `platform: macOS` |
| Difficulty | `difficulty: beginner-friendly`, `difficulty: moderate`, `difficulty: hard` |
| Priority | `priority: P1`, `priority: P2`, `priority: P3` |
| Entry | `good first issue`, `help wanted` |

**Kind, type, area, and platform.** Every standalone or child issue gets exactly one kind label (`bug`, `enhancement`, `documentation`, or `accessibility`); a parent issue gets `type: tracking` and no kind label. The `question`, `duplicate`, `invalid`, and `wontfix` labels in the Kind row above match the repository but are not used on these drafts, so do not add one as a second kind. Add `type: testing` when the deliverable is coverage, manual QA, or measurement; use `type: tracking` only on a parent issue. Add each area the change touches and a `platform:` label for every platform it must be verified on. `good first issue` marks a contained change with a clear local check; `help wanted` marks work that needs a device or crosses platform boundaries.

**Difficulty.** `difficulty: beginner-friendly` means small scope, a clear starting point, and a straightforward check. `difficulty: moderate` means focused work that needs familiarity with one part of the project. `difficulty: hard` means the change crosses components or needs careful integration and verification.

**Priority.** `priority: P1` is for an important user blocker, data loss, or a critical dependency. `priority: P2` is a meaningful improvement or planned verification. `priority: P3` is polish, a supplementary check, or follow-up work. Most drafts here are P2 or P3; use P1 only when the issue blocks users or releases.

**Parents and subissues.** A parent issue is a `type: tracking` issue with no kind label that coordinates a larger effort; it is not where the work happens. A subissue is an independently claimable and reviewable child, attached with **Add sub-issue** in the parent (create it there or attach it after filing). Use a parent when the work spans several pull requests, and a subissue for each change one contributor can complete and verify. [GitHub sub-issues guide](https://docs.github.com/en/issues/tracking-your-work-with-issues/using-issues/adding-sub-issues)

**Review IDs and issue numbers.** The identifiers in this document (**W1**, **M4**, **R6**, and so on) are temporary review IDs for discussing drafts before they exist on GitHub. When a draft is filed, GitHub assigns the real issue number, and that number (**#123**) is what you use in links, cross-references, parent checklists, and pull request descriptions.

Create the three parents first. Give each child its own issue so contributors can claim and review work independently. A first wave can include **W1**, **W3**, **W6**, **M1**, **R2**, and **R6**, then add other drafts as maintainers can review them.

## Parent 1 — Workspace usability and reliability

**Labels** `type: tracking`, `area: workspace`, `priority: P2`

Improve search, keyboard use, and state handling in the shared client without changing the hosted API contract. Each child can be demonstrated with sample data and reviewed independently.

**Sub-issues** W1–W8. Close the parent when the eight improvements have shipped or have a documented follow-up.

### W1 — Let workspace search load more results

**Labels** `enhancement`, `area: workspace`, `help wanted`, `difficulty: moderate`, `priority: P2`

The current search path requests up to 50 results and returns a flat list. Check the API pagination contract, then let users request the next result page and ignore late pages from an earlier query or workspace. Add coverage for duplicate results and clearing a query mid-request. [Search data loader](../src-tauri/src/desktop_data.js#L75) · [Search UI](../src-tauri/src/desktop_ui.js#L677)

### W2 — Keep the caret in place when Search rerenders

**Labels** `bug`, `area: workspace`, `good first issue`, `difficulty: beginner-friendly`, `priority: P3`

The shared renderer rebuilds the workspace shell. Add a browser test that edits the middle of a search query while the sidebar refreshes. Preserve input focus and the selection across that render, including when the user has selected several characters. [Shared renderer](../src-tauri/src/desktop_ui.js#L235)

### W3 — Keep workspace preferences usable when local storage fails

**Labels** `bug`, `area: workspace`, `good first issue`, `difficulty: beginner-friendly`, `priority: P2`

Local reads already handle storage errors, while the shared write helper can throw. Reproduce with disabled or full storage. Keep workspace switching and the current theme usable in memory, and cover both blocked reads and blocked writes. [Storage helpers](../src-tauri/src/desktop_ui.js#L113)

### W4 — Restore keyboard focus when the source inspector closes

**Labels** `enhancement`, `area: workspace`, `difficulty: moderate`, `priority: P3`

Keep the active citation understandable for keyboard and screen-reader users. Open a source from the transcript, navigate the evidence panel, close it with the keyboard, and verify focus returns to the citation. Handle a citation disappearing during a refresh. [Source inspector](../src-tauri/src/desktop_views.js#L101) · [Workspace UI](../src-tauri/src/desktop_ui.js)

### W5 — Give Mark all read a pending and retry state

**Labels** `enhancement`, `area: workspace`, `good first issue`, `difficulty: beginner-friendly`, `priority: P3`

The current handler sends the request immediately. Disable the control while one request is pending and update the unread list after success. Simulate a slow request and a failed one. Verify that repeated taps send one request and failure preserves the unread items. [Inbox action](../src-tauri/src/desktop_ui.js#L1228)

### W6 — Keep sorted records stable after refresh

**Labels** `bug`, `area: workspace`, `good first issue`, `difficulty: beginner-friendly`, `priority: P3`

Current sort comparisons leave ties in response order. Add a deterministic tie-breaker for equal names, statuses, and timestamps. Reverse fixture input to show that the displayed order remains stable. [Record sorting](../src-tauri/src/desktop_data.js#L54)

### W7 — Verify the mobile composer with the keyboard open

**Labels** `enhancement`, `area: workspace`, `platform: Android`, `platform: iOS`, `help wanted`, `difficulty: moderate`, `priority: P2`

The shared UI adjusts to WebView viewport changes. Test a long draft in portrait and landscape on Android and iOS. Verify that the field and Send stay reachable and that closing the keyboard restores the correct scroll position. Use the results to tighten the layout or add a platform regression test. [Viewport handling](../src-tauri/src/desktop_ui.js#L194) · [Mobile styles](../src-tauri/src/mobile_ui.css#L48)

### W8 — Cover stopping and retrying a streamed answer

**Labels** `enhancement`, `area: workspace`, `area: ci`, `type: testing`, `difficulty: moderate`, `priority: P2`

Use a local stream fixture to cover stopping mid-answer, retry after timeout, and switching workspaces during a response. Assert that the old stream cannot write into another workspace's chat. Preserve the current draft and distinguish a stopped answer from a failed one. [Chat stream handling](../src-tauri/src/desktop_ui.js#L940)

## Parent 2 — Mobile Omux day-to-day reliability

**Labels** `type: tracking`, `area: control`, `help wanted`, `priority: P2`

Make pairing, terminal work, notifications, and previews easier to verify on Android and iOS. Keep test traffic on a test Mac or local fixture. Each child should state which phone and host versions it covered.

**Sub-issues** M1–M8.

### M1 — Check pairing when the phone camera is denied or unavailable

**Labels** `enhancement`, `area: control`, `platform: Android`, `platform: iOS`, `good first issue`, `difficulty: beginner-friendly`, `priority: P2`

The Android scanner offers a photo fallback and iOS handles scanner availability separately. Write a device test for denied and permanently denied permissions, then verify that users can still paste a pairing link or return from the scanner. Add a short troubleshooting note if a platform behaves differently. [Android scanner](../src-tauri/gen/android/app/src/main/java/app/omux/android/PairingScannerActivity.java#L62) · [iOS scanner](../src-tauri/gen/apple/Sources/Control/PairingScanner.swift)

### M2 — Test canceling a pending pairing request

**Labels** `enhancement`, `area: control`, `platform: Android`, `platform: iOS`, `help wanted`, `difficulty: moderate`, `priority: P2`

Android switches client instances during connection attempts and iOS has generation checks. Use a delayed test host to send an approval after the user cancels. Verify that neither app reconnects from the late response and that a fresh invitation can be paired normally. [Android connection lifecycle](../src-tauri/gen/android/app/src/main/java/app/omux/android/ControlActivity.java) · [iOS connection lifecycle](../src-tauri/gen/apple/Sources/Control/MobileConnection.swift)

### M3 — Share invitation format fixtures across Android and iOS

**Labels** `enhancement`, `area: control`, `area: ci`, `type: testing`, `platform: Android`, `platform: iOS`, `difficulty: moderate`, `priority: P3`

Both mobile clients parse the Omux pairing format. Add shared synthetic fixtures for an invitation and an enrolled device, plus a missing port, unsupported version, and malformed input. Assert the same accept/reject outcome across both clients. Use sample keys only. [Android pairing parser](../src-tauri/gen/android/app/src/main/java/app/omux/android/Pairing.java) · [Swift protocol](../src-tauri/gen/apple/OmuxSessions/Sources/OmuxSessions/RemoteProtocol.swift)

### M4 — Resume an Android terminal after background network loss

**Labels** `bug`, `area: control`, `platform: Android`, `difficulty: moderate`, `priority: P2`

The Android failure handler disconnects when an in-flight refresh fails while the app is inactive. Simulate a failed read after backgrounding. Preserve the selected terminal and draft, recover through the existing reconnect flow on return, and verify that any pending input is handled through the existing receipt path. [Refresh and reconnect](../src-tauri/gen/android/app/src/main/java/app/omux/android/ControlActivity.java#L1183)

### M5 — Check terminal controls with large text and a screen reader

**Labels** `accessibility`, `area: control`, `platform: Android`, `platform: iOS`, `help wanted`, `difficulty: moderate`, `priority: P3`

Review the compose field, Send, and the Esc, Tab, and arrow keys with Android TalkBack and iOS VoiceOver. Record platform-specific problems and address unlabeled controls or layout clipping. Verify the controls remain reachable with large platform fonts and a hardware keyboard. [Android terminal controls](../src-tauri/gen/android/app/src/main/java/app/omux/android/ControlActivity.java) · [SwiftUI terminal controls](../src-tauri/gen/apple/Sources/Control/ControlView.swift#L630)

### M6 — Cover failure when sharing a file to a paired terminal

**Labels** `enhancement`, `area: control`, `platform: Android`, `type: testing`, `difficulty: moderate`, `priority: P3`

Android accepts a shared document by content URI. Add coverage for a file picker closing, a URI that loses read permission, and the target terminal closing mid-transfer. Verify that failure is reported and that the terminal draft survives for retry. [Share intent](../src-tauri/gen/android/app/src/main/java/app/omux/android/TerminalShareActivity.java) · [Attachment handling](../src-tauri/gen/android/app/src/main/java/app/omux/android/ControlActivity.java)

### M7 — Verify notification routing when Android Watch is active

**Labels** `enhancement`, `area: control`, `platform: Android`, `help wanted`, `difficulty: moderate`, `priority: P2`

Android can receive agent activity through both Watch and push. Verify that the same sample event leads to one actionable notification and that tapping it reopens the correct Mac and terminal. Cover dismissed notifications and a reconnect with a pending reply. [Watch service](../src-tauri/gen/android/app/src/main/java/app/omux/android/AttentionWatch.java) · [Push routing](../src-tauri/gen/android/app/src/main/java/app/omux/android/OmuxPush.java)

### M8 — Test stopping and replacing a phone preview

**Labels** `enhancement`, `area: control`, `platform: Android`, `type: testing`, `difficulty: moderate`, `priority: P3`

Use two local sample HTTP pages and a test host. Open one preview, replace it, and stop it from the phone. Also revoke a preview on the Mac while it is open. Verify that the previous local bridge closes and that a later preview can still connect. [Preview bridge](../src-tauri/gen/android/app/src/main/java/app/omux/android/PreviewBridge.java) · [Preview controls](../src-tauri/gen/android/app/src/main/java/app/omux/android/ControlActivity.java)

## Parent 3 — Contributor setup and release verification

**Labels** `type: tracking`, `area: ci`, `area: packaging`, `priority: P3`

Make the app easier to build and verify from a fresh checkout and make release failures easier to diagnose. The existing contributor checks cover builds or source checks. These children extend them with more focused verification.

**Sub-issues** R1–R6.

### R1 — Add a local Android build prerequisite check

**Labels** `enhancement`, `area: packaging`, `good first issue`, `difficulty: beginner-friendly`, `priority: P3`

The build guide explains the required SDK and NDK, but contributors currently discover missing components during Gradle configuration or compilation. Add a read-only check for the configured JDK, the Android SDK platform declared by Gradle, NDK, and the Rust Android target. Show an actionable fix for each missing component. [Android build guide](build.md#android) · [Gradle configuration](../src-tauri/gen/android/app/build.gradle.kts)

### R2 — Include app mode and host version in mobile bug reports

**Labels** `documentation`, `area: control`, `platform: Android`, `platform: iOS`, `good first issue`, `difficulty: beginner-friendly`, `priority: P3`

The bug template asks for app and device versions. Add optional fields for Omnix versus Omux, Mac host version, and local network versus Tailscale. Keep them optional for workspace issues. Keep the existing reminder to put vulnerabilities and private data in the right channels. [Bug template](../.github/ISSUE_TEMPLATE/bug_report.md)

### R3 — Explain when an update feed cannot be reached

**Labels** `enhancement`, `area: packaging`, `difficulty: moderate`, `priority: P2`

The Rust update probe maps fetch and parsing errors to an empty result. Preserve enough status to distinguish a current version from an unavailable feed, a temporary connection error, and a release without a matching asset. Cover 404, rate limiting, and a valid same-version response with local fixtures. Coordinate the wording with the Android update dialog when that feature is present. [Update probe](../src-tauri/src/app_update.rs) · [Distribution configuration](build.md#notify-installed-users-of-an-update)

### R4 — Verify the app builds for an iOS simulator in CI

**Labels** `enhancement`, `area: ci`, `platform: iOS`, `help wanted`, `difficulty: hard`, `priority: P3`

Contributor CI builds the Swift package and parses the iOS UI sources. Add an unsigned simulator build with the Rust static library, checked-in Xcode project, and matching SDK. Run without a developer account or provisioning profile, record the SDK on failure, and retain the package-level check. [iOS project](../src-tauri/gen/apple/project.yml) · [iOS setup](build.md#ios)

### R5 — Add a reusable workspace UI fixture for contributor tests

**Labels** `enhancement`, `area: workspace`, `area: ci`, `type: testing`, `help wanted`, `difficulty: moderate`, `priority: P2`

The current UI mounts against a hosted session. Use a local fixture to drive the shipped renderer through Home, switching workspaces, and opening a task. Run against sample records with no network credentials. Keep test startup outside normal application entry points. [Renderer entry point](../src-tauri/src/lib.rs#L15) · [Workspace views](../src-tauri/src/desktop_views.js)

### R6 — Document and check the contents of a downloadable release

**Labels** `documentation`, `area: packaging`, `good first issue`, `difficulty: beginner-friendly`, `priority: P3`

The build guide maps platform assets and a published release can include a checksum manifest. Add a short verification procedure that checks filenames and SHA-256 values against a local release directory. Include one valid sample and one sample with a missing or renamed asset. [Release asset names](build.md#notify-installed-users-of-an-update)
