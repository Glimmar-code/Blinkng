import assert from 'node:assert/strict';
import fs from 'node:fs';
import { PGlite } from '@electric-sql/pglite';

const now = '2026-10-27T10:00:00.000Z';
const next = '2026-10-27T10:00:00.555Z';
const db = new PGlite();
try {
  await db.exec(`
    create table activity_push (notification_id text primary key, status text not null, updated_at timestamptz not null);
    create table message_push (message_id text primary key, status text not null, updated_at timestamptz not null);
    create table call_push (call_id text not null, event text not null, target_user_id text not null,
      status text not null, updated_at timestamptz not null, primary key(call_id,event,target_user_id));
  `);
  const cases = [
    { table: 'activity_push', column: 'notification_id', keys: ["'n'"] },
    { table: 'message_push', column: 'message_id', keys: ["'m'"] },
    { table: 'call_push', column: 'call_id,event,target_user_id', keys: ["'c'","'invite'","'u'"] },
  ];
  for (const { table, column, keys } of cases) {
    const cols = column.split(',');
    await db.exec(`insert into ${table}(${column},status,updated_at)
      values (${keys.join(',')},'failed','${now}')`);
    const condition = cols.map((x,i)=>`${x}=${keys[i]}`).join(' and ');
    const claim = `update ${table} set status='sending',updated_at='${next}'
      where ${condition} and status='failed' and updated_at='${now}'
      returning status`;
    const winner = await db.query(claim);
    const loser = await db.query(claim);
    assert.equal(winner.rows.length, 1, `${table} must acquire original claim`);
    assert.equal(loser.rows.length, 0, `${table} must deny stale double claim`);
    await assert.rejects(db.exec(`insert into ${table}(${column},status,updated_at)
      values (${keys.join(',')},'sending','${next}')`),
      /duplicate key|unique constraint/i, `${table} must reject double first claim`);
  }

  const activitySource = fs.readFileSync(
    new URL('../functions/send-activity-notification/index.ts', import.meta.url), 'utf8',
  );
  const activityClaimPosition = activitySource.indexOf('const claim = await claimDispatch(admin, notificationId)');
  const firebaseMissingPosition = activitySource.indexOf('if (!firebaseJson)');
  assert.ok(activityClaimPosition >= 0 && firebaseMissingPosition > activityClaimPosition,
    'missing Firebase credentials must be handled after a durable dispatch claim');
  assert.match(activitySource,
    /finishDispatch\(admin, notificationId, claim\.tracked, false, "firebase_service_account_missing"\)/,
    'missing Firebase credentials must mark the dispatch failed so retry backoff applies');

  const channelWorkerSource = fs.readFileSync(
    new URL('../functions/blink-channel-push-worker/index.ts', import.meta.url), 'utf8',
  );
  const rewardDrainPosition = channelWorkerSource.indexOf('process_message_rank_reward_outbox');
  const channelClaimPosition = channelWorkerSource.indexOf('blink_claim_channel_push_notifications');
  assert.ok(rewardDrainPosition >= 0 && rewardDrainPosition < channelClaimPosition,
    'the minute worker must drain message Rank Point rewards independently before channel push work');

  for (const name of ['send-activity-notification','send-push-notification','send-call-notification']) {
    const src = fs.readFileSync(new URL(`../functions/${name}/index.ts`, import.meta.url),'utf8');
    assert.match(src, /\.eq\("updated_at", (existing|prior)\.updated_at\)/,
      `${name} must CAS the previously read timestamp`);
    assert.match(src, /\.eq\("status", (existing|prior)\.status\)/,
      `${name} must CAS the previous claim state`);
    assert.ok(!/from\("(notification|call)_push_dispatches"\)\.upsert\(/.test(src),
      `${name} must not use unconditional upsert for push claims`);
  }

  const deviceMigration = fs.readFileSync(
    new URL('../migrations/20261214190000_notification_device_dispatch_ledger.sql', import.meta.url), 'utf8',
  ).toLowerCase();
  assert.ok(deviceMigration.includes('create table if not exists public.notification_push_device_dispatches'));
  assert.ok(deviceMigration.includes("token_hash text not null check (token_hash ~ '^[0-9a-f]{64}$')"));
  assert.ok(deviceMigration.includes("'sending', 'sent', 'failed', 'invalid'"));
  assert.ok(deviceMigration.includes('revoke all on table public.notification_push_device_dispatches from public, anon, authenticated'));
  assert.ok(deviceMigration.includes('grant all on table public.notification_push_device_dispatches to service_role'));
  assert.doesNotMatch(deviceMigration, /fcm_token|device_token|raw_token/);

  assert.match(activitySource, /tokenFingerprint\(token\)/);
  assert.match(activitySource, /claimDeviceDispatch\(admin, notificationId, tokenHash\)/);
  assert.match(activitySource, /finishDeviceDispatch\(admin, notificationId, tokenHash, "sent"\)/);
  assert.match(activitySource, /finishDeviceDispatch\(admin, notificationId, tokenHash, "failed"/);
  assert.match(activitySource, /finishDeviceDispatch\(admin, notificationId, tokenHash, "invalid"/);
  assert.match(activitySource, /const allSettled = failed === 0/);
  assert.match(activitySource, /failed > 0 \? 503 : 200/);
  assert.match(activitySource, /\.eq\("token_hash", tokenHash\)/);

  assert.match(channelWorkerSource, /const fullySettled = output\.ok === true && Number\(output\.failed \?\? 0\) === 0/);
  assert.ok(channelWorkerSource.includes('else if (fullySettled && delivered) stats.delivered++'));
  assert.match(channelWorkerSource, /else if \(fullySettled\) stats\.settled\+\+/);
  const retryMigration = fs.readFileSync(
    new URL('../migrations/20261214193000_activity_push_retry_worker.sql', import.meta.url), 'utf8',
  ).toLowerCase();
  assert.ok(retryMigration.includes('create or replace function public.blink_claim_failed_activity_push_notifications'));
  assert.ok(retryMigration.includes("d.status = 'failed'"));
  assert.ok(retryMigration.includes("d.status = 'sending'"));
  assert.ok(retryMigration.includes("n.created_at >= now() - interval '7 days'"));
  assert.ok(retryMigration.includes("d.attempts < 8"));
  assert.ok(retryMigration.includes("coalesce(n.metadata->>'kind', '') not in ('blink_channel_update', 'blink_contest_launch')"));
  assert.ok(retryMigration.includes("coalesce(n.text, '') ilike '% sent you a message%'"));
  assert.ok(retryMigration.includes('grant execute on function public.blink_claim_failed_activity_push_notifications(integer) to service_role'));
  assert.ok(retryMigration.includes('not exists(select 1 from public.blink_claim_failed_activity_push_notifications(1))'));

  assert.ok(activitySource.indexOf('const claim = await claimDispatch(admin, notificationId)') <
    activitySource.indexOf('admin.rpc("notification_push_allowed"'),
    'the parent dispatch must be claimed before preference checks so dependency failures are retryable');
  assert.ok(activitySource.includes('finishDispatch(admin, notificationId, claim.tracked, false, "notification_preferences_unavailable")'));
  assert.ok(activitySource.includes('finishDispatch(admin, notificationId, claim.tracked, true, "recipient_preferences")'));
  assert.ok(channelWorkerSource.includes('"blink_claim_channel_push_notifications"'));
  assert.ok(channelWorkerSource.includes('"blink_claim_failed_activity_push_notifications"'));
  assert.ok(channelWorkerSource.includes('"recipient_has_no_push_token"'));
  assert.ok(activitySource.includes('Server retry is not backed by a failed verified dispatch'));
  assert.ok(activitySource.includes('priorDispatch.status === "failed" || staleSending'));
  assert.ok(channelWorkerSource.includes('blink_claim_failed_activity_push_notifications'));
  assert.ok(channelWorkerSource.includes('const pending = [...channelBacklog.data, ...activityBacklog.data]'));
  console.log('PASS dispatch atomicity and per-device push ledger source contracts');
} finally {
  await db.close();
}
