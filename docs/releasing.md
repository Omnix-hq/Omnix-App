# Prepare an Omnix App release

Start from reviewed `main` after contributor checks pass. Verify the highest published version and Android version code before choosing the next version. Keep release artifacts, test accounts and signing material outside Git.

## Build the candidate

1. Update `package.json`, both root versions in `package-lock.json`, the Omnix package in `src-tauri/Cargo.toml` and `Cargo.lock`, and `src-tauri/tauri.conf.json`. Update the Android Gradle version defaults and both iOS versions in `project.yml` and `Info.plist`. The Android version code and iOS build number are increasing integers. Run `python3 scripts/prepare_release.py --tag v0.1.7` with your candidate tag.
2. Configure the GitHub **release-signing** environment with required maintainer reviewers and a deployment branch restriction for the default branch. Store release credentials in that environment. Keep contributor checks on their existing read-only token.
3. From **Actions → Release candidates → Run workflow**, select the default branch and enter the expected release tag. Approve the signing environment after confirming the workflow and commit. GitHub stores the packages and checksum file in **release-review-bundle** for maintainer review.
4. Same-repository release PRs also build and smoke-test an unsigned Windows x64 preview. The artifact is available on the PR check run for review. Use the platform-specific [local build instructions](build.md) to reproduce candidates. Copy each successfully verified package to its canonical asset name. Keep Windows restricted to x64 until another architecture has its own verified installer.

| Platform | Release signing configuration |
| --- | --- |
| Android production | Required environment secrets `OMNIX_ANDROID_GOOGLE_SERVICES_BASE64`, `OMNIX_ANDROID_KEYSTORE_BASE64`, `OMNIX_ANDROID_STORE_PASSWORD`, `OMNIX_ANDROID_KEY_ALIAS`, and `OMNIX_ANDROID_KEY_PASSWORD`. Set the environment variable `OMNIX_ANDROID_CERT_SHA256` to the expected public certificate fingerprint. Verify the production Firebase registration and package ID. |
| Windows x64 | Optional environment secrets `WINDOWS_CERTIFICATE` (base64 PFX) and `WINDOWS_CERTIFICATE_PASSWORD`. Use environment variables `WINDOWS_CERTIFICATE_THUMBPRINT` and `WINDOWS_TIMESTAMP_URL` for the existing signing identity and HTTPS RFC 3161 timestamp service. Without credentials, label the installer an **unsigned preview** and disclose possible SmartScreen warnings. |
| macOS | Optional environment secrets `APPLE_CERTIFICATE`, `APPLE_CERTIFICATE_PASSWORD`, `APPLE_API_ISSUER`, `APPLE_API_KEY`, and `APPLE_API_KEY_BASE64`. Use the environment variable `APPLE_SIGNING_IDENTITY` for the existing **Developer ID Application** certificate. Without credentials, label the DMG an **ad hoc signed, unnotarized preview**. |
| iOS | Distribute with the existing App Store Connect team and bundle ID. Attach `omnix-ios-store.txt` only when an authorized App Store or TestFlight link is live for the release. Verify its destination and SHA-256 before upload. |

## Verify a candidate

- Test Android on a disposable ARM64 device or emulator. Install the previous public APK, enable update downloads, and install the candidate over it. Confirm the package ID, version name, greater version code, signing certificate and persisted update preference. Run `AppUpdateReleaseTest` locally or dispatch **Contributor checks** with **Run Android updater tests on an x64 emulator** enabled. Review rate-limit, interrupted transfer and package checks. Exercise Firebase notification registration, delivery, terminal routing and reconnect with an authorized account and host.
- On Windows x64, inspect Authenticode and use `scripts/smoke_windows_installer.ps1` on a clean VM. Use a standard user, confirm the Start menu shortcut, launch the app, sign in through the browser, open the hosted workspace, disconnect and reconnect, and verify the update notice. Where a previous Windows installer exists, pass `-PreviousInstaller` and confirm settings persist through the upgrade. Uninstall and inspect the remaining data.
- On macOS, verify the DMG with `hdiutil verify`. Mount it, check `CFBundleShortVersionString`, ARM64 architecture and the application’s signature. Check the stapled ticket when Developer ID signing is configured. Launch from the mounted image or Applications and check the hosted sign-in flow with an authorized account.
- Keep the MIT license and [third-party notices](../THIRD_PARTY_NOTICES.md) alongside verified packages. Run `python3 scripts/prepare_release.py --tag v0.1.7 --assets <release-directory>` after any file additions or replacements. The script includes the license texts and regenerates checksums. Run `sha256sum --check SHA256SUMS.txt` or `shasum -a 256 -c SHA256SUMS.txt` from that directory. Keep each artifact’s exact name, byte count and SHA-256 with the release review.

## Maintainer approval and publication

In GitHub Releases, choose **Draft a new release** and set the tag and exact reviewed commit from the candidate workflow. Attach the verified release review files, and accurate platform and signing notes. Save it as a draft. A maintainer reviews the draft and the platform, signing and integration evidence before clicking **Publish release**. Choose **Set as the latest release** for the stable compatibility build. The release workflow builds and attaches artifacts to its run. It has read-only repository permissions.

After publication, verify `/releases/latest`, all canonical asset names and digests, and the numeric repository release API. Test update discovery from the preceding app version while the old repository owner is still active. Use the [organization migration runbook](organization-migration.md) before transferring ownership.

### Android release trust

Configure OMUX_NETWORK_COMMIT in the protected release-signing environment with the full reviewed Omux commit SHA available on GitHub. Verify the network helper source before approval. Never use a branch name. The Android job builds the helper before loading credentials and fails without the release Firebase registration or the pinned production fingerprint. No signing credentials belong in pull request jobs. Retain an encrypted offline backup of the signing material. Distribute only omnix-android.apk and its checksum through GitHub Releases. For Obtainium, match that exact asset name.
