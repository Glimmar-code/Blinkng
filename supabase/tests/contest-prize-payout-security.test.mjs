import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";

const read = (relative) => readFile(new URL(relative, import.meta.url), "utf8");
const [migration, edge, webhook, config, admin] = await Promise.all([
  read("../migrations/20261222233000_blink_contest_claims_and_payouts.sql"),
  read("../functions/blink-contest-payouts/index.ts"),
  read("../functions/paystack-webhook-v2/index.ts"),
  read("../config.toml"),
  read("../../app/src/main/java/com/example/ui/screens/BlinkContestAdminScreen.kt"),
]);

test("winner claim ledger never stores a raw bank account number", () => {
  const table = migration.match(/create table if not exists public\.blink_contest_prize_claims \(([\s\S]*?)\);/)?.[1] || "";
  assert.ok(table.length > 0);
  assert.match(table, /provider_recipient_code/);
  assert.match(table, /masked_account/);
  assert.match(table, /account_name/);
  assert.doesNotMatch(table, /account_number\s+text/i);
  assert.match(migration, /revoke all on public\.blink_contest_prize_claims from public, anon, authenticated/);
  assert.match(edge, /account_number: accountNumber/);
  assert.match(edge, /p_masked_account: maskedAccount\(accountNumber\)/);
  assert.doesNotMatch(edge, /console\.(log|error)\([^\n]*accountNumber/);
});

test("claim action verifies the winner, Paystack account name and active NGN recipient", () => {
  assert.match(edge, /get_blink_contest_prize_claim_context/);
  assert.match(edge, /bank\/resolve\?/);
  assert.match(edge, /normalizeName\(confirmedName\) !== normalizeName\(resolved\.accountName\)/);
  assert.match(edge, /transferrecipient/);
  assert.match(edge, /recipient\?\.currency !== "NGN"/);
  assert.match(edge, /record_blink_contest_prize_claim/);
});

test("automatic transfers require both explicit server switches and Finance permission", () => {
  assert.match(migration, /'blink_contest_claims_enabled',false/);
  assert.match(migration, /'blink_contest_payouts_enabled',false/);
  assert.match(migration, /contest_payouts' = any\(r\.permissions\)/);
  assert.match(migration, /r\.suspended_until is null or r\.suspended_until <= now\(\)/);
  assert.match(edge, /BLINK_CONTEST_PAYOUTS_ENABLED"\) === "true"/);
  assert.match(edge, /payoutsEnabled/);
  assert.match(migration, /private\.require_blink_contest_finance_admin\(\)/);
});

test("transfer reference is reserved before provider call and cannot be reused for retries", () => {
  assert.match(migration, /v_ref:='blink-contest-'\|\|replace\(p_prize_id::text,'-',''\)\|\|'-'\|\|v_attempt::text/);
  assert.match(migration, /transfer_attempt=v_attempt/);
  assert.match(migration, /provider_transfer_reference text unique/);
  assert.match(migration, /private\.blink_contest_payout_transfer_attempts/);
  assert.match(migration, /provider_reference text not null unique/);
  assert.match(migration, /PREVIOUS_TRANSFER_ATTEMPT_NOT_TERMINAL/);
  assert.match(migration, /get_blink_contest_payout_attempt/);
  assert.match(migration, /if not v_current then/);
  assert.match(edge, /mark_blink_contest_payout_submitted/);
  assert.match(edge, /never blindly issue another transfer/i);
  assert.match(webhook, /get_blink_contest_payout_attempt/);
  assert.match(webhook, /transfer\/verify\//);
  assert.match(webhook, /reconcile_blink_contest_payout/);
});

test("Finance queue includes winners who have not submitted a claim yet", () => {
  assert.match(migration, /from public\.blink_contest_prizes p[\s\S]*?left join public\.blink_contest_prize_claims cl/);
  assert.match(migration, /coalesce\(cl\.status,'claim_required'\) as claim_status/);
  assert.match(migration, /public\.admin_list_blink_contest_payouts/);
});

test("Finance cannot see, approve or manually mark prizes before results are released", () => {
  assert.match(migration, /c\.status='completed' and c\.finalized_at is not null and c\.results_at<=now\(\)/);
  assert.match(migration, /CONTEST_RESULTS_NOT_RELEASED/);
  assert.match(migration, /CONTEST_RESULTS_NOT_RELEASED/);
});

test("Finance-only manual receipts and secure claims cannot be mixed", () => {
  assert.match(migration, /create or replace function public\.admin_record_blink_contest_prize/);
  assert.match(migration, /SECURE_CLAIM_EXISTS_USE_FINANCE_QUEUE/);
  assert.match(migration, /private\.require_blink_contest_finance_admin\(\)/);
  assert.match(admin, /Manual external payment only/);
});

test("official payout inbox is private and deduplicated by prize", () => {
  assert.match(migration, /prize_id uuid not null unique references public\.blink_contest_prizes/);
  assert.match(migration, /sender_label text not null default 'BLINK Payouts'/);
  assert.match(migration, /sender_is_official boolean not null default true/);
  assert.match(migration, /revoke all on public\.blink_contest_payout_messages from public, anon, service_role/);
  assert.match(migration, /user_id = \(select auth\.uid\(\)\)/);
  assert.match(migration, /blink_contest_payout_notice_after_results/);
  assert.match(migration, /after update of results_notified_at on public\.blink_contests/);
  assert.match(migration, /old\.results_notified_at is null/);
  assert.match(migration, /new\.results_at <= now\(\)/);
  assert.doesNotMatch(migration, /after insert on public\.blink_contest_prizes/);
  assert.match(migration, /'contest_prize_claim'/);
  assert.doesNotMatch(migration, /account_number text/i);
});

test("legacy payout webhook only settles contest transfers after signed provider verification", () => {
  assert.match(webhook, /validSignature\(req,raw\)/);
  assert.match(webhook, /\^blink-contest-/);
  assert.match(migration, /amount_kobo bigint not null/);
  assert.match(webhook, /get_blink_contest_payout_attempt/);
  assert.match(webhook, /Number\(verified\.amount\)!==Number\(attempt\.amount_kobo\)/);
  assert.match(webhook, /verified\.currency!=="NGN"/);
  assert.match(webhook, /verified\.domain!==expectedMode/);
});

test("contest payout edge function requires a session and is configured with JWT verification", () => {
  assert.match(edge, /currentUser\(req\)/);
  assert.match(config, /\[functions\.blink-contest-payouts\][\s\S]*?verify_jwt = true/);
});
