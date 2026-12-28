# Build and run Omnix App

Install Node.js with npm, Rust 1.92 or newer, and the native dependencies for your target in the [Tauri prerequisites](https://v2.tauri.app/start/prerequisites/). Run the commands below from the repository root unless noted otherwise.

```sh
npm ci
npm test
```

The Rust tests use local loopback for desktop sign-in checks. To iterate on the desktop client without packaging it, run `npm run tauri -- dev`. The client opens the hosted Omnix workspace. Use an authorized test account when exercising workspace changes.

## macOS

Install the Xcode Command Line Tools for desktop development or full Xcode if you are also building for iOS.

```sh
npm run tauri -- build --debug --bundles app -- --locked
open src-tauri/target/debug/bundle/macos/Omnix.app
```

## Windows

Build on Windows x64 with the Visual Studio C++ Build Tools, Windows SDK and Microsoft Edge WebView2 Runtime. Select **Desktop development with C++** when installing the build tools. The Rust target is `x86_64-pc-windows-msvc`.

```powershell
rustup target add x86_64-pc-windows-msvc
npm run tauri -- build --target x86_64-pc-windows-msvc --bundles nsis -- --locked
```

Find the installer under `src-tauri/target/x86_64-pc-windows-msvc/release/bundle/nsis/`. The installer runs per user and adds an Omnix Start menu shortcut. The WebView2 bootstrapper needs internet access when WebView2 is missing. The workspace uses the hosted Omnix service and shows connection help when that service cannot be reached.

After a build, verify installation and launch as a standard user on a clean Windows x64 VM. See the [release verification checklist](releasing.md#verify-a-candidate).

### Windows troubleshooting

The Windows preview installs through the per-user NSIS installer, for example `omnix-windows-x64-setup.exe` from the [Omnix release page](https://github.com/Omnix-hq/Omnix-App/releases). Setup and hosted workspace access are separate: an installer that cannot acquire WebView2 is a setup problem, and an installed app that cannot load the hosted workspace is a workspace access problem.

| Situation | Next step |
| --- | --- |
| WebView2 runtime present | Launch the installed app from the Omnix Start menu shortcut and sign in to open the hosted workspace. |
| Runtime missing and Internet available | Keep Internet access available. The WebView2 bootstrapper can download the Evergreen runtime while the installer runs; rerun the installer if the runtime is still missing. See [Microsoft's WebView2 distribution guide](https://learn.microsoft.com/en-us/microsoft-edge/webview2/concepts/distribution). |
| Runtime missing and no Internet | The bootstrapper cannot download the runtime. Install the official Evergreen standalone runtime on the offline machine, or restore Internet access and rerun the installer so the bootstrapper can download the Evergreen runtime. See [Microsoft's WebView2 distribution guide](https://learn.microsoft.com/en-us/microsoft-edge/webview2/concepts/distribution#offline-deployment) for the standalone installer workflow. |

Hosted workspace access is separate from setup. Even with the runtime present, the installed app needs the hosted Omnix service, which shows connection help when it cannot be reached. The preview is unsigned: verify the downloaded installer checksum and expect possible Microsoft Defender SmartScreen warnings.

## Linux

For an x86-64 Debian 12 build, install the native development libraries below alongside the Node and Rust prerequisites. Run the build in a Linux checkout after `npm ci`. On a desktop, open the packaged app from the applications menu after installation.

```sh
sudo apt-get install build-essential pkg-config libwebkit2gtk-4.1-dev libayatana-appindicator3-dev librsvg2-dev patchelf
npm run tauri -- build --bundles deb -- --locked
```

Find the package under `src-tauri/target/release/bundle/deb/`. Check it with `dpkg-deb --info` and test installation on a disposable Linux desktop before distributing it. This is a local build. The release workflow and in-app updater do not distribute Linux packages.

## Android

Use Android Studio or the Android command-line tools, a supported JDK, and the Android SDK and NDK. Install the SDK platform declared by `compileSdk` in the [Gradle configuration](../src-tauri/gen/android/app/build.gradle.kts). The app runs on Android 8.0 (API 26) and later. Set `ANDROID_HOME` and `NDK_HOME` as described in the [Android prerequisites](https://v2.tauri.app/start/prerequisites/#android).

Before the ARM64 build, run the read-only prerequisite check from the repository root with Python 3:

```sh
python3 scripts/check_android_prerequisites.py
```

It checks for a JDK with `javac` 17 or newer, the SDK platform declared in Gradle, the NDK directory, and the installed ARM64 Rust target. Missing prerequisites are reported with suggested fixes and a nonzero exit status. This is a preflight check, not a substitute for a full build.

Run the checker’s synthetic-environment tests with `python3 -m unittest discover -s scripts -p test_check_android_prerequisites.py`.

```sh
rustup target add aarch64-linux-android
npm run tauri -- android build --debug --apk --target aarch64
adb install -r src-tauri/gen/android/app/build/outputs/apk/universal/debug/app-universal-debug.apk
```

The debug build uses `in.co.omnix.workspace.debug`. If more than one device is connected, use `adb -s SERIAL install -r` with the APK path above. For an emulator with a different CPU architecture, choose the matching Tauri Android target.

On Android, **Omux → Account → Remote access → Connect Tailscale automatically** uses the installed Tailscale app to start the VPN when Omnix opens. Tailscale stays connected in the background. On iPhone, create an **App** automation in Shortcuts that runs Tailscale **Connect** when Omnix opens. If you previously set up a **Disconnect** automation when Omnix closes, disable it to keep the VPN available to other apps. [Tailscale Shortcuts actions](https://tailscale.com/docs/features/mac-ios-shortcuts/#tailnet-management)

Firebase Messaging setup is optional for compiling the client. Use the [backend guide](backend.md#android-notifications) when testing Firebase-backed notifications.

## iOS

Use macOS with full Xcode and its iOS SDK. Open the [checked-in Xcode project](../src-tauri/gen/apple/omnix.xcodeproj/project.pbxproj) to configure the development team and signing for a device build. The deployment target is iOS 17.

```sh
rustup target add aarch64-apple-ios
npm run tauri -- ios build
```

Regenerate the Xcode project with `xcodegen generate --spec src-tauri/gen/apple/project.yml` when you change its specification. The local OmuxSessions package is included in the repository.

## Sign-in and distribution

The app follows Omnix's hosted sign-in flow. Desktop Google sign-in uses the system browser and a temporary loopback callback. Android uses Chrome Auth Tabs, and iOS uses Authentication Services. Both mobile Google flows require the existing Supabase redirect allowlist entry `in.co.omnix.workspace://auth/callback`.

Follow the target platform's signing and distribution requirements before distributing a production build. The commands above cover source builds and local testing.

## Notify installed users of an update

Official builds use the public GitHub repository with numeric ID `1482620717`. They accept release metadata for `bibek200620/Omnix-App` and `Omnix-hq/Omnix-App`. The numeric API route survives the transfer even when GitHub redirects owner-based links. Automatic asset downloads allow a single HTTPS redirect to GitHub’s release CDN and require the same repository ID in the asset path. Forks need their own updater configuration in source if they distribute updates independently.

Publish and verify the compatibility release on the current repository before transferring it. Users on older builds may need a one-time manual update from GitHub Releases if the old updater cannot cross the transfer. Install the matching package and signing variant in place.

On later launches, Omnix checks the distribution repository’s latest stable release. Publish a GitHub Release tagged `vMAJOR.MINOR.PATCH` and attach the matching file before making it the latest release. A branch push leaves the installed app version unchanged.

| Installed build | Release asset |
| --- | --- |
| Android release APK | `omnix-android.apk` |
| Android debug APK | `omnix-android-debug.apk` |
| iOS App Store release | `omnix-ios-store.txt` |
| macOS Apple silicon | `omnix-macos-arm64.dmg` |
| macOS Intel | `omnix-macos-x64.dmg` |
| Windows x64 | `omnix-windows-x64-setup.exe` |

Use the [release guide](releasing.md) to synchronize versions and verify release packages.

### Android updates from GitHub

For a production APK, supply an existing release keystore through `OMNIX_ANDROID_KEYSTORE` (absolute path), `OMNIX_ANDROID_STORE_PASSWORD`, `OMNIX_ANDROID_KEY_ALIAS`, and `OMNIX_ANDROID_KEY_PASSWORD`. Use the same release key and package ID for every update. The checked-in Android version code must increase for each release. A build override through `OMNIX_ANDROID_VERSION_CODE` must match the verified release metadata.

```sh
npm run tauri -- android build --apk --target aarch64
```

Verify the signed APK with `apksigner verify --print-certs` and attach it to the release as `omnix-android.apk`. Publish compatible APKs only. Debug installs have a different app ID and can update from `omnix-android-debug.apk` when the new APK is signed with their original debug key. Users moving to the production app need an initial install of that app.

Omnix checks when brought to the foreground. The menu and Inbox indicate when a new version is available. **Menu → Workspace tools → App updates** has manual checking, download progress, and **Automatically download updates**, which is off by default. If enabled, Android also checks approximately every four hours when it has a connection and can schedule the task. Android WorkManager schedules the download. Omnix shows progress in the app and in a system notification when notifications are allowed. Omnix checks byte limits, the GitHub SHA-256 digest, package ID, signer, and version code before making the APK available to Android’s installer. Users confirm installation through Android. [Android background scheduling](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work)

### iPhone and desktop updates

For iPhone, first make the build available through the App Store or TestFlight. Attach `omnix-ios-store.txt` containing the HTTPS App Store product URL or TestFlight invitation URL to the matching GitHub release. Omnix shows the update in the menu and links to the Apple page. **Menu → Workspace tools → App updates** includes instructions for enabling automatic downloads through the relevant Apple service. [Apple App Store update settings](https://support.apple.com/en-us/102629) · [TestFlight](https://developer.apple.com/testflight/)

Desktop users see one popup per detected version. The notice stays in Inbox and the left-side **Update** button opens the release details until they install that version or later.

## Optional built-in networking

Use Go 1.27.5 and set `ANDROID_NDK_HOME` to your NDK root. From the Omux checkout containing `NetworkHelper`, run the following before building either Android app from the same shell.

```sh
export OMUX_NETWORK_LIBS="$(mktemp -d)"
./scripts/build-android-network.sh
```

Build for ARM64 with the normal Gradle commands. The helper must be packaged as `lib/arm64-v8a/libomuxnet.so` and extracted at install time. Leave `OMUX_NETWORK_LIBS` unset for the standard build. Use a fresh directory for each build and only package libraries compiled from trusted source. The app offers the built-in connection when the packaged executable is available.

For v0.2.0 and later use the production row in docs/releasing.md. Debug APKs are for development only. The signing identity is pinned in scripts/android-release.sha256. Keep the JKS and passwords outside the checkout, with a separate encrypted offline backup. Run scripts/verify_release_apk.sh on the release APK with the package ID, version, increasing version code and pinned digest. Test production Firebase, email code delivery, USB tethering policy and an upgrade on real hardware before distribution. A GitHub install requires the same app ID and signing certificate for future updates. If adopting Play App Signing later, plan signing key continuity first.
