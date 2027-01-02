import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";

const read = (relative) => readFile(new URL(relative, import.meta.url), "utf8");
const [disableMigration, edge, webhook, androidScreen, desktopScreen, androidService, desktopService, winnerCard] =
  await Promise.all([
    read("../migrations/20270102120000_disable_contest_cash_payouts.sql"),
    read("../functions/blink-contest-payouts/index.ts"),
    read("../functions/paystack-webhook-v2/index.ts"),
    read("../../app/src/main/java/com/example/ui/screens/BlinkContestScreen.kt"),
    read("../../desktopApp/src/main/kotlin/com/blinkng/desktop/ui/BlinkDesktopContestScreen.kt"),
    read("../../app/src/main/java/com/example/data/supabase/BlinkContestService.kt"),
    read("../../desktopApp/src/main/kotlin/com/blinkng/desktop/data/DesktopRpcActions.kt"),
    read("../../app/src/main/java/com/example/ui/screens/BlinkContestDesign.kt"),
  ]);

test("contest payout switches are disabled and claim/finance RPCs revoked", () => {
  assert.match(disableMigration, /blink_contest_claims_enabled', false/);
  assert.match(disableMigration, /blink_contest_payouts_enabled', false/);
  assert.match(disableMigration, /drop trigger if exists blink_contest_payout_notice_after_results/);
  assert.match(disableMigration, /revoke all on function public\.get_blink_contest_prize_claim_context\(uuid\)/);
  assert.match(disableMigration, /revoke all on function public\.admin_list_blink_contest_payouts\(text, integer\)/);
});

test("retired Edge Function rejects contest payout requests", () => {
  assert.match(edge, /CONTEST_CASH_PAYOUTS_REMOVED/);
  assert.match(edge, /}, 410\)/);
  assert.doesNotMatch(edge, /bank\/resolve|transferrecipient|account_number|paystackApi/);
});

test("Paystack transfer webhook no longer reconciles contest payout references", () => {
  assert.doesNotMatch(webhook, /blink-contest-/);
  assert.doesNotMatch(webhook, /get_blink_contest_payout_attempt/);
  assert.match(webhook, /blink-seller-/);
});

test("Android winner flow no longer collects or verifies account details", () => {
  assert.match(androidScreen, /contact BLINK Admin directly through the in-app chat/);
  assert.doesNotMatch(androidScreen, /Claim your prize|BlinkContestPrizeClaimDialog|myPrizeClaims|payoutBanks/);
  assert.doesNotMatch(androidService, /resolvePrizeAccount|submitPrizeClaim|payoutBanks|adminExecutePayout/);
  assert.doesNotMatch(winnerCard, /claim_status|payment_status/);
});

test("Windows winner flow no longer collects or verifies account details", () => {
  assert.match(desktopScreen, /contact BLINK Admin directly through the in-app chat/);
  assert.doesNotMatch(desktopScreen, /Claim your prize|claimAccountNumber|contestPayoutBanks|adminExecuteContestPayout/);
  assert.doesNotMatch(desktopService, /resolveContestPrizeAccount|submitContestPrizeClaim|contestPayoutAction|adminExecuteContestPayout/);
});
