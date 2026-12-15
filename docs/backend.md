# Backend and notifications

The Omnix App client uses the hosted workspace API for chat, file processing, and collaboration. Supabase remains authoritative for accounts, workspace memberships, and collaboration records. Firebase provides Cloud Messaging and optional backend storage for selected Inbox mentions.

## Android notifications

Authorized maintainers can retrieve the Android client configuration with the Firebase CLI.

```sh
npx -y firebase-tools@latest apps:sdkconfig ANDROID 1:80729118327:android:cd755170e017b7bf7ad872 \
  --project omnix-61746 --out src-tauri/gen/android/app/google-services.json
```

The Android Gradle plugin selects the client registration matching the package of the build. Before building both variants, check that the file contains both `in.co.omnix.workspace` and `in.co.omnix.workspace.debug`. If either entry is missing, retrieve the configuration for that registered app in the same project and include its client entry. Keep the local configuration out of Git as specified by [.gitignore](../.gitignore). [Google services configuration](https://firebase.google.com/docs/android/google-services-plugin-and-file)

Omnix Control registers notifications through the hosted `omux-push` Supabase Edge Function. That backend uses Firebase credentials to send messages. Keep server credentials in the service environment.

Maintainers with an authorized Supabase CLI session can run the managed notification verification script. It creates a disposable account and registration and removes them afterward.

```sh
python3 scripts/verify_managed_notifications.py
```

## Omnix Control

On Android or iOS, tap **Omux** on the chat screen to discover or pair with an existing Omux Mac host. The Mac must be reachable on your local network or over Tailscale. Account-based discovery can use the workspace session or a browser verification flow. You can also pair with a QR code or link from Mobile Access. Keep pairing links private.

On Android, the Agent inbox shows paired terminals that need input, finished, or reported a failure. **Watch this Mac** keeps a user-visible watch running and opens the matching terminal from a notification. With compatible Mac host and agent hooks, Android checks the receipt of a reply after reconnecting instead of automatically resending it. Failed sends preserve drafts in memory.

## Firebase Auth and Firestore staging

The hosted Omnix frontend can use Firebase password sign-in for imported Firebase accounts. Keep the Firebase password environment variables unset on the shared public login while registration uses Supabase. Installed clients follow the hosted form.

The named Firestore database `omnix` in Mumbai holds a verified workspace snapshot. The trusted backend checks workspace membership and source visibility against Supabase. Direct client access is restricted by the [Firestore rules](../firestore.rules).

The following checks use the existing Firebase and Supabase CLI sessions and the sibling Omnix checkout. Run them from this repository root with the appropriate account. The first command checks the account migration source. The second compares a previously staged snapshot against the current source.

```sh
python3 scripts/migrate_firebase_accounts.py
npx -y --package firebase-tools@latest -c 'node scripts/stage_firestore_workspace.cjs --verify'
```

Both migration scripts require an explicit `--apply` to import accounts or write a workspace snapshot. The account migration uses private temporary files and cleans them up. The workspace snapshot preserves record IDs and membership links. Files continue to reference their existing storage objects, and invitation bearer tokens are excluded. Reconcile subsequent Supabase writes before any live database cutover.

## Mobile connections

Deploy the API with the Slack authorization routes and connector editing support before using those features in the app. Configure each provider on the server. Keep client secrets and encryption keys out of the mobile build. GitHub and Slack require workspace management permission. Authorize in the system browser, return to Integrations and confirm the pending Slack channel within ten minutes. Connecting a channel does not automatically send messages.

Source setup requests describe a repository, shared folder or database. The server validates edits against the owner, workspace and connection state. For Google Drive, complete the separate provider authorization step.

## Optional Firestore Inbox storage

For selected workspaces, the hosted API can store Inbox mentions in Firestore. Seed and verify the mentions before enabling the workspace.

```sh
npx -y --package firebase-tools@latest -c 'node scripts/stage_firestore_workspace.cjs --seed-mentions'
npx -y --package firebase-tools@latest -c 'node scripts/stage_firestore_workspace.cjs --verify-mentions'
```

Set `FIRESTORE_MENTIONS_DATABASE=omnix` and include the workspace UUID in `FIRESTORE_MENTIONS_WORKSPACES` on the API service with server-side Google credentials. An empty list keeps Inbox storage on Supabase. Other clients see updates on the Inbox refresh cycle. Reconcile Firestore records back to Supabase before removing a workspace from the list.
