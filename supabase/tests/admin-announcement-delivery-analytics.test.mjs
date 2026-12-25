import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { PGlite } from '@electric-sql/pglite';

const migration = fs.readFileSync(
  new URL('../migrations/20261225135000_admin_announcement_delivery_analytics.sql', import.meta.url),
  'utf8'
).toLowerCase();

test('announcement analytics are gated by server-side admin authorization', () => {
  assert.match(migration, /security definer/);
  assert.match(migration, /set search_path = ''/);
  assert.match(migration, /private\.require_blink_admin\(\)/);
  assert.match(migration, /revoke all on function public\.admin_announcement_delivery_analytics\(integer\)\s+from public, anon/);
  assert.match(migration, /grant execute on function public\.admin_announcement_delivery_analytics\(integer\)\s+to authenticated/);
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
const desktopService = fs.readFileSync(
  new URL('../../desktopApp/src/main/kotlin/com/blinkng/desktop/data/DesktopRpcActions.kt', import.meta.url),
  'utf8'
);
const desktopScreen = fs.readFileSync(
  new URL('../../desktopApp/src/main/kotlin/com/blinkng/desktop/ui/DesktopAdminAnnouncementManager.kt', import.meta.url),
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
  assert.match(desktopService, /admin_announcement_delivery_analytics/);
  assert.match(desktopScreen, /Recent delivery analytics/);
  assert.match(desktopScreen, /notification_tracking_available/);
  assert.match(desktopScreen, /not a confirmed handset receipt/i);
});


test('announcement analytics executes with admin authorization and returns accurate aggregates', async () => {
  const db = new PGlite();
  try {
    await db.exec(`
      create role anon;
      create role authenticated;
      create schema auth;
      create schema private;
      create function auth.uid() returns uuid language sql stable as
        $$ select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid $$;
      create table private.admin_roles(user_id uuid primary key, role text not null);
      create function private.require_blink_admin() returns uuid
      language plpgsql stable security definer set search_path = ''
      as $$
      declare v_actor uuid := auth.uid();
      begin
        if v_actor is null or not exists (
          select 1 from private.admin_roles
          where user_id = v_actor and role in ('owner','admin')
        ) then raise exception 'BLINK_ADMIN_REQUIRED'; end if;
        return v_actor;
      end;
      $$;
      create table private.admin_announcements(
        id uuid primary key, message text not null, created_at timestamptz not null,
        delivered_count integer not null default 0
      );
      create table public.notifications(
        id uuid primary key, target_type text, target_id uuid, metadata jsonb not null default '{}',
        is_read boolean not null default false, read_at timestamptz, created_at timestamptz not null
      );
      create table public.notification_push_dispatches(
        notification_id uuid primary key, status text not null
          check(status in ('sending','sent','failed')), updated_at timestamptz not null default now()
      );
      insert into private.admin_roles(user_id,role)
      values('11111111-1111-4111-8111-111111111111','admin');
      insert into private.admin_announcements(id,message,created_at,delivered_count) values
        ('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','Current announcement',now()-interval '1 day',3),
        ('bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb','Legacy announcement',now()-interval '2 days',8);
      insert into public.notifications(id,target_type,target_id,metadata,is_read,read_at,created_at) values
        ('aaaaaaaa-0001-4000-8000-000000000001','announcement','aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','{}',true,now(),now()),
        ('aaaaaaaa-0002-4000-8000-000000000002','announcement','aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','{}',false,null,now()),
        ('aaaaaaaa-0003-4000-8000-000000000003','announcement','aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','{}',false,null,now());
      insert into public.notification_push_dispatches(notification_id,status) values
        ('aaaaaaaa-0001-4000-8000-000000000001','sent'),
        ('aaaaaaaa-0002-4000-8000-000000000002','failed');
    `);
    await db.exec(migration);
    await db.exec("select set_config('request.jwt.claim.sub','11111111-1111-4111-8111-111111111111',false)");
    await db.exec('set role authenticated');
    const aggregate = await db.query(`
      select
        (public.admin_announcement_delivery_analytics(20)->0->>'recipient_count')::bigint as recipient_count,
        (public.admin_announcement_delivery_analytics(20)->0->>'linked_notification_count')::bigint as linked_count,
        (public.admin_announcement_delivery_analytics(20)->0->>'read_count')::bigint as read_count,
        (public.admin_announcement_delivery_analytics(20)->0->>'unread_count')::bigint as unread_count,
        (public.admin_announcement_delivery_analytics(20)->0->>'push_complete_count')::bigint as push_complete,
        (public.admin_announcement_delivery_analytics(20)->0->>'push_failed_count')::bigint as push_failed,
        (public.admin_announcement_delivery_analytics(20)->0->>'push_untracked_count')::bigint as push_untracked,
        (public.admin_announcement_delivery_analytics(20)->1->>'recipient_count')::bigint as legacy_recipient_count,
        (public.admin_announcement_delivery_analytics(20)->1->>'notification_tracking_available')::boolean as legacy_tracking,
        jsonb_array_length(public.admin_announcement_delivery_analytics(1)) as limited_rows
    `);
    const actual = Object.fromEntries(Object.entries(aggregate.rows[0]).map(([key, value]) => [
      key, typeof value === 'bigint' ? Number(value) : value
    ]));
    assert.deepEqual(actual, {
      recipient_count: 3,
      linked_count: 3,
      read_count: 1,
      unread_count: 2,
      push_complete: 1,
      push_failed: 1,
      push_untracked: 1,
      legacy_recipient_count: 8,
      legacy_tracking: false,
      limited_rows: 1,
    });
    await db.exec('reset role');
    const grants = await db.query(`
      select
        has_function_privilege('anon','public.admin_announcement_delivery_analytics(integer)','EXECUTE') as anon_execute,
        has_function_privilege('authenticated','public.admin_announcement_delivery_analytics(integer)','EXECUTE') as authenticated_execute
    `);
    assert.equal(grants.rows[0].anon_execute, false);
    assert.equal(grants.rows[0].authenticated_execute, true);
    await db.exec("select set_config('request.jwt.claim.sub','22222222-2222-4222-8222-222222222222',false)");
    await db.exec('set role authenticated');
    await assert.rejects(
      db.query('select public.admin_announcement_delivery_analytics(20)'),
      /BLINK_ADMIN_REQUIRED/,
    );
  } finally {
    await db.close();
  }
});
