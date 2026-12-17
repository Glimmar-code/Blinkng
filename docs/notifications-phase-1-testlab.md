# BLINK Notifications — Phase 1 Testlab

## Scope
This phase hardens notification timeline correctness before expanding the product surface. All work remains on `testlab/notifications-phase-1`; do not merge to `main` until the test matrix passes and the change is approved.

## Implemented in this branch
- Social mirror matching no longer treats repeatable COMMENT/REPLY/MENTION events as duplicates solely because they share the same second.
- LIKE/FOLLOW/SAVE mirror matching retains same-second tolerance for the two-table mirror path.
- Added regression coverage for same-second comments, exact comment mirrors, and small like timestamp drift.
- Added deterministic ID tie-breakers to inbox display ordering and merged server history ordering.

## Required automated checks
- [ ] Run `./gradlew :app:testDebugUnitTest` (or the repository's current equivalent) and confirm `BlinkNotificationTimelinePolicyTest`.
- [ ] Run Android lint.
- [ ] Build the debug APK.
- [ ] Check all changed Kotlin sources compile on the configured Kotlin Multiplatform targets.

## Required integration/device checks
- [ ] Two comments by the same actor on the same post in one second both remain visible.
- [ ] A mirrored comment with an exact matching event timestamp appears only once.
- [ ] Mirrored LIKE/FOLLOW/SAVE rows with small timestamp drift appear only once.
- [ ] Equal-timestamp rows have stable ordering across refresh and pagination.
- [ ] Both activity and canonical notification cursors advance independently without gaps.
- [ ] Partial failure of the optional canonical notifications source displays the existing retry warning.
- [ ] Mark-read state survives refresh, reconnect, and a second signed-in device.
- [ ] FCM delivery/retry, quiet hours, permission-denied, force-stop, logout/login, reinstall, and account switching are verified on Android.

## Known work still outstanding
- Cross-device read-state synchronization is not yet proven complete.
- Archive/undo and configurable notification digests remain unimplemented.
- Intelligent priority grouping, advanced moderation, and admin analytics remain future work.
- FCM/worker retry behavior and quiet-hours end-to-end behavior still require live environment verification.

## Status
Code changes are committed to the Testlab branch. Automated checks and device/backend verification have not yet been run in this environment. No production Supabase migration has been applied, no APK has been built here, and `main` has not been changed.

## Batch 2 — notification preference and delivery audit

- Added `supabase/tests/notification-quiet-hours-contract.test.mjs` and wired it into the Supabase test suite. It guards all supported server-side category mappings, daytime and overnight quiet-hour branches, equal start/end behavior, critical-alert bypass, invalid-timezone UTC fallback, and service-role-only execution of the preference RPC.
- The existing server implementation already applies the preference RPC before activity FCM delivery; this batch adds regression coverage rather than duplicating the existing quiet-hours implementation.
- Confirmed delivery gap and added per-device dispatch state plus a scheduled retry path in Batch 3. See the scope note below: only notifications with a prior authenticated/verified failed dispatch are eligible for background retries.
- Archive/restore and notification digests are still not implemented. Cross-device read-state and real FCM worker behavior still require isolated-account/device verification.

**Verification status:** GitHub compare confirms this branch is 8 commits ahead of `main` and 0 behind. GitHub Actions reports no workflow runs for the latest commit. The new Node contract test and the broader test suite have been added but have **not** been executed in this environment. No Android build, APK, database migration, or production deployment was performed.


## Batch 3 — per-device FCM retry

- Added a service-role-only `notification_push_device_dispatches` ledger. It stores SHA-256 token fingerprints rather than raw FCM tokens and records each device as sending, sent, failed or invalid.
- Activity dispatch now skips devices already settled, retries transient failures per device, retires confirmed unregistered tokens, and leaves the parent notification retryable until every current device is settled.
- A partial device failure returns a retryable response even if another device accepted the push. The worker no longer counts partial success as completed.
- Added a private-worker backlog RPC for previously failed activity notifications, with bounded attempts, exponential backoff, a seven-day age window, and explicit exclusion of direct-message notifications and the existing channel/contest queues.
- The service-role retry path only accepts a notification that already has a failed/stale dispatch ledger row. Initial activity dispatch still requires the authenticated actor verification path.
- Extended the existing private minute scheduler and worker to drain the activity retry backlog alongside channel/contest delivery.

**Important scope and delivery caveat:** this is an at-least-once retry design, not an exactly-once guarantee. If FCM accepts a push but the subsequent database settlement write fails, a later retry may send it again; the device ledger narrows duplicates but cannot make FCM and PostgreSQL one atomic transaction. The worker retries only eligible prior dispatches; new notifications that never reach the first dispatcher do not enter this retry queue.

**Verification status:** changes are committed to Testlab. PR checks have started; at the latest check, Secret Leak Guard, APK Delivery Integrity and Smart Release Routing passed, while Supabase Safety and several platform checks were still running or pending. This does not establish that the new migration or sender code passes. The migration has not been applied to any Supabase project. The Node/PGlite contract suite, Edge Function type-check, Android build and physical-device multi-device retry test remain unverified. Do not promote until those checks pass.


**CI correction note:** the first Supabase safety run passed SQL parsing, Data API permissions checks, and earlier push contracts, then failed on a test assertion that expected the SQL `GRANT` statement to be on one line. The assertion was changed to accept whitespace/newline formatting. A fresh run against the corrected head is still required; do not treat the first run as a pass.
