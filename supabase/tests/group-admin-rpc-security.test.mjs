import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { PGlite } from '@electric-sql/pglite';

const db = new PGlite();
const migration = fs.readFileSync(
  new URL('../migrations/20261225170000_harden_group_admin_role_and_ownership_rpcs.sql', import.meta.url),
  'utf8'
);

await db.exec(`
  create role authenticated nologin;
  create role anon nologin;
  create schema auth;
  create function auth.uid() returns uuid language sql stable as $uid$
    select nullif(current_setting('request.jwt.claim.sub',true),'')::uuid
  $uid$;
  grant usage on schema auth to authenticated,anon;
  grant execute on function auth.uid() to authenticated,anon;

  create table public.conversations(
    id uuid primary key,
    created_by uuid not null,
    is_group boolean not null default false
  );
  create table public.conversation_participants(
    conversation_id uuid not null references public.conversations(id),
    user_id uuid not null,
    role text not null,
    is_admin boolean not null default false,
    left_at timestamptz,
    joined_at timestamptz not null default now(),
    primary key(conversation_id,user_id)
  );
  create table public.conversation_events(
    id bigint generated always as identity primary key,
    conversation_id uuid not null,
    actor_id uuid not null,
    target_user_id uuid,
    event_type text not null,
    metadata jsonb,
    created_at timestamptz not null default now()
  );

  insert into public.conversations(id,created_by,is_group) values
    ('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','11111111-1111-4111-8111-111111111111',true),
    ('bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb','11111111-1111-4111-8111-111111111111',false);

  insert into public.conversation_participants(conversation_id,user_id,role,is_admin,left_at) values
    ('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','11111111-1111-4111-8111-111111111111','owner',true,null),
    ('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','22222222-2222-4222-8222-222222222222','admin',true,null),
    ('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','33333333-3333-4333-8333-333333333333','member',false,null),
    ('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','44444444-4444-4444-8444-444444444444','member',false,null),
    ('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','66666666-6666-4666-8666-666666666666','admin',true,now()),
    ('bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb','11111111-1111-4111-8111-111111111111','owner',true,null),
    ('bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb','44444444-4444-4444-8444-444444444444','member',false,null);
`);
await db.exec(migration);

async function asUser(userId, sql, role='authenticated') {
  await db.exec(`set role ${role}; select set_config('request.jwt.claim.sub','${userId}',false);`);
  try {
    return await db.query(sql);
  } finally {
    await db.exec("reset role; select set_config('request.jwt.claim.sub','',false);");
  }
}

async function expectRpcError(userId, sql, code) {
  let caught;
  try {
    await asUser(userId, sql);
  } catch (error) {
    caught = error;
  }
  assert.ok(caught, `Expected ${code} but RPC succeeded`);
  assert.match(String(caught.message), new RegExp(code));
}

after(async () => { await db.close(); });

test('non-members and departed admins cannot mutate group roles', async () => {
  await expectRpcError(
    '55555555-5555-4555-8555-555555555555',
    `select public.set_group_member_role('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','33333333-3333-4333-8333-333333333333','admin')`,
    'GROUP_ADMIN_REQUIRED'
  );
  await expectRpcError(
    '66666666-6666-4666-8666-666666666666',
    `select public.set_group_member_role('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','33333333-3333-4333-8333-333333333333','admin')`,
    'GROUP_ADMIN_REQUIRED'
  );
  const target = await db.query(`select role,is_admin from public.conversation_participants where conversation_id='aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa' and user_id='33333333-3333-4333-8333-333333333333'`);
  assert.equal(target.rows[0].role,'member');
  assert.equal(target.rows[0].is_admin,false);
});

test('admin powers remain scoped and owners retain exclusive admin-to-admin control', async () => {
  await expectRpcError(
    '22222222-2222-4222-8222-222222222222',
    `select public.set_group_member_role('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','11111111-1111-4111-8111-111111111111','member')`,
    'OWNER_ROLE_CANNOT_BE_CHANGED'
  );
  await asUser(
    '22222222-2222-4222-8222-222222222222',
    `select public.set_group_member_role('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','33333333-3333-4333-8333-333333333333','admin')`
  );
  await expectRpcError(
    '22222222-2222-4222-8222-222222222222',
    `select public.set_group_member_role('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','33333333-3333-4333-8333-333333333333','member')`,
    'OWNER_REQUIRED'
  );
  await asUser(
    '11111111-1111-4111-8111-111111111111',
    `select public.set_group_member_role('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','33333333-3333-4333-8333-333333333333','member')`
  );
  const target = await db.query(`select role,is_admin from public.conversation_participants where conversation_id='aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa' and user_id='33333333-3333-4333-8333-333333333333'`);
  assert.equal(target.rows[0].role,'member');
  assert.equal(target.rows[0].is_admin,false);
});

test('owner transfer is group-only, rejects self/inactive successors, and updates creator atomically', async () => {
  await expectRpcError(
    '22222222-2222-4222-8222-222222222222',
    `select public.transfer_group_ownership('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','44444444-4444-4444-8444-444444444444')`,
    'GROUP_OWNER_REQUIRED'
  );
  await expectRpcError(
    '11111111-1111-4111-8111-111111111111',
    `select public.transfer_group_ownership('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','66666666-6666-4666-8666-666666666666')`,
    'NEW_OWNER_MUST_BE_MEMBER'
  );
  await expectRpcError(
    '11111111-1111-4111-8111-111111111111',
    `select public.transfer_group_ownership('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','11111111-1111-4111-8111-111111111111')`,
    'INVALID_NEW_GROUP_OWNER'
  );
  await expectRpcError(
    '11111111-1111-4111-8111-111111111111',
    `select public.transfer_group_ownership('bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb','44444444-4444-4444-8444-444444444444')`,
    'GROUP_NOT_FOUND'
  );

  await asUser(
    '11111111-1111-4111-8111-111111111111',
    `select public.transfer_group_ownership('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','44444444-4444-4444-8444-444444444444')`
  );
  const group = await db.query(`select created_by from public.conversations where id='aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'`);
  assert.equal(group.rows[0].created_by,'44444444-4444-4444-8444-444444444444');
  const members = await db.query(`select user_id,role,is_admin from public.conversation_participants where conversation_id='aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa' and user_id in ('11111111-1111-4111-8111-111111111111','44444444-4444-4444-8444-444444444444') order by user_id`);
  const previousOwner = members.rows.find(row=>row.user_id==='11111111-1111-4111-8111-111111111111');
  const newOwner = members.rows.find(row=>row.user_id==='44444444-4444-4444-8444-444444444444');
  assert.equal(previousOwner.role,'admin');
  assert.equal(previousOwner.is_admin,true);
  assert.equal(newOwner.role,'owner');
  assert.equal(newOwner.is_admin,true);
  const events=await db.query(`select count(*)::integer as n from public.conversation_events where event_type='ownership_transferred'`);
  assert.equal(events.rows[0].n,1);
});

test('anonymous role changes and ownership transfers are not executable', async () => {
  for (const sql of [
    `select public.set_group_member_role('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','33333333-3333-4333-8333-333333333333','admin')`,
    `select public.transfer_group_ownership('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','44444444-4444-4444-8444-444444444444')`
  ]) {
    let caught;
    try { await asUser('11111111-1111-4111-8111-111111111111',sql,'anon'); }
    catch(error) { caught=error; }
    assert.ok(caught, 'anon must not execute group admin RPCs');
    assert.match(String(caught.message),/permission denied/i);
  }
});
