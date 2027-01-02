# Blinkng engineering instructions

## Product rule: Android and web are BLINK's supported clients

BLINK is developed around its supported client surfaces:

- Android APK (`app/`)
- Web/PWA (`web/`)

The same Blink account, Supabase backend, permissions, database contracts, storage, ranking rules, coins, verification, messaging, moderation, admin rules, and feature semantics must be used on both platforms.

## Mandatory shared-first rule

For every new or changed user-facing feature, start by deciding what is platform-independent. Put reusable business logic, models, validation, routing contracts, repository logic, API contracts, state machines, formatting, and reusable Compose UI in shared code as the migration progresses.

Android and web clients should keep platform-specific adapters at their respective boundaries.

Examples of Android-only adapters include Activity/Context, Android Intents, CameraX, WorkManager, Firebase Messaging delivery, Google Play services, Android Credential Manager, Android permissions, and Media3 integrations.


## REQUIRED FEATURE PARITY RULE

**Android changes must preserve shared BLINK behavior and any corresponding web/PWA flow that the product exposes.**

A change is not complete merely because the APK works. The pull request must do one of the following:

1. implement platform-independent behavior in shared logic or the backend where practical; or
2. update the Android and corresponding web/PWA surfaces when that feature is supported on both; or
3. record an explicit product-surface exception when a feature is intentionally native-only.

Do not merge changes that break the corresponding supported web/PWA experience.

## AI/coding-agent workflow for every Blinkng feature

Whenever an AI agent or developer is asked to add, fix, remove, redesign, or change an Android feature:

1. inspect the existing Android behavior and backend contract;
2. identify the reusable/shared part;
3. implement or update shared logic first whenever practical;
4. wire the Android surface;
5. update the web/PWA surface when the feature is available there;
6. preserve route IDs, permission rules, data semantics, and server behavior across clients;
7. run Android and relevant web checks for affected inputs;
8. only consider the work finished when each applicable supported surface is accounted for.

## Backend rule

Do not create separate production backends for Android and web. Both clients use the same BLINK Supabase project and server-authoritative rules. Never ship service-role secrets in either client.

## No production mock-data rule

No production client may invent fake posts, reels, users, marketplace listings, leaderboards, coins, notifications, messages, or analytics. Placeholder UI must be clearly marked and must never masquerade as live data.

## UX rule

Android and web may use different layouts and input conventions, but must preserve the same authorized data, product meaning, and server-side result for equivalent features.

## Compatibility rule

Never break the Android APK just to make desktop compile. Platform migration must be incremental, tested, and backward-compatible with existing Supabase data and released Android clients.

## REQUIRED TESTLAB SAFETY RULE

`main` is the production / known-good branch. Risky, experimental, large, destructive, or potentially breaking work must not be developed directly on `main`.

For risky changes:

1. make the change in `Testlab` first, or in a feature branch that targets `Testlab`;
2. build and test the affected Android, web, backend, and Supabase behavior as applicable;
3. fix or revert failures in the test branch while keeping `main` untouched;
4. merge into `main` only after the relevant tests pass and the change is confirmed to work correctly.

Supabase/database changes must also be tested safely before production. Prefer versioned migrations and rollback-aware changes instead of untracked destructive production edits.

## REQUIRED SUPABASE PREVIEW / STAGING RULE

Any risky or production-affecting Supabase change must be validated in a Supabase preview/staging environment before it is applied to the production Supabase project whenever a preview/staging environment is available.

This includes, where applicable:

- database schema and migration changes;
- RLS policies and permissions;
- Auth configuration and auth flows;
- Edge Functions, triggers, RPC/functions, cron jobs, and webhooks;
- Storage buckets and Storage policies;
- Realtime behavior;
- destructive data operations or backfills.

Use production-compatible test data without copying unnecessary sensitive user data. Run the relevant app/backend tests against staging, confirm migrations and rollback/recovery behavior, and only promote the change to production after staging passes. Production must not be used as the first place to experiment with a risky Supabase change.

This Supabase preview/staging-first policy and the Testlab-first policy are the defaults for future Blinkng development unless the repository owner explicitly instructs otherwise.

## Relevance-based CI: test only what a patch affects

Before adding tests or running a workflow, inspect the complete PR diff.
For small web/docs changes, run relevant web checks rather than Android/web
installer builds or unrelated payment/database integration. Affected auth,
payments, security, migrations, realtime calling, app package, and release
changes still require their matching safety and functional tests. Maintain
required GitHub status contexts with successful no-op reports for unrelated
components, not absent checks that block merges. Preserve Android/web
user-facing feature parity, run all suites if changed-file detection fails,
and do not add cosmetic/duplicate tests merely to produce more green checks.
Report exactly which checks executed and which were not applicable.
A new signed APK must undergo full release checks; web-only changes do not
need to publish another APK.

## BLINK mandatory auto-fix → verify → Testlab → main → update app

User command (repeat for each BLINK repair/release request):

> Fix all identified errors professionally. Reverify every applicable check. If a test fails, read its real error log, correct the underlying code, commit, and run tests again. Repeat while meaningful progress is possible. After ALL relevant quality gates AND backend/provider integration checks pass on the latest candidate commit, push the verified change to Testlab, merge to main via a passing PR, and verify that the signed Android release and latest APK publication actually succeed. Report the real APK link and final SHA. Never claim an unverified fix, merge, deployment, or app update.

1. Inspect current Android, web, Supabase/backend, and game contracts, test failures and PR state; preserve working behavior and platform parity.
2. Fix in a branch targeting Testlab. Verify Android unit/lint/build/APK, relevant web checks, migration SQL/RLS, Edge Function type checks, relevant feature/runtime tests, and signed-release checks. Match every result to the candidate commit SHA.
3. If a check fails, diagnose its logs, make a real code/config fix, and rerun. Transient CI retries are NOT repairs. Never skip failures or loop forever; report an unsolved blocker clearly.
4. **Backend integration is a separate mandatory gate.** GitHub static/CI green does not establish that Supabase hosted migrations, Brevo emails, Auth templates/redirects, or new Edge Functions are deployed and functional. Test safely in local/isolated/staging infrastructure, then verify actual behavior. No production-first experiments or fabricated successes.
5. **No paid staging without approval.** The owner declined Supabase's fee for a hosted testing branch. Do not incur fees or activate paid resources automatically. If no safe free staging option can validate a required change, hold the production merge and explain the blocker.
6. Keep API keys, Supabase service-role tokens, mail credentials and personal data out of GitHub, apps and logs. Do not activate/replace signup-confirmation email settings without separate explicit instruction.
7. If and only if every applicable gate passes, merge to Testlab and then promote Testlab to main through standard review/branch rules. Confirm both merge SHAs, don't force/bypass checks.
   **Production promotion is strict and automatic only after verification:** the trusted default-branch controller accepts an `auto-promote` opt-in only together with an exact current-head verification marker, up-to-date main baseline, every required successful CI check, no pending failures, no unresolved review objections, and any required independent staging/device evidence. No separate owner comment is required for a fully verified, opted-in change. A new commit invalidates that evidence. The `batch-testlab` label opts suitable internal main-targeting PRs into isolated combined testing; it never bypasses the release gate. `main` must remain protected by GitHub Rulesets/branch settings.
8. After the main merge, inspect `Signed Android release` and `Publish latest APK` workflows, verify the signed downloadable APK exists, and report its actual release URL. A main commit does not silently install an APK on users' phones. 
9. When blocked, leave main and production backend unchanged, state exact failing or unavailable checks, and supply a safe next action. The instruction is a release policy, NOT an unattended agent or an ability for GitHub Actions alone to autonomously rewrite broken code.

**Email-specific hold:** PR #299 was merged to Testlab, but actual Brevo delivery, hosted Supabase migration/Edge Functions, email preference/unsubscribe flows and end-to-end tests have not passed. Social email sending stays disabled by default. Do not promote the email feature to production main solely on green static checks. See `docs/essential-email-brevo-testlab.md`.

Full reusable command: `.github/BLINK_AUTO_FIX_RELEASE_COMMAND.md`.

## Mandatory PR preservation: never lose unmerged work

A failed PR, or one superseded by another similar PR, must stay open by default. Repair failing checks by adding commits to the same PR/branch wherever practical; rerun relevant tests on the latest SHA. When consolidating, compare every original PR's full diff and functionality against the replacement and target branch. **Do not close an unmerged PR solely because a newer PR has the same goal, title or changed files.** Merge and verify the replacement first, or explicitly document that the owner chose to abandon the unique changes.

This is protected by the trusted GitHub Actions post-close guard `.github/workflows/pr-preserve-unmerged.yml`: unmerged PRs closed without exact-SHA owner evidence and file-blob preservation verification are automatically reopened (subject to GitHub Actions permissions). See `.github/PR_PRESERVATION_POLICY.md` for the three authorized closure cases and required audit. Never falsely describe an unmerged closed PR as merged. Do not delete its working branch before reconciliation.
