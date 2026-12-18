# Market contact-intent migrations: staging and rollback

This note covers the staged listing contact preference and contact-intent contract:

- `supabase/migrations/20261205090000_market_contact_intent.sql`
- `supabase/migrations/20261208100000_market_contact_enabled_channel_guard.sql`

Neither migration is applied to a hosted database by this change. Apply and validate both together in a safe local or approved staging environment before publishing clients that insert `contact_options` or call the contact-intent RPCs. The client does not silently remove the new listing field when the migration is absent; listing creation must not be released ahead of the schema migration.

## Rollback guidance

The preferred rollback is to revert the client release while leaving the additive database objects in place. Older clients can ignore the new `contact_options` and event table; retaining them avoids destroying seller choices or buyer-intent history. Do not drop the event table or remove columns after any real events have been accepted without a reviewed backup, retention decision and explicit data-loss approval.

If the event RPC must be disabled while preserving data, use a reviewed forward migration that revokes `EXECUTE` from `authenticated` for `public.record_market_contact(uuid,text)`. The client treats tracking as best-effort, so contact actions should continue to work while analytics is unavailable. Do not revoke access to `market_contact_summary` unless the owner insight UI is also intentionally disabled.

For a test-only database that has no real user data, an operator may reset the isolated database and reapply the ordered migrations after a failure. Never use a hosted production database as the first migration test. Confirm the RLS/grants, seller-only summary behavior, enabled-channel restriction, duplicate-tap behavior, and Android/Windows client compatibility before any broader rollout.
