# BLINK notifications — archive and digest foundation (Testlab)

## Included
- Adds nullable `notifications.archived_at` without deleting notification history.
- Adds an active-inbox partial index for rows where `archived_at` is null.
- Adds authenticated RPCs to archive and restore one notification. Both derive ownership from `auth.uid()`; callers cannot supply another user's identity.
- Adds `digest_frequency` (`off`, `daily`, `weekly`) and `digest_consent_at` to notification preferences. Defaults are opt-out and no consent.

## Intentionally not enabled
- No email digest worker, scheduler, provider call, or outbound email is added.
- A user-facing digest preference UI and an unsubscribe flow must be implemented and reviewed before any delivery is enabled.
- Android inbox now exposes an Archive action for canonical notification rows, filters archived rows from its active inbox query, and offers an Undo snackbar backed by the restore RPC. Legacy activity-only rows are not archivable through this path.
- Cross-device read-state synchronization remains separate.

## Verification
The contract test checks ownership derivation, archive/restore behavior shape, restricted RPC grants, opt-out defaults, no email scheduling, and Android service/UI wiring. CI and disposable PostgreSQL migration validation are still required. No migration has been applied to a hosted Supabase project.
