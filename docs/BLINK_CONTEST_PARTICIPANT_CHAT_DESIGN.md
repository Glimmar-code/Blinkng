# BLINK Contest Participant Chat — implementation contract

Status: design checkpoint only. No database or production changes are made by this document.

## Verified current state

- Android contest UI is in `BlinkContestScreen.kt`.
- `BlinkContestService.kt` calls authenticated Supabase RPCs and already exposes candidate, participant history, candidate search and voting methods.
- The live `get_blink_contest_candidate(uuid,uuid)` RPC returns approved candidate entry ID, contest ID, user ID, username, full name, avatar, statement, media URL, valid-vote count, rank and contest state.
- `get_blink_contest_participant_profile(uuid)` returns identity and contest history; it is not a contest-thread API.
- The live database has no contest-specific chat/message/pin/report RPCs or contest message table.
- `public.comments` requires a `post_id` FK to `public.feed_posts`; it is not a safe fit for contest entries.
- `public.reports` supports user, feed-post and generic-comment targets, but has no contest-entry/message target.
- `public.messages`, `message_pins` and `message_reports` belong to conversation chat; their membership rules are not equivalent to contestant-owned public threads.
- Existing generic comment policies are not suitable to copy: comments are broadly readable by authenticated users and author-owned writes. Contest threads need entry-scoped authorization.

## Required data model

Use a dedicated contest-thread model keyed to an approved `blink_contest_entries.id`.

1. `blink_contest_messages`
   - UUID primary key; `entry_id` FK to contest entry; `author_id` FK to auth user.
   - Text body with strict server-side length limits.
   - Moderation state (visible/hidden/removed), created/updated timestamps.
   - Client idempotency UUID scoped to author and entry, unique to prevent duplicate sends after network retries.
   - No client table writes; reads and writes go through narrowly scoped RPCs.

2. `blink_contest_thread_pins`
   - One row per entry (entry ID primary key).
   - Pinned message ID, pinning participant ID and timestamp.
   - Constraint/trigger must ensure the pinned message belongs to the same entry.
   - Only the entry owner can pin/unpin; at most one pin per thread.

3. Moderation/report state
   - Reports identify contest, entry, message and reporter, with reason and status.
   - Reporter can read only their own report receipt; moderators use existing private admin-role authorization.
   - Preserve an audit trail for hide/remove/restore actions. Do not expose private moderation notes.

## RPC contract to implement

All functions reject unauthenticated callers, use an empty/locked search_path, validate the approved entry and contest state, and have explicit EXECUTE grants (revoke PUBLIC/anon). SECURITY DEFINER is permitted only where required to keep direct table access closed, with explicit `auth.uid()` authorization in every user-facing function.

- `get_blink_contest_thread(p_entry_id, p_before, p_limit)`: bounded cursor pagination; return only visible messages and safe author profile fields. Clamp page size (maximum 50); stable order by created_at and ID.
- `send_blink_contest_message(p_entry_id, p_content, p_request_id)`: signed-in user, approved entry, non-blocked relationship, 1–1000 trimmed characters, rate limit, idempotent response.
- `set_blink_contest_thread_pin(p_entry_id, p_message_id)`: entry owner only; null message clears pin; message must belong to the same entry and be visible.
- `report_blink_contest_message(p_message_id, p_reason)`: authenticated reporter, no self-report, bounded reason, duplicate-report guard; preserve exact message/entry target.
- Admin moderation RPCs: list paginated reports, hide/remove/restore with reason and immutable audit event, authorized through the existing private admin-role system.

## Safety and product rules

- Threads are scoped to a single approved contest entry, not a general DM or global contest room.
- Apply account blocks in both directions before reading or sending. A block must not be bypassed through a contest thread.
- Pending/rejected entries do not get public threads. Completed contests may retain read-only threads; no new messages after contest closure unless the product owner changes that rule.
- The participant can pin only their own entry's message. Pinning never changes votes, rank, prizes or wallet balances.
- Never expose voter identities or private moderation data in this thread API.
- Do not grant direct SELECT/INSERT/UPDATE/DELETE on new tables to anon/authenticated. Use authenticated RPCs with explicit checks.
- Keep notification delivery out of the first schema step; add only after persistence, idempotency and moderation tests pass.

## Acceptance tests before wiring Android UI

- Unauthenticated read/send/pin/report is rejected.
- User A cannot read/write a thread for a pending, rejected or unrelated entry.
- A cannot pin/unpin another participant's thread or pin a message from another entry.
- Duplicate request IDs return the original message and do not create duplicates.
- Invalid content, oversized page limits and malformed cursors are rejected/clamped.
- Both directions of a block prevent thread visibility and sends.
- Reports identify the exact message and entry; duplicate reports are bounded.
- Moderator actions require the existing admin role and create immutable audit rows.
- Hidden/removed messages disappear from normal pagination but remain available to authorized moderation.
- No message, pin, report or gift operation changes contest vote counts or ranking.
- Run SQL tests, Supabase advisors, Android compilation and focused UI tests before marking the feature complete.

## Next implementation step

Create the migration through the Supabase CLI in a local checkout, review it against the live schema and grants, then add SQL tests. Only after the migration is committed to the feature branch should Android RPC wrappers and chat UI be wired. Do not apply it to the live Blink project as part of this step.
