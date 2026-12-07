#!/usr/bin/env python3
"""One-off: remove or shorten "X will appear here" style filler copy.

Run from the repository root:  python3 scripts/trim_filler_copy.py
Each edit is applied only when its old text occurs exactly once in the file.
Anything that does not match is reported and left untouched; the script exits
non-zero if any edit was skipped so it is never silently half-applied.
Empty-state subtitles are set to "" (not removed) so no call signature changes.
"""
import sys
from pathlib import Path

ROOT = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(".")
UI = "app/src/main/java/com/example/ui/screens/"
COMP = "app/src/main/java/com/example/ui/components/"

# (file, [(old, new), ...variants tried in order; first exact single match wins])
EDITS = [
    (UI + "ActivityScreen.kt", [('"Mentions will appear here."', '""')]),
    (UI + "ActivityScreen.kt", [('"Comments and replies will appear here."', '""')]),
    (UI + "ActivityScreen.kt", [('"Likes, saves and repost activity will appear here."', '""')]),
    (UI + "ActivityScreen.kt", [('"New followers will appear here."', '""')]),
    (UI + "ProfileScreen.kt", [('"Listings from this account will appear here."', '""')]),
    ("app/src/main/java/com/example/ProfessionalCenterActivity.kt", [('"Blocked people will appear here."', '""')]),
    ("app/src/main/java/com/example/ProfessionalCenterActivity.kt", [('"Buyer and seller orders will appear here."', '""')]),
    ("app/src/main/java/com/example/call/CallHistoryActivity.kt", [
        ('                            Spacer(Modifier.size(5.dp))\n'
         '                            Text(\n'
         '                                "Blink voice and video calls will appear here.",\n'
         '                                color = MaterialTheme.colorScheme.onSurfaceVariant,\n'
         '                                fontSize = 12.sp\n'
         '                            )\n', ''),
        ('"Blink voice and video calls will appear here."', '""'),
    ]),
    (UI + "PremiumMessagesScreen.kt", [('"Your recent and active conversations will appear here."', '""')]),
    (UI + "PremiumSearchExperience.kt", [
        ('            item { Text("Searches you submit will appear here.", modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 11.sp, color = colors.textMuted) }\n', ''),
        ('"Searches you submit will appear here."', '""'),
    ]),
    (UI + "BlinkReferenceSearchScreen.kt", [
        ('                if (recents.isEmpty()) {\n'
         '                    Text("Your searches will appear here", fontSize = 11.sp, color = muted,\n'
         '                        modifier = Modifier.padding(vertical = 6.dp))\n'
         '                }\n', ''),
        ('"Your searches will appear here"', '""'),
    ]),
    (UI + "PremiumSearchPhase3Screen.kt", [('"Real Blink discovery results will appear here."', '""')]),
    (UI + "PremiumSearchPhase2Collections.kt", [('"As people interact with posts and reels, rising content will appear here."', '""')]),
    (UI + "ConnectReferenceLanding.kt", [('"Students from your campus will appear here."', '"No students from your campus yet."')]),
    (UI + "GeneralStudyGameSection.kt", [('"Start with General Study. More games will appear here as they are added."', '"Start with General Study."')]),
    (COMP + "BlinkGroupManagementPanel.kt", [('"Your real group conversations will appear here after creation."', '"No groups yet."')]),
    (COMP + "AccountSwitcherDialog.kt", [('"No recent accounts yet. Sign in to another account and it will appear here."', '"No recent accounts."')]),
    (COMP + "BlinkOfflineAnnouncementsPanel.kt", [('"No announcements saved yet. New BLINK updates will appear here after your phone receives them online."', '"No saved announcements."')]),
    (UI + "ProgressHubSheet.kt", [('"Your XP history will appear here as you use BLINK."', '"No XP yet."')]),
    (UI + "ConnectHubPremiumPanel.kt", [('"Nothing here yet. New Connect requests will appear here."', '"No requests yet."')]),
    (UI + "VideoReelsScreen.kt", [('"Follow creators and their reels will appear here."', '"Follow creators to see their reels."')]),
    ("app/src/main/res/values/strings.xml", [
        ('<string name="broadcast_empty_body">Announcements, campaigns and offers will appear here.</string>',
         '<string name="broadcast_empty_body"></string>'),
    ]),
    (UI + "BlinkContestScreen.kt", [('"Check again soon."', '""')]),
    (COMP + "BlinkContactDiscoveryCard.kt", [('"No eligible matches yet. Check back when more contacts join."', '"No eligible matches yet."')]),
    (UI + "ConnectSection.kt", [('"Try adjusting your filters or check back for new people."', '"Try changing your filters."')]),
]


def main() -> int:
    cache: dict[str, str] = {}
    skipped = 0
    applied = 0
    for rel, variants in EDITS:
        path = ROOT / rel
        if not path.is_file():
            print(f"MISSING  {rel}")
            skipped += 1
            continue
        text = cache.get(rel)
        if text is None:
            text = path.read_text(encoding="utf-8")
        for old, new in variants:
            if text.count(old) == 1:
                text = text.replace(old, new)
                cache[rel] = text
                applied += 1
                print(f"OK       {rel}: {old.strip()[:60]!r}")
                break
        else:
            cache.setdefault(rel, text)
            counts = [text.count(v[0]) for v in variants]
            print(f"SKIPPED  {rel}: no variant matched exactly once (counts {counts})")
            skipped += 1
    for rel, text in cache.items():
        (ROOT / rel).write_text(text, encoding="utf-8")
    print(f"\n{applied} edit(s) applied, {skipped} skipped.")
    return 1 if skipped else 0


if __name__ == "__main__":
    sys.exit(main())
