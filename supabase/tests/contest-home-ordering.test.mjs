import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";

const read = (relative) => readFile(new URL(relative, import.meta.url), "utf8");
const [screen, design, admin, desktop] = await Promise.all([
  read("../../app/src/main/java/com/example/ui/screens/BlinkContestScreen.kt"),
  read("../../app/src/main/java/com/example/ui/screens/BlinkContestDesign.kt"),
  read("../../app/src/main/java/com/example/ui/screens/BlinkContestAdminScreen.kt"),
  read("../../desktopApp/src/main/kotlin/com/blinkng/desktop/ui/BlinkDesktopContestScreen.kt"),
]);

test("contest home still prioritizes contests and searchable topics", () => {
  const home = screen.indexOf("if (selectedId == null && selectedTopicId == null)");
  const discover = screen.indexOf("Discover competitions", home);
  const tabs = screen.indexOf("BlinkContestTabs(", home);
  const topicsSheet = screen.indexOf("if (topicsSheetOpen)");
  assert.ok(home >= 0 && discover > home && tabs > discover && topicsSheet > tabs);
  assert.match(screen, /ModalBottomSheet\(onDismissRequest = \{ topicsSheetOpen = false \}\)/);
  assert.match(screen, /Search 100\+ topics/);
});

test("contest cards retain prize, participation, progress and eligibility display", () => {
  assert.match(design, /ContestPrizeChip\("🥇"/);
  assert.match(design, /contest\.optInt\("participants"/);
  assert.match(design, /contest\.optInt\("votes"/);
  assert.match(design, /LinearProgressIndicator\(/);
  assert.match(design, /eligibility_label/);
  assert.match(design, /"Vote now"/);
  assert.match(design, /"View results"/);
});

test("winners remain visible and are directed to BLINK Admin, not a bank claim form", () => {
  assert.match(screen, /Official winners/);
  assert.match(screen, /contact BLINK Admin directly through the in-app chat/);
  assert.doesNotMatch(screen, /Claim your prize|account number|Paystack verified account/i);
  assert.doesNotMatch(design, /Claim:|Transfer:/);
});

test("Android contest manager retains moderation and winner correction without Finance payout queue", () => {
  assert.match(admin, /Contest applications/);
  assert.match(admin, /Correct contest winners/);
  assert.doesNotMatch(admin, /BLINK Payouts · Finance queue|Approve payout|Execute transfer|bank_name|masked_account/);
});

test("Windows contest screen preserves winner announcements without claims or payout inbox", () => {
  assert.match(desktop, /Official winners/);
  assert.match(desktop, /contact BLINK Admin directly through the in-app chat/);
  assert.doesNotMatch(desktop, /Claim your prize|10-digit account number|Paystack verified account/);
  assert.doesNotMatch(desktop, /BLINK Payouts · Official inbox|BLINK Payouts · Finance queue/);
});
