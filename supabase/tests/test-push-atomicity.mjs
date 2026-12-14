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

  // Source-level contract: these are the same PostgREST filters used in each
  // dispatcher; no unconditional upsert may silently override a newer claim.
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
  assert.match(deviceMigration, /create table if not exists public\.notification_push_device_dispatches/);
  assert.match(deviceMigration, /token_hash text not null check \(token_hash ~ '\^\[0-9a-f\]\{64\}\
} finally {
  await db.close();
}
\)/);
  assert.match(deviceMigration, /'sending', 'sent', 'failed', 'invalid'/);
  assert.match(deviceMigration, /revoke all on table public\.notification_push_device_dispatches from public, anon, authenticated/);
  assert.match(deviceMigration, /grant all on table public\.notification_push_device_dispatches to service_role/);
  assert.doesNotMatch(deviceMigration, /fcm_token|device_token|raw_token/);

  assert.match(activitySource, /tokenFingerprint\(token\)/,
    'each registered token must receive a stable one-way ledger fingerprint');
  assert.match(activitySource, /claimDeviceDispatch\(admin, notificationId, tokenHash\)/,
    'a device must be claimed before calling FCM');
  assert.match(activitySource, /finishDeviceDispatch\(admin, notificationId, tokenHash, "sent"\)/,
    'successful devices must be durably settled');
  assert.match(activitySource, /finishDeviceDispatch\(admin, notificationId, tokenHash, "failed"/,
    'transient device failures must remain retryable');
  assert.match(activitySource, /finishDeviceDispatch\(admin, notificationId, tokenHash, "invalid"/,
    'unregistered tokens must be retired');
  assert.match(activitySource, /const allSettled = failed === 0/);
  assert.match(activitySource, /failed > 0 \? 503 : 200/,
    'partial device delivery must return a retryable response');
  assert.match(activitySource, /\.eq\("token_hash", tokenHash\)/,
    'device state writes must be scoped to the exact token fingerprint');

  assert.match(channelWorkerSource, /const fullySettled = output\.ok === true && Number\(output\.failed \?\? 0\) === 0/);
  assert.match(channelWorkerSource, /if \(fullySettled && delivered\) stats\.delivered\+\+/,
    'worker must not count partial success as a completed notification');
  assert.match(channelWorkerSource, /else if \(fullySettled\) stats\.settled\+\+/);
  console.log('PASS three SQL delivery ledgers: atomic claims, unique initial inserts and matching TypeScript filters');
} finally {
  await db.close();
}
