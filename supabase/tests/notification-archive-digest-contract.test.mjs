import assert from 'node:assert/strict';
import fs from 'node:fs';

const migration = fs.readFileSync(
  new URL('../migrations/20261215100000_notification_archive_digest_preferences.sql', import.meta.url),
  'utf8',
).toLowerCase();

assert.match(migration, /add column if not exists archived_at timestamptz/);
assert.match(migration, /where archived_at is null/);
assert.match(migration, /create or replace function public\.blink_archive_notification\(p_notification_id uuid\)/);
assert.match(migration, /create or replace function public\.blink_restore_notification\(p_notification_id uuid\)/);
assert.match(migration, /v_user_id uuid := auth\.uid\(\)/);
assert.match(migration, /and user_id = v_user_id/);
assert.match(migration, /archived_at = coalesce\(archived_at, now\(\)\)/);
assert.match(migration, /set archived_at = null/);
assert.match(migration, /revoke all on function public\.blink_archive_notification\(uuid\) from public, anon/);
assert.match(migration, /grant execute on function public\.blink_archive_notification\(uuid\) to authenticated/);
assert.match(migration, /grant execute on function public\.blink_restore_notification\(uuid\) to authenticated/);
assert.match(migration, /digest_frequency text not null default 'off'/);
assert.match(migration, /digest_frequency in \('off', 'daily', 'weekly'\)/);
assert.match(migration, /digest_consent_at timestamptz/);
assert.match(migration, /delivery remains disabled/);
assert.doesNotMatch(migration, /net\.http_post|send-email|brevo|cron\.schedule/);
console.log('PASS notification archive ownership and digest consent contracts');

const service = fs.readFileSync(
  new URL('../../app/src/main/java/com/example/data/supabase/SupabaseService.kt', import.meta.url),
  'utf8',
);
assert.match(service, /suspend fun archiveNotification\(activityId: String\)/);
assert.match(service, /suspend fun restoreNotification\(activityId: String\)/);
assert.match(service, /rpc\/blink_archive_notification/);
assert.match(service, /rpc\/blink_restore_notification/);
assert.match(service, /archived_at=is\.null/);

const inbox = fs.readFileSync(
  new URL('../../app/src/main/java/com/example/ui/screens/ActivityScreen.kt', import.meta.url),
  'utf8',
);
assert.match(inbox, /Text\("Archive"/);
assert.match(inbox, /showSnackbar\([\s\S]*actionLabel = "Undo"/);
assert.match(inbox, /profileService\.restoreNotification\(item\.id\)/);
assert.match(inbox, /locallyArchivedIds/);
console.log('PASS Android notification archive, inbox filtering and undo contracts');
