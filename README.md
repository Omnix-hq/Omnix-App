<div align="center">
  <img src="src-tauri/icons/128x128.png" width="88" height="88" alt="Omnix blue app logo">

# Omnix App

### Android and Omux 0.2 preview

Open **Omux → Sessions** and select a paired desktop workspace. On Mac, choose the access mode and timer when pairing. Check Sent files for the desktop path. If the desktop quits while keeping terminals running, reopen Omux on the computer to restore phone access.

Keep the same package ID and signing identity for in-place updates. A development APK and a production APK can appear as separate apps. Keep the existing installation until you have verified access to your account and data.

**Search technical docs, discuss decisions, and track engineering work.**

[Download](#download) · [Screenshots](#screenshots) · [Build from source](#build-from-source) · [Contribute](CONTRIBUTING.md) · [Website](https://www.omni-x.co.in/)

[![Latest GitHub release](https://img.shields.io/github/v/release/Omnix-hq/Omnix-App?style=flat-square)](https://github.com/Omnix-hq/Omnix-App/releases/latest)
[![Contributor checks](https://github.com/Omnix-hq/Omnix-App/actions/workflows/checks.yml/badge.svg?branch=main)](https://github.com/Omnix-hq/Omnix-App/actions/workflows/checks.yml)
[![MIT License](https://img.shields.io/badge/license-MIT-d6bf96?style=flat-square)](LICENSE)

</div>

Omnix gives engineering teams one workspace for technical documents, discussions, decisions, and tasks. Search your team's sources, ask questions about them, and open the evidence behind an answer. On Android and iOS, switch to **Omux** to work with terminal sessions running on your Mac.

## Spark desktop preview

In a desktop build from this branch, sign in and open **Spark** in the sidebar. Add a goal and up to five public HTTPS pages. Check them once or daily while Omnix is running, then review which responses changed. Spark stores the results locally without saving page bodies.

Signing out locks the panel. Scheduled checks can continue while the app is running. Pause or cancel a task to stop its checks. See the [Spark guide](docs/spark.md) for source restrictions, storage and expiry.

## Paired code review preview

On a compatible Mac preview, open **GitHub** or **Changes**, review the selected results and choose **Share with phone**. All currently paired devices with access to that workspace can read this snapshot for ten minutes. Stop sharing prevents new reads. It does not erase copies.

On Android, choose **Omux → Sessions → GitHub, Changes or Omnix**, then select the Omux workspace. For Omnix, choose Tasks, Decisions or Initiatives after sharing that list from Mac. Open a result to follow its original link. Diffs use 100-line pages. Copy diff includes the shared text, including lines shortened on screen. **Refresh** checks the latest snapshot the desktop shared; it does not create a share or edit your workspace. To see newer results, share again from Mac and tap **Refresh**. The first share and each expired share need a new desktop share. If the Mac is unavailable, reconnect and retry; Android keeps the time of the last successful refresh when a later attempt fails.

A writable pairing can send a **Commit draft** or **PR draft** from Changes. In Mac **Changes → Commit** or **Draft PR**, choose **Import phone draft** before the share expires. Review and confirm on the Mac. Sharing a new diff replaces the previous drafts. Phone drafts cannot run commands or publish code.

## Download

Open [the latest GitHub release](https://github.com/Omnix-hq/Omnix-App/releases/latest) to see its available packages.

| Platform | Availability | Install or open |
| --- | --- | --- |
| **Windows x64** | Downloadable unsigned preview | In [v0.1.7 Assets](https://github.com/Omnix-hq/Omnix-App/releases/tag/v0.1.7), select `omnix-windows-x64-setup.exe`. Verify its checksum, then use the per-user NSIS installer. Microsoft Defender SmartScreen may warn because the preview is unsigned. [Windows build instructions](docs/build.md#windows) · [Windows troubleshooting](docs/build.md#windows-troubleshooting) |
| **macOS Apple Silicon** | Downloadable ad hoc signed, unnotarized preview | Open the DMG and move Omnix to Applications. Check the release notes for signing and notarization status. [v0.1.7 preview](https://github.com/Omnix-hq/Omnix-App/releases/tag/v0.1.7) · [macOS build instructions](docs/build.md#macos) |
| **Android ARM64**, Android 8 or later | Downloadable debug preview | In **Assets**, select `omnix-android-debug.apk`. Open the verified APK and follow Android’s installer prompts. Update an existing debug install in place to keep its data. [Latest release](https://github.com/Omnix-hq/Omnix-App/releases/latest) · [Android build instructions](docs/build.md#android) |
| **iOS**, iOS 17 or later | Source build with Xcode and device signing | Follow the [iOS build instructions](docs/build.md#ios). App Store or TestFlight distribution is listed in release notes when available. |
| **Linux x64** | Local Debian package from source | Follow the [Linux build instructions](docs/build.md#linux). |
| **Web** | Hosted workspace | [Open Omnix in your browser](https://www.omni-x.co.in/dashboard). |

Compare downloads with the release’s `SHA256SUMS.txt` before opening them. On Windows, run `Get-FileHash -Algorithm SHA256 .\omnix-windows-x64-setup.exe` when that asset is available. On macOS, run `shasum -a 256 <filename>`. See the [release verification guide](docs/releasing.md#verify-a-candidate) for package and signing checks.

## Screenshots

<p align="center">
  <img src="docs/screenshots/desktop-home.png" width="100%" alt="Omnix running on macOS with the Engineering workspace, chat composer, recent work, and items that need attention">
</p>

<p align="center">
  <img src="docs/screenshots/android-home.png" width="290" alt="Omnix mobile chat with three suggested prompts and a message field in the Studio workspace">
  <img src="docs/screenshots/android-workspaces.png" width="290" alt="Omnix on Android showing the Engineering workspace and its subspaces in the workspace switcher">
</p>

These screens use sample workspaces. The chat preview uses the mobile interface in Chromium. The macOS and workspace switcher screenshots come from the desktop client and Android emulator.

<details>
<summary>Desktop chat and source inspector</summary>

![Omnix running on macOS with a chat answer and its supporting source open](docs/screenshots/desktop-chat.png)

</details>

## Use Omnix

Sign in and choose a workspace. Search for a runbook, decision, or discussion, or ask a question in chat and open the linked sources when the answer includes them. Search previews highlight the exact text you entered, ignoring capitalization. If more matches are available, choose **Load more results** to see the next page with your filters applied. Use Inbox to follow mentions and return to work that needs your attention. Track tasks in a list or on a board.

After signing in on mobile, look for **Omux** in the upper right of the new chat screen. From an open conversation, go back to new chat to see it. Start typing in chat or tap a suggestion to edit it before sending. Open the top-left menu for recent chats, Search, Inbox, Discussions, Decisions and Workspace tools. Tap the workspace name on Home or Discussions to switch spaces. Tap each parent’s arrow to reveal the next level of accessible subspaces. An open menu updates when the workspace list or profile photo finishes loading. Android launcher shortcuts can open chat, Search, or Omux directly.

Open **Discussions** from the menu or Workspace tools. Search channels by name, purpose or latest message. **Unread** uses read times on this device when the server does not supply them. Open a channel to read messages, attach files and send a message. Tap the reply icon or reply count to open a thread. Open conversations check for updates every ten seconds while the app is visible.

Open **Decisions** from either the menu or Workspace tools for the same feed of team decisions. Swipe the channel strip to filter by status, search by author or text, and open a decision to review its rationale, change status or follow linked work. **New decision** lets you choose a status before saving.

In **Workspace tools → Analytics**, choose 7, 30 or 90 calendar days. **Graph** shows activity over time. Tap a bar to inspect its date range. **Pie** shows the share of each activity. **Numbers** compares counts with the preceding period. Counts come from available workspace conversations, decisions and completed tasks. Missing categories appear as a dash.

### Browse a GitHub repository on desktop

In the desktop client built from source, open **Integrations → View GitHub**. The selected repository opens on **Issues**. Switch to **Pull requests** or open `/github/issues` and `/github/pulls` directly. Subspaces with inherited access show pull requests only.

Search the synced snapshot by title, number or author, filter by state and browse 20 results at a time. Select a title to open it on GitHub. Use **Link record** on an issue to connect an existing task, decision or initiative in the same workspace. The snapshot covers up to 300 issues and the latest 100 pull requests. The connecting manager can refresh it with **Sync repository**. To change repositories, disconnect GitHub in Integrations and reconnect.

### Manage workspace work on mobile

- In **Tasks**, switch between all tasks, your assignments, other people's assignments and unassigned work.
- In **Initiatives**, review completion charts and use the monthly calendar to find target dates.
- In **Team**, check profile photos and role badges. Founders can edit eligible members' roles and set **Level or job title**. This label describes their work without granting extra permissions.
- In **Sources**, upload a file or add a knowledge link, repository, drive or database. You can edit eligible connections you own. Repository, drive and database setup requests may need additional configuration before data is available. Google Drive authorization is a separate action.
- In **Integrations**, workspace managers can authorize GitHub or Slack in the browser. Return to Omnix to confirm the Slack channel. See [backend requirements](docs/backend.md#mobile-connections).

## Connect your phone to Omux

[Omux](https://github.com/Omnix-hq/omux) runs the terminal sessions on your Mac.

On an ARM64 Android build with the optional helper, open **Omux → Account → Remote access → Connect built-in Tailscale**. Confirm, sign in to the same private network as the Mac and wait for Connected. Pair using the numeric Tailscale address in the Mac QR code. This registers `omux-phone` and keeps its identity in app storage excluded from backup. It carries Omux traffic without changing Android’s VPN. Use **Disconnect built-in Tailscale** to stop it. Leaving Omux for Omnix or signing out also stops it. Switching to the browser for sign-in keeps it running. Starting again can reuse the device identity. Remove the device in Tailscale to revoke it. Existing system VPNs and their indicators remain under your control.

For the installed app option, **Connect Tailscale for remote Macs** is optional. Omux requests a connection from the configured Tailscale app only when trying a Tailscale address and no active VPN is detected. Opening Omnix or pairing over local Wi-Fi leaves the VPN alone. Android shows VPN status. Disconnect in Tailscale when finished. When a Mac provides multiple approved routes, Android tries local addresses first. A single QR code is tied to the chosen address.

1. On the Mac, open **Mobile Access**, enable it, and create an invitation. Choose an address your phone can reach on your local network or through Tailscale.
2. Tap **Omux** at the top right of chat or **Open Omux** below the email sign-in form. Scan the QR code or paste the invitation link. Tap **Omnix** to return to your workspace.
3. Enter the phone's confirmation code in **Mobile Access** on your Mac. Open a paired terminal from the phone.

If reconnecting fails, check the network and **Mobile Access**. If the Mac no longer lists your phone, create a fresh invitation and tap **Pair again or manage saved Mac**. When Strict Mode pauses control, open **Mobile Access → Paired Phones** and verify on the Mac. Check the terminal before retrying if the connection drops.

You can also select a photo of the invitation QR code. Keep the entire square visible. With an updated Mac host, **Sessions** follows the Mac sidebar order, including pinned workspaces. Each terminal shows its workspace name, status, folder and available Git branch or worktree details. A separate working directory appears only when it differs from the workspace folder. Older hosts use folder names as a fallback.

On Android, scroll with one or two fingers to read earlier output. Live updates keep your scroll position while you read. Tap the down arrow or **Options → Jump to latest** to stop a swipe and return to the bottom. With **Follow new output** enabled, the terminal stays at the bottom as new output arrives. In a writable local terminal, choose **Upload** to send a file, image or video. Updated clients and hosts support up to 64 MB per file. Older versions are limited to 16 MB.

On Mac, **Current Workspace Only** works with **View Only**, **Strict Mode** and **Approve Mode**. View Only lets you read terminal output. Strict Mode requires Mac verification every 30 minutes. Approve Mode allows full terminal control without repeat Mac checks. Choose a timer for either control mode, including 8, 10 or 12 hours, or a custom duration of 1–1,440 minutes. Unlock with a strong biometric on Android 11 or later, or Face ID or Touch ID on iPhone. Verify again after five idle minutes or a change in connection or access.

Biometric checks run on the phone. Only pair a device you trust. Terminal commands run with your Mac account’s permissions, even if you disable agent approvals. Expiry and **End Control Now** return the phone to read-only access. Locking the Mac ends control. Restart the timer from **Paired Phones** using Mac authentication. Revoke a pairing to remove access. Existing jobs continue.

On Windows 11 x64 previews with **Mobile access**, scan the PC invitation in Omnix on Android and confirm the matching code on Windows. Pair again after locking Windows or quitting. Strict Mode enables reviewed uploads to the project folder, **Received** in Explorer, **Sent files** on Android and sharing a local development server for up to 15 minutes. Older Windows builds without this control support local workspaces only.

On Mac and Windows, choose **Received** to copy a path or reveal a file. **Open** previews supported files in the right panel. Double-click the filename to rename it in place. **Delete** asks before moving the file to Trash or the Recycle Bin. Clearing history keeps the files. The phone retains the original transfer path after desktop changes. On Android, tap the folder path above the terminal to read or copy it in full. Low-contrast terminal text adjusts against the background, including highlighted output. Open **Sessions → Sent files** or **Options → Sent files** inside a terminal. Select a file and choose **Copy path** or, inside a writable terminal, **Paste in terminal**. Review the pasted path before pressing Enter. The phone list is scoped to the current account and computer pairing. Pairing again with a new QR code can start a new list.

Each list keeps up to 200 recent paths from confirmed transfers. Upload saves to the active terminal directory or the existing subfolder you select. Temporary attachments use a private omux-mobile folder under the Mac temporary directory and last up to 15 minutes while access remains active. Clearing history on one device leaves files and the other device’s list untouched.

On Mac, share a listening port from the workspace’s ports menu. On Android, choose **Sessions → Previews** and select the port. Stop sharing from the Mac ports menu.

On Android, choose **Save and paste** to insert the saved Mac file path into the active terminal without pressing Enter. Check the path and add instructions before submitting to an agent that can read the file. Choose **Save only** to store the file without changing terminal input. The confirmation shows the final Mac path. Files go into the current Mac terminal folder or the existing subfolder you choose. After restarting the host, share the localhost port again and reopen it in Phone previews.

When you reopen Omux mode, the app reconnects using your saved pairing if the Mac is reachable and unlocked. To review supported Codex command prompts, enable **Allow Agent Approvals** for this phone on your Mac. Read the current command on your phone and choose whether to allow it once or disallow it. Sign-in and unsupported permissions stay on the Mac.

Tap the Omux bell to see **All** or **Unread** updates grouped by date. Use the top menu to mark everything read or clear history. Individual actions are in the row menu on Android and available by swiping on iOS. On Android, the bell menu also opens system notification settings and offers watch and push controls when supported by the connected Mac. The Agent inbox shows paired terminals that need attention. For network setup and pairing permissions, see the [Omux pairing guide](https://github.com/Omnix-hq/omux/blob/main/docs/user-guide.md#pair-a-phone).

To start the CLI from a terminal, install it on the Mac and choose **Options → Start Omnix CLI** on the phone. [Omnix CLI](https://github.com/Omnix-hq/Omnix-CLI)

## Build from source

Install Node.js with npm, Rust **1.92 or later**, and the [Tauri prerequisites](https://v2.tauri.app/start/prerequisites/) for your platform.

```sh
git clone https://github.com/Omnix-hq/Omnix-App.git
cd Omnix-App
npm ci
npm test
```

Run `npm run tauri -- dev` to open the desktop client while developing. Run `node --test tests/*.test.mjs` for the JavaScript suite. For mobile SDKs, build commands, artifact locations, and signing, use the [build guide](docs/build.md). The test suite uses local loopback for desktop sign-in checks. Live workspace features require an Omnix account and access to the hosted workspace.

## Repository layout

| Path | What lives there |
| --- | --- |
| [`src-tauri/src/`](src-tauri/src/) | Rust application, workspace UI, and hosted API integration |
| [`src-tauri/gen/android/`](src-tauri/gen/android/) | Android project, device integration, and Omux screens |
| [`src-tauri/gen/apple/`](src-tauri/gen/apple/) | iOS project and the local OmuxSessions Swift package |
| [`shell/`](shell/) | Bundled sign-in handoff and offline pages |
| [`docs/design-handoff/`](docs/design-handoff/README.md) | UI examples and screen catalog |
| [`scripts/`](scripts/) | Maintainer tools for managed notifications and backend migration |

The Tauri client uses the hosted Omnix API for sign-in, chat, and collaboration. Supabase manages accounts and workspace records. Firebase supports Android notifications and optional storage for selected Inbox data. Omux on the Mac provides the terminal host. [Backend guide](docs/backend.md)

## Omnix ecosystem

- [Omnix website](https://www.omni-x.co.in/) and [Omnix-hq organization](https://github.com/Omnix-hq).
- [Omux](https://github.com/Omnix-hq/omux) hosts the Mac terminals you can pair with from Omnix App.
- [Omnix CLI](https://github.com/Omnix-hq/Omnix-CLI) runs in your terminal, including a paired Omux terminal when installed on the Mac.

## Contribute

Documentation, bug reports, accessibility fixes, and code changes are welcome. Use the [contribution guide](CONTRIBUTING.md) for setup, verification, and pull requests, and the [Code of Conduct](CODE_OF_CONDUCT.md) for community expectations.

Explore the [open-source issue drafts](docs/open-source-issues.md). Thanks to everyone who helps improve the app. [Contributor credits](CONTRIBUTORS.md)

For ordinary bugs and feature requests, use [GitHub Issues](https://github.com/Omnix-hq/Omnix-App/issues). For vulnerabilities, follow the [private reporting process](SECURITY.md).

## License

Omnix App project code is licensed under [MIT](LICENSE). Bundled assets and dependencies retain their own license terms. [Third-party notices](THIRD_PARTY_NOTICES.md)

### Android v0.2.0 release candidate

Use **omnix-android.apk** from a verified stable GitHub release, or select this exact APK in Obtainium. Existing .debug preview installs are separate from the production application in.co.omnix.workspace. Keep the old app until you have confirmed sign-in and restored your connections. The production certificate SHA-256 is in scripts/android-release.sha256. Android may still request installation permission or display safety warnings. Google Play distribution is planned separately.

Choose **Sign in with email** to verify an existing Omnix account, or explicitly create an account first. Release builds close when they detect a debugger, development settings or active USB tethering. Some Android versions hide these signals. The desktop independently decides whether to allow terminal input.
