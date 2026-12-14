# BLINK master specification execution tracker

**Repository:** `Glimmar-code/Blinkng`  
**Product:** BLINK Android APK (Kotlin / Jetpack Compose), shared business logic, Supabase, and the related Windows/web parity obligations already documented in `AGENTS.md`.  
**Baseline inspected:** `main` at `cb722f9ed2c99faada64eef99fc66e5e918cd88b` (2026-12-14).  
**Working branch:** `feature/blink-master-spec-stage1-20261214`  
**Status:** Stage 1 reconnaissance in progress. No feature is marked complete merely because source code or a migration exists.

## Required working rules

- Preserve the owner's full BLINK master brief and decisions; do not silently remove or simplify requirements.
- Work in short-lived feature branches and PRs. Keep `main` protected; never push feature work directly to production.
- Reuse existing wallet, coin ledger, boosts, Drops, private admin-role system, contest RPCs, streaks, missions, XP, onboarding, creator insights, referral and tracking systems. Extend rather than duplicate.
- No generic pasted admin SQL. No duplicate `profiles.is_admin`. Admin access must use the existing private role mechanism after the owner supplies their exact username or UUID.
- Review RLS policies before any RLS change. Never enable RLS without a deliberate policy or an explicit service/RPC-only access design.
- Risky Supabase changes must be tested away from production. The historic `Testlab` branch is not present on current remote; the existing feature-completion tracker says it was retired. Do not recreate or force-reset stale staging branches. No paid staging resource may be created without owner approval.
- Preserve all existing unmerged PR work. Do not close or overwrite PRs #721, #724, #725, or any other open PR without diff reconciliation.
- Report implementation, tests actually run, backend/runtime evidence, and blockers separately. Never claim a build, migration, merge, deployment, or APK publication that was not verified on the exact SHA.

## Stage plan

| Stage | Scope | Status |
|---|---|---|
| 1 | Current-head repository, Android, shared/Windows parity, Supabase, migration, CI and release audit | IN PROGRESS |
| 2 | Home/feed and navigation polish; premium UI and accessibility; screen defects and real-data empty states | NOT STARTED |
| 3 | Spin system, wheel economics, banner behavior, lucky-hour UX, rewards, share/gift/history systems | PARTIAL EXISTING IMPLEMENTATION; AUDIT/FIXES PENDING |
| 4 | Signup 3x offer, anti-abuse signals and Play-compliant purchase/fulfillment path | PARTIAL EXISTING IMPLEMENTATION; BLOCKED ON PHONE VERIFICATION AND BILLING DESIGN |
| 5 | Coin economy, streaks, quests, referrals, gifting, VIP and creator monetization | EXISTING FOUNDATIONS; EXTENSION AUDIT PENDING |
| 6 | Contest participant experience, voter gifting, flyers, timing, finalization and fair-play controls | EXISTING FOUNDATIONS; ACCEPTANCE AUDIT PENDING |
| 7 | Messaging, safety, moderation, onboarding, creator tools and admin experience | EXISTING FOUNDATIONS; ACCEPTANCE AUDIT PENDING |
| 8 | Supabase RPC authorization, RLS/policies, payment verification, fraud controls and schema integrity | AUDIT IN PROGRESS |
| 9 | Google Play policy, privacy/Data Safety, age/audience, permissions, account deletion, SDK/licensing and release checks | OWNER DECISIONS + DEVICE/CONSOLE EVIDENCE REQUIRED |
| 10 | Website/store listing/assets, real screenshots, staged release and APK publication | NOT STARTED / WEBSITE BRIEF INCOMPLETE |

## Stage 1 — observed baseline and evidence

### Repository and workflow

- The connected repository is public and the default branch is `main`.
- Current inspected `main` SHA: `cb722f9ed2c99faada64eef99fc66e5e918cd88b`.
- The current main commit includes the prior Spin entry/page and welcome-offer work from PR #720.
- The remote has no branch named exactly `Testlab`; `docs/BLINK_FEATURE_COMPLETION_STATUS.md` states the historic Testlab route was retired. This work therefore starts from a clean feature branch off current main, consistent with that current repository guidance.
- Open PRs observed: #721 (chat reliability), #724 (notification quick-reply idempotency), #725 (unread-notification pagination), plus other older open PRs. Preserve and review them independently; do not assume they are merged or tested.
- The repository root contains many one-off Python patch/extraction scripts. Their purpose, safety, secrets exposure and history need a dedicated audit before removal or relocation.

### Android identity and release baseline

- Existing package/application ID is documented as `com.aistudio.blink.appvtwo`. Preserve it unless the owner explicitly approves a package migration.
- Existing release workflow and signing continuity must be preserved. Do not change the production signing key or version-code lineage.
- The current manifest contains camera, microphone, media, location, contacts, notification, call and foreground-service permissions. Each needs a usage/necessity and Play declaration review; do not remove permissions blindly before inspecting their actual features.
- Existing Play-readiness documentation reports compile SDK 37 and target SDK 36. Re-verify the current build files and signed bundle before submission.

### Spin system — existing implementation and gaps found

Existing source files:
- `app/src/main/java/com/example/ui/components/BlinkSpinEntry.kt`
- `app/src/main/java/com/example/ui/screens/BlinkSpinPage.kt`
- `app/src/main/java/com/example/data/supabase/BlinkSpinService.kt`
- `supabase/migrations/20261206120000_blink_spin_wheel_v1.sql`

Live Supabase migration history includes `blink_spin_wheel_v1`. The migration defines four tiers and 25 prize rows per tier (100 total), server-side drawing, daily free spins, tickets, a 7-day streak ticket, pity after 10 misses, Africa/Lagos lucky hour, a five-paid-spin lucky-hour cap, and in-app-only prize types. These are implementation observations, not end-to-end acceptance proof.

A calculation from the migration's configured `value_coins × weight` values gives the following expected prize values:
- Regular 100 tier: about 67.30 coins per 100-coin spin.
- Regular 500 tier: about 320.27 coins per 500-coin spin.
- Regular 1,000 tier: about 662.62 coins per 1,000-coin spin.
- Lucky-hour 100 tier: about 99.99 coins.
- Lucky-hour 500 tier: about 500.00 coins.
- Lucky-hour 1,000 tier: about 1,000.00 coins.

**Finding:** regular paid-tier averages are below cost, but lucky-hour configured averages are effectively equal to cost, not strictly below cost as the owner requires. Recalculate and adjust lucky-hour weights/values in a reviewed migration before enabling or promoting that economy. Independently validate the meaning and consistency of `value_coins` for non-coin items.

UI gaps visible in current source:
- “Buy coins” and “Earn coins” currently invoke the same `onGetCoins` callback; rewarded ads do not have a distinct route here.
- The four tier selectors show tier name/cost but do not visibly show each tier's top prize.
- The expanding banner is constrained to 300dp rather than the requested full-width banner.
- Expansion is keyed to the Lagos date only; it does not yet account for all requested change triggers (new free spin readiness, prize change, streak at risk).
- The entry bridge contains a TODO to replace global callbacks with explicit parameters.
- Lucky-hour reminder scheduling/notification and a “remind me” control were not found in the inspected entry/page excerpt.
- Confirm the banner wording against the final in-app terminology and keep all gambling-like wording out of public website/store copy as specified.

### Signup 3x offer — existing implementation and gaps found

Existing migrations:
- `20261206100000_blink_welcome_offer_v1.sql`
- `20261206130000_blink_welcome_offer_v2.sql`

Live Supabase migration history includes welcome-offer v1 and v2. The v2 migration covers both legacy Paystack coin-order paths and stores offer usage in a dedicated `welcome_offer_ngn` counter. The offer logic uses server account creation time, a 24-hour window, a ₦5,000 cap and a 3x total calculation replacing the regular pack bonus.

**Blockers against the owner's final requirements:**
- The v1 migration explicitly documents that the profile phone value is only checked for presence; it is not verified by SMS/OTP. This does not satisfy the required phone-verification control.
- The device control is a SHA-256-derived package + Android ID key. This is not, by itself, a broader device-risk signal system.
- Existing offer fulfillment is attached to Paystack coin-order functions. The repository's Play compliance audit says Android Paystack digital-coin checkout is disabled and Google Play Billing integration remains a follow-up. The offer must be connected to the eventual Play Billing server-verification path before it can be considered production-ready for Play.
- The full-screen offer/countdown and both order paths need current-head UI, purchase and anti-abuse tests.

### Supabase live read-only inspection

Connected project identified as **Blink** (`jhwgifrlxwspoedxjaly`), currently `ACTIVE_HEALTHY`. Read-only inspection only; no production SQL or migrations were applied in this stage.

- Live migration history includes contest finalization v1/results gate, contest missing RPCs v1, Spin wheel v1 and welcome-offer v1/v2.
- RLS is enabled on all three previously flagged tables: `blink_store_settings`, `blink_contest_topic_follows`, and `blink_contest_history_participants`.
- The inspected `pg_policies` result returned no direct policies for those three tables.
- The inspected table grants show only `postgres` and `service_role` grants for those three tables; no `anon` or `authenticated` direct table grants were present. This is a service/RPC-only default-deny shape, not proof that all required RPC authorization is correct. Next verify the exact functions, SECURITY DEFINER/search_path, execute grants and app call paths before deciding whether policies are needed. Do not add generic policies or enable/disable RLS as a shortcut.
- RLS is also enabled on the four Spin tables; the Spin migration revokes direct API table access and grants table operations to `service_role`.

## Owner inputs still required

- Exact BLINK admin username or UUID (the original brief contains a placeholder). Do not grant admin access until supplied and verified.
- Final age/target-audience decision, including whether under-18 users are allowed. This affects Play declarations and chance-based purchase restrictions.
- Phone OTP provider/configuration decision if verified phone is required for the signup offer.
- Final Google Play Billing product IDs and Play Console configuration when available. Do not guess SKU IDs or enable a non-compliant fallback.
- Full remaining website brief and the supplied `blink-01` through `blink-10` design references / `blink-landing-bw.html` are still needed for the website and screenshot work. APK implementation can proceed independently of those assets.

## Next audit actions

1. Inspect every Spin SQL function, prize weights, ticket semantics, wallet-ledger ordering, authorization and grants; add regression tests for expected value (normal and lucky hour).
2. Inspect welcome-offer RPCs, profile verification schema, phone verification evidence, device-risk controls and both purchase paths.
3. Audit current Android navigation wiring, home placement, notifications, ads route, actual ad caps, and the Spin result/history surfaces.
4. Reconcile coin, contest, referral, creator, safety and messaging features against existing tables/RPCs before proposing any additions.
5. Inspect Android/Windows/shared parity and existing CI workflows; run only checks applicable to the eventual diff and record exact run IDs/SHAs.
6. Complete Google Play policy review against current official policy pages and record Pass / Fixed / Needs owner action; do not rely on older audit dates.
7. Audit the public repo's current and historical secrets, patch scripts, licenses and generated artifacts without destructive cleanup until each file is classified.

**Stage 1 is not complete. No feature code, production database changes, release builds, merges or APK publications were performed by this audit commit.**
