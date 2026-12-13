<div align="center">
  <img src="src-tauri/icons/128x128.png" width="88" height="88" alt="Omnix blue app logo">

# Omnix App

**Search technical docs, discuss decisions, and track engineering work.**

[Download](#download) · [Screenshots](#screenshots) · [Build from source](#build-from-source) · [Contribute](CONTRIBUTING.md) · [Website](https://www.omni-x.co.in/)

[![Latest GitHub release](https://img.shields.io/github/v/release/Omnix-hq/Omnix-App?style=flat-square)](https://github.com/Omnix-hq/Omnix-App/releases/latest)
[![Contributor checks](https://github.com/Omnix-hq/Omnix-App/actions/workflows/checks.yml/badge.svg?branch=main)](https://github.com/Omnix-hq/Omnix-App/actions/workflows/checks.yml)
[![MIT License](https://img.shields.io/badge/license-MIT-d6bf96?style=flat-square)](LICENSE)

</div>

Omnix gives engineering teams one workspace for technical documents, discussions, decisions, and tasks. Search your team's sources, ask questions about them, and open the evidence behind an answer. On Android and iOS, switch to **Omux** to work with terminal sessions running on your Mac.

## Download

Open [the latest GitHub release](https://github.com/Omnix-hq/Omnix-App/releases/latest) to see its available packages.

| Platform | Availability | Install or open |
| --- | --- | --- |
| **Windows x64** | Downloadable unsigned preview | In [v0.1.7 Assets](https://github.com/Omnix-hq/Omnix-App/releases/tag/v0.1.7), select `omnix-windows-x64-setup.exe`. Verify its checksum, then use the per-user NSIS installer. Microsoft Defender SmartScreen may warn because the preview is unsigned. [Windows build instructions](docs/build.md#windows) |
| **macOS Apple Silicon** | Downloadable ad hoc signed, unnotarized preview | Open the DMG and move Omnix to Applications. Check the release notes for signing and notarization status. [v0.1.7 preview](https://github.com/Omnix-hq/Omnix-App/releases/tag/v0.1.7) · [macOS build instructions](docs/build.md#macos) |
| **Android ARM64**, Android 8 or later | Downloadable debug preview | In **Assets**, select `omnix-android-debug.apk`. Open the verified APK and follow Android’s installer prompts. Update an existing debug install in place to keep its data. [Latest release](https://github.com/Omnix-hq/Omnix-App/releases/latest) · [Android build instructions](docs/build.md#android) |
| **iOS**, iOS 17 or later | Source build with Xcode and device signing | Follow the [iOS build instructions](docs/build.md#ios). App Store or TestFlight distribution is listed in release notes when available. |
| **Web** | Hosted workspace | [Open Omnix in your browser](https://www.omni-x.co.in/dashboard). |

Compare downloads with the release’s `SHA256SUMS.txt` before opening them. On Windows, run `Get-FileHash -Algorithm SHA256 .\omnix-windows-x64-setup.exe` when that asset is available. On macOS, run `shasum -a 256 <filename>`. See the [release verification guide](docs/releasing.md#verify-a-candidate) for package and signing checks.

## Screenshots

<p align="center">
  <img src="docs/screenshots/desktop-home.png" width="100%" alt="Omnix running on macOS with the Engineering workspace, chat composer, recent work, and items that need attention">
</p>

<p align="center">
  <img src="docs/screenshots/android-home.png" width="290" alt="Omnix on Android with the Engineering workspace and recent chats, decisions, and tasks">
  <img src="docs/screenshots/android-workspaces.png" width="290" alt="Omnix on Android showing the Engineering workspace and its subspaces in the workspace switcher">
</p>

Captured from the running macOS client and Android emulator using a local sample workspace.

<details>
<summary>Desktop chat and source inspector</summary>

![Omnix running on macOS with a chat answer and its supporting source open](docs/screenshots/desktop-chat.png)

</details>

## Use Omnix

Sign in and choose a workspace. Search for a runbook, decision, or discussion, or ask a question in chat and open the linked sources when the answer includes them. Use Inbox to follow mentions and return to work that needs your attention. Track tasks in a list or on a board.

On mobile, tap the workspace name to switch spaces and expand a parent workspace to see its subspaces. Android launcher shortcuts can open chat, Search, or Omux directly.

## Connect your phone to Omux

[Omux](https://github.com/Omnix-hq/omux) runs the terminal sessions on your Mac.

1. On the Mac, open **Mobile Access**, enable it, and create an invitation. Choose an address your phone can reach on your local network or through Tailscale.
2. On your phone, open the app mode menu at the top left, choose **Omux**, and select **Add device**. Scan the QR code or paste the invitation link.
3. Enter the phone's confirmation code in **Mobile Access** on your Mac. Open a paired terminal from the phone.

When you reopen Omux mode, the app reconnects using your saved pairing if the Mac is reachable and unlocked. To respond to a Codex terminal permission prompt from your phone, enable **Allow Codex approvals** for this full-control phone in **Mobile Access** on your Mac. Read the prompt on your phone, then use the arrow keys and **Return** to choose.

On Android, the Agent inbox shows paired terminals that need attention. For network setup and pairing permissions, see the [Omux pairing guide](https://github.com/Omnix-hq/omux/blob/main/docs/user-guide.md#pair-a-phone).

To start the CLI from a terminal, install it on the Mac and choose **Options → Start Omnix CLI** on the phone. [Omnix CLI](https://github.com/Omnix-hq/Omnix-CLI)

**Camera troubleshooting:** If camera access is denied on Android, the scanner offers **Photos** to scan a saved QR image and **Try again** to re-request permission, or **Open settings** once permission is permanently denied; tap **Close** to return to **Add device** and paste the pairing link instead. On iOS, a denied or unavailable camera prompts you to copy the pairing link from your Mac and paste it on **Add Device**, and **Cancel** returns to the link field (iOS does not distinguish denied from permanently denied camera access in the scanner).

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
