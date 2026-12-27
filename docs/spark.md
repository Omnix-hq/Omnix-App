# Spark desktop pilot

In a source build of Omnix, sign in and choose **Spark** in the desktop sidebar. Create a task with a goal, one to five public HTTPS sources, a frequency and an expiry. The number below **Sources** excludes blank lines. A warning appears if you enter more than five URLs. Spark runs the first check immediately. Later checks report whether each source's response body changed and link back to the source. A dynamic page can change between checks even when its visible content looks the same.

## Quick local test

1. Open **Spark → New task**. Choose **Use quick test example** in the empty form. Review the public example.org URL, then choose **Create task**.
2. Leave Omnix open. The first successful run saves a baseline. The second starts 30 seconds later and stops automatically. **Run now** brings the comparison forward. **Pause** keeps the original due time, so resuming an overdue check starts it as soon as the worker is free.
3. Expand **Check history** to compare previous runs. Spark keeps the latest 14 runs. It reports a changed response even if the size stays the same. Size differences compare against the last successful read still in history. A failed first run stops the quick test. **Retry task** runs a manual check.

## Task controls

Tasks can also run once on request or repeat daily while Omnix is open. Missed checks produce one catch-up run when Omnix starts before the task expires. A run with a failed source waits for you to review the result and choose **Retry task**. Pause and resume keep the current run's saved results. Cancel stops future checks and retains history. Delete removes a terminal task and its history from Spark's active store. The goal can be edited in place. Create a new task to change its sources, cadence or expiry.

## Identity and source access

Omnix verifies the signed-in user against its existing authenticated profile endpoint when opening Spark. Tasks are scoped to that account in the bundled panel. Signing out locks the panel. The scheduler can continue running previously authorized read-only tasks while the Omnix process is active, including with the panel closed. Quitting Omnix stops the worker. Reopen Spark from Omnix to refresh an expired panel session.

The worker sends a credential-free HTTPS GET to each saved source. It verifies DNS addresses before connecting, pins the connection to those addresses and rejects redirects. It accepts HTML, plain text, XML and JSON up to 1 MiB, with a 12-second deadline. It saves a digest, time, byte count and result for comparison. Page contents are neither rendered nor saved. Each step receives up to three attempts for temporary failures. A closed or crashed process can reclaim an expired lease and continue from the persisted checkpoint.

## Local data

Spark stores task metadata alongside Omnix app data under `spark/tasks.json`. The pilot keeps up to 40 tasks per installation, 14 runs per task and 100 activity entries per task. Task metadata is a local JSON file with user-only permissions on Unix and the OS profile's access controls on Windows. Backups and disk encryption follow system settings. Task expiry stops work. Use Delete to remove metadata from the current store.

## Verification and scope

Run the local test suite with installed dependencies.

```sh
cargo test --offline --locked --manifest-path src-tauri/Cargo.toml
```

With Playwright and Chromium installed, run `node tests/spark.browser.cjs` to check the panel against simulated responses at two window sizes.

The optional smoke test checks the production reader against one public source and requires outbound HTTPS.

```sh
cargo test --offline --locked --manifest-path src-tauri/Cargo.toml reads_public_https_with_the_production_worker -- --ignored
```

This milestone covers desktop tasks, a local scheduler, scoped public reads and evidence review. The hosted scheduler, isolated cloud worker, model adapter, approvals for material effects, realtime call and media, attended controls, and cross-device sync are future phases. The hosted deployment, provider and retention policy need decisions before production.
