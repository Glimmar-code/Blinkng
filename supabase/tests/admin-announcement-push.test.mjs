import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';

const migration = fs.readFileSync(
  new URL('../migrations/20261225120000_fix_admin_announcement_push_delivery.sql', import.meta.url),
  'utf8'
).toLowerCase();
const sender = fs.readFileSync(
  new URL('../functions/send-activity-notification/index.ts', import.meta.url),
  'utf8'
);
const draft = fs.readFileSync(
  new URL('../../shared/src/main/kotlin/com/blinkng/shared/notification/BlinkAdminAnnouncementDraft.kt', import.meta.url),
  'utf8'
);

test('admin announcement rows use the authenticated admin as their push actor', () => {
  assert.match(migration, /select\s+r\.id,\s*v_actor,\s*'system'/);
  assert.match(migration, /'kind',\s*'blink_admin_announcement'/);
});

test('admin announcements use the admin preference category and branded push copy', () => {
  assert.match(sender, /metadata\.kind === "blink_admin_announcement"\) return "admin"/);
  assert.match(sender, /"BLINK Official Announcement"/);
  assert.match(sender, /const pushBody = isAdminAnnouncement\s*\? action/);
  assert.match(sender, /type === "admin".*\? "HIGH"/);
});

test('admin composer defaults to in-app plus phone notification delivery', () => {
  assert.match(draft, /delivery: BlinkAnnouncementDelivery = BlinkAnnouncementDelivery\.BOTH/);
  assert.match(draft, /delivery == BlinkAnnouncementDelivery\.BOTH && !sendLater/);
});
