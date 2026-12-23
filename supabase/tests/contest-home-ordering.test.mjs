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

test("contests are first and topic directory is hosted in a searchable bottom sheet", () => {
  const home = screen.indexOf("if (selectedId == null && selectedTopicId == null)");
  const discover = screen.indexOf("Discover competitions", home);
  const tabs = screen.indexOf("BlinkContestTabs(", home);
  const topicsSheet = screen.indexOf("if (topicsSheetOpen)");
  assert.ok(home >= 0 && discover > home && tabs > discover && topicsSheet > tabs);
  assert.match(screen, /ModalBottomSheet\(onDismissRequest = \{ topicsSheetOpen = false \}\)/);
  assert.match(screen, /Search 100\+ topics/);
  assert.doesNotMatch(screen.slice(home, topicsSheet), /topicRows\.filter|items\(filteredTopics/);
});

test("contest cards surface prizes, participants, voting progress and eligibility", () => {
  assert.match(design, /ContestPrizeChip\("🥇"/);
  assert.match(design, /contest\.optInt\("participants"/);
  assert.match(design, /contest\.optInt\("votes"/);
  assert.match(design, /LinearProgressIndicator\(/);
  assert.match(design, /eligibility_label/);
  assert.match(design, /"Vote now"/);
  assert.match(design, /"View results"/);
});

test("winner has a claim action and the BLINK Payouts private inbox", () => {
  assert.match(screen, /Claim your prize/);
  assert.match(screen, /BLINK Payouts · Official inbox/);
  assert.match(screen, /markPayoutMessageRead/);
  assert.match(screen, /BlinkContestPrizeClaimDialog/);
});

test("Finance queue is separated from manual external receipt recording", () => {
  assert.match(admin, /BLINK Payouts · Finance queue/);
  assert.match(admin, /contest_payouts Finance permission/);
  assert.match(admin, /Approve payout/);
  assert.match(admin, /Execute transfer/);
  assert.match(admin, /Reconcile transfer/);
  assert.match(admin, /Manual external payment only/);
});

test("Windows contest home also puts competitions ahead of searchable topics", () => {
  const home = desktop.indexOf("Discover competitions");
  const topics = desktop.indexOf("if (topicsDialogOpen)");
  assert.ok(home >= 0 && topics > home);
  assert.match(desktop, /Search 100\+ topics/);
  assert.match(desktop, /BLINK Payouts · Official inbox/);
  assert.match(desktop, /Claim your prize/);
});

test("Windows Finance queue preserves role separation and the manual-payment boundary", () => {
  assert.match(desktop, /BLINK Payouts · Finance queue/);
  assert.match(desktop, /contest_payouts Finance permission/);
  assert.match(desktop, /Approve payout/);
  assert.match(desktop, /Execute transfer/);
  assert.match(desktop, /Reconcile transfer/);
  assert.match(desktop, /Manual external payment only/);
});
