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

const fcmService = fs.readFileSync(
  new URL('../../app/src/main/java/com/example/notification/BlinkFirebaseMessagingService.kt', import.meta.url),
  'utf8',
);
assert.match(fcmService, /BlinkNotificationType\.ADMIN,[\s\S]*?BlinkNotificationType\.SYSTEM/);
assert.match(fcmService, /showAnnouncementNotification\([\s\S]*?notificationId = notificationId/);
const helper = fs.readFileSync(
  new URL('../../app/src/main/java/com/example/notification/BlinkNotificationHelper.kt', import.meta.url),
  'utf8',
);
assert.match(helper, /ACTION_OPEN_ANNOUNCEMENT/);
assert.match(helper, /EXTRA_NOTIFICATION_ID/);
assert.match(helper, /buildAnnouncementPendingIntent\(context, safeId\)/);
const mainActivity = fs.readFileSync(
  new URL('../../app/src/main/java/com/example/MainActivity.kt', import.meta.url),
  'utf8',
);
assert.match(mainActivity, /ACTION_OPEN_ANNOUNCEMENT[\s\S]*?pendingActivityNotificationId = notificationId/);
assert.match(mainActivity, /openNotificationId = initialActivityNotificationId/);
const activityScreen = fs.readFileSync(
  new URL('../../app/src/main/java/com/example/ui/screens/ActivityScreen.kt', import.meta.url),
  'utf8',
);
assert.match(activityScreen, /LaunchedEffect\(openNotificationId, timelineActivities, adminMessageLoading\)/);
assert.match(activityScreen, /if \(adminMessageLoading\) return@LaunchedEffect/);
assert.match(activityScreen, /item\.id\.removePrefix\("notification:"\) == requestedId/);
assert.match(edge, /\["mention", "comment", "reply", "admin", "security"\]\.includes\(type\)/);
console.log('PASS announcement push tap-through, recipient inbox selection and Android priority contracts');
const draft = fs.readFileSync(
  new URL('../../shared/src/main/kotlin/com/blinkng/shared/notification/BlinkAdminAnnouncementDraft.kt', import.meta.url),
  'utf8',
);
assert.match(draft, /delivery: BlinkAnnouncementDelivery = BlinkAnnouncementDelivery\.BOTH/);
assert.match(draft, /delivery == BlinkAnnouncementDelivery\.BOTH && !sendLater/);
const androidComposer = fs.readFileSync(
  new URL('../../app/src/main/java/com/example/ui/screens/BlinkAdminAnnouncementManagerScreen.kt', import.meta.url),
  'utf8',
);
assert.match(androidComposer, /mutableStateOf\(BlinkAnnouncementDelivery\.BOTH\)/);
assert.match(androidComposer, /service\.sendAnnouncement\(/);
const desktopComposer = fs.readFileSync(
  new URL('../../desktopApp/src/main/kotlin/com/blinkng/desktop/ui/DesktopAdminAnnouncementManager.kt', import.meta.url),
  'utf8',
);
assert.match(desktopComposer, /mutableStateOf\(BlinkAnnouncementDelivery\.BOTH\)/);
assert.match(desktopComposer, /actions\.adminSendAnnouncement\(/);
assert.ok(desktopComposer.includes('Text("Channel: ${delivery.label}")'));
console.log('PASS Android and Windows combined in-app + eligible-phone announcement composer contracts');
