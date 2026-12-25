import assert from 'node:assert/strict';
import fs from 'node:fs';

const migration = fs.readFileSync(
  new URL('../migrations/20261225143000_admin_announcement_push_attribution.sql', import.meta.url),
  'utf8',
).toLowerCase();

assert.match(migration, /v_actor := private\.require_blink_admin\(\)/);
assert.match(migration, /sender_id,\s*message,\s*target_user_id/);
assert.match(migration, /select\s+r\.id,\s*v_actor,/);
assert.match(migration, /'blink_admin_announcement'/);
assert.match(migration, /'announcement_id',\s*v_announcement/);
assert.match(migration, /'system',\s*v_message,\s*null,/);
assert.match(migration, /'notification',\s*n\.id/);
assert.match(migration, /select count\(\*\) into v_count from notification_rows/);
assert.doesNotMatch(migration, /private\.blink_owner_id\(\)/);

const edge = fs.readFileSync(
  new URL('../functions/send-activity-notification/index.ts', import.meta.url),
  'utf8',
);
assert.match(edge, /metadata\.kind === "blink_admin_announcement"\) return "admin"/);
assert.match(edge, /const isAdminAnnouncement = notification\.metadata\?\.kind === "blink_admin_announcement"/);
assert.match(edge, /isAdminAnnouncement\s*\?\s*"BLINK Announcement"/);

const inbox = fs.readFileSync(
  new URL('../../app/src/main/java/com/example/ui/screens/ActivityScreen.kt', import.meta.url),
  'utf8',
);
assert.match(inbox, /tapped\.eventType\.equals\("system", true\)/);
assert.match(inbox, /it\.equals\("Blink", ignoreCase = true\)/);
console.log('PASS BLINK admin announcement actor attribution, push preference routing and inbox detail contracts');

const backfill = fs.readFileSync(
  new URL('../migrations/20261225144000_backfill_legacy_admin_announcements.sql', import.meta.url),
  'utf8',
).toLowerCase();
assert.match(backfill, /n\.created_at = c\.created_at/);
assert.match(backfill, /notification_match_count = 1/);
assert.match(backfill, /activity_match_count = 1/);
assert.match(backfill, /actor_id = s\.sender_id/);
assert.match(backfill, /entity_type = 'notification'/);
assert.match(backfill, /entity_id = s\.notification_id/);
assert.match(backfill, /metadata = coalesce\(n\.metadata, '\{\}'::jsonb\)/);
console.log('PASS unambiguous historical announcement backfill and duplicate-mirror repair');
