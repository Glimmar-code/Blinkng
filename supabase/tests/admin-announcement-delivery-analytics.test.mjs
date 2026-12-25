import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';

const migration = fs.readFileSync(
  new URL('../migrations/20261225135000_admin_announcement_delivery_analytics.sql', import.meta.url),
  'utf8'
).toLowerCase();

test('announcement analytics are gated by server-side admin authorization', () => {
  assert.match(migration, /security definer/);
  assert.match(migration, /set search_path = ''/);
  assert.match(migration, /private\.require_blink_admin\(\)/);
  assert.match(migration, /revoke all on function public\.admin_announcement_delivery_analytics\(integer\)\s+from public, anon/);
  assert.match(migration, /grant execute on function public\.admin_announcement_delivery_analytics\(integer\)\s+to authenticated, service_role/);
});

test('analytics aggregate notification read and push dispatch states without returning recipients', () => {
  for (const field of [
    'recipient_count',
    'linked_notification_count',
    'read_count',
    'unread_count',
    'push_complete_count',
    'push_failed_count',
    'push_pending_count',
    'push_untracked_count'
  ]) assert.ok(migration.includes(field), `missing aggregate field: ${field}`);

  assert.match(migration, /notification_push_dispatches/);
  assert.match(migration, /n\.target_type = 'announcement'/);
  assert.match(migration, /blink_admin_announcement/);
  assert.ok(!migration.includes('recipient_email'));
  assert.ok(!migration.includes('device_token'));
  assert.ok(!migration.includes('last_error'));
  assert.ok(!migration.includes('user_id'));
});

test('analytics response is bounded and does not invent legacy read/push data', () => {
  assert.match(migration, /limit greatest\(1, least\(coalesce\(p_limit, 20\), 50\)\)/);
  assert.match(migration, /notification_tracking_available/);
  assert.match(migration, /greatest\(a\.delivered_count::bigint, count\(n\.id\)\)/);
});

const service = fs.readFileSync(
  new URL('../../app/src/main/java/com/example/data/supabase/AdminSupabaseService.kt', import.meta.url),
  'utf8'
);
const screen = fs.readFileSync(
  new URL('../../app/src/main/java/com/example/ui/screens/BlinkAdminAnnouncementManagerScreen.kt', import.meta.url),
  'utf8'
);

test('admin announcement manager loads and displays server-backed aggregate analytics', () => {
  assert.match(service, /admin_announcement_delivery_analytics/);
  assert.match(service, /notificationTrackingAvailable = row\.optBoolean/);
  assert.match(screen, /fetchAnnouncementDeliveryAnalytics/);
  assert.match(screen, /Recent delivery analytics/);
  assert.match(screen, /Recipients recorded:/);
  assert.match(screen, /Read:/);
  assert.match(screen, /Push processing/);
  assert.match(screen, /Legacy record:/);
  assert.match(screen, /not a confirmed handset receipt/i);
});
