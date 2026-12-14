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
