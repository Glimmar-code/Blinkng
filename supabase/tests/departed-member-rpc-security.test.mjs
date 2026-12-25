import test from 'node:test';
import assert from 'node:assert/strict';
import { PGlite } from '@electric-sql/pglite';
import fs from 'node:fs';

const migration = fs.readFileSync(
  new URL('../migrations/20261225150000_secure_departed_member_message_rpcs.sql', import.meta.url),
  'utf8',
);

test('departed members cannot read unread DMs or acknowledge delivery via privileged RPCs', async () => {
  const db = new PGlite();
  try {
    await db.exec(`
      create role anon;
      create role authenticated;
      create schema auth;
      create function auth.uid() returns uuid language sql stable as
        $$ select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid $$;

      create table public.profiles(
        id uuid primary key, username text, handle text, full_name text, avatar_url text
      );
      create table public.conversations(
        id uuid primary key, is_group boolean not null default false
      );
      create table public.conversation_participants(
        conversation_id uuid not null, user_id uuid not null,
        left_at timestamptz, last_read_at timestamptz,
        primary key(conversation_id,user_id)
      );
      create table public.messages(
        id uuid primary key, conversation_id uuid not null, sender_id uuid not null,
        content text not null, created_at timestamptz not null default now(),
        is_read boolean default false, read_at timestamptz, delivered_at timestamptz,
        deleted_for_everyone boolean default false
      );
      create table public.conversation_user_state(
        conversation_id uuid not null, user_id uuid not null,
        is_muted boolean not null default false, muted_until timestamptz
      );
      create table public.notifications(
        user_id uuid not null, actor_id uuid not null, is_read boolean default false, text text
      );

      insert into public.profiles(id,username,full_name) values
        ('11111111-1111-4111-8111-111111111111','alice','Alice'),
        ('22222222-2222-4222-8222-222222222222','departed','Departed'),
        ('33333333-3333-4333-8333-333333333333','active','Active');

      insert into public.conversations(id,is_group) values
        ('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',false),
        ('bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb',false);

      insert into public.conversation_participants(conversation_id,user_id,left_at) values
        ('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','11111111-1111-4111-8111-111111111111',null),
        ('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','22222222-2222-4222-8222-222222222222',now()),
        ('bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb','11111111-1111-4111-8111-111111111111',null),
        ('bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb','33333333-3333-4333-8333-333333333333',null);

      insert into public.messages(id,conversation_id,sender_id,content) values
        ('aaaaaaaa-1111-4111-8111-aaaaaaaaaaaa','aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','11111111-1111-4111-8111-111111111111','Secret after departure'),
        ('bbbbbbbb-2222-4222-8222-bbbbbbbbbbbb','bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb','11111111-1111-4111-8111-111111111111','Active recipient message');
      insert into public.notifications(user_id,actor_id,is_read,text) values
        ('22222222-2222-4222-8222-222222222222','11111111-1111-4111-8111-111111111111',false,'Alice sent you a message'),
        ('33333333-3333-4333-8333-333333333333','11111111-1111-4111-8111-111111111111',false,'Alice sent you a message');
    `);

    await db.exec(migration);

    await db.exec("set role authenticated");
    await db.exec("select set_config('request.jwt.claim.sub','22222222-2222-4222-8222-222222222222',false)");

    const oldUnread = await db.query(
      'select message_id from public.get_my_unread_message_notifications(20)'
    );
    assert.equal(oldUnread.rows.length, 0, 'Legacy one-argument unread RPC rejects departed members');

    const pagedUnread = await db.query(
      'select message_id from public.get_my_unread_message_notifications(null::timestamptz,null::uuid,20)'
    );
    assert.equal(pagedUnread.rows.length, 0, 'Keyset unread RPC rejects departed members');

    const departedAck = await db.query(
      "select public.ack_message_delivered('aaaaaaaa-1111-4111-8111-aaaaaaaaaaaa') as ok"
    );
    assert.equal(departedAck.rows[0].ok, false, 'Departed user cannot acknowledge message delivery');

    const departedRead = await db.query(
      "select public.mark_conversation_read('alice') as changed"
    );
    assert.equal(Number(departedRead.rows[0].changed), 0, 'Departed user cannot mark direct messages as read');

    // Inspect the stored rows as the fixture owner; authenticated users only
    // receive the security-definer RPC surface in this test schema.
    await db.exec('reset role');
    const secretState = await db.query(
      "select is_read,delivered_at,read_at from public.messages where id='aaaaaaaa-1111-4111-8111-aaaaaaaaaaaa'"
    );
    assert.equal(secretState.rows[0].is_read, false);
    assert.equal(secretState.rows[0].delivered_at, null);
    assert.equal(secretState.rows[0].read_at, null);

    await db.exec("set role authenticated");
    await db.exec("select set_config('request.jwt.claim.sub','33333333-3333-4333-8333-333333333333',false)");

    const activeUnread = await db.query(
      'select message_id from public.get_my_unread_message_notifications(20)'
    );
    assert.equal(activeUnread.rows.length, 1, 'Active participant retains legacy unread recovery');

    const activePagedUnread = await db.query(
      'select message_id from public.get_my_unread_message_notifications(null::timestamptz,null::uuid,20)'
    );
    assert.equal(activePagedUnread.rows.length, 1, 'Active participant retains keyset unread recovery');

    const activeAck = await db.query(
      "select public.ack_message_delivered('bbbbbbbb-2222-4222-8222-bbbbbbbbbbbb') as ok"
    );
    assert.equal(activeAck.rows[0].ok, true, 'Active participant retains delivery acknowledgement');

    const activeRead = await db.query(
      "select public.mark_conversation_read('alice') as changed"
    );
    assert.equal(Number(activeRead.rows[0].changed), 1, 'Active participant can mark a direct message as read');

    await db.exec('reset role');
    const activeState = await db.query(
      "select is_read,delivered_at,read_at from public.messages where id='bbbbbbbb-2222-4222-8222-bbbbbbbbbbbb'"
    );
    assert.equal(activeState.rows[0].is_read, true);
    assert.ok(activeState.rows[0].delivered_at);
    assert.ok(activeState.rows[0].read_at);

    const notificationState = await db.query(
      "select is_read from public.notifications where user_id='33333333-3333-4333-8333-333333333333'"
    );
    assert.equal(notificationState.rows[0].is_read, true);
  } finally {
    await db.close();
  }
});

test('all hardened RPCs retain explicit authenticated-only execute grants', () => {
  const normalized = migration.toLowerCase();
  for (const signature of [
    'public.get_my_unread_message_notifications(integer)',
    'public.get_my_unread_message_notifications(timestamptz, uuid, integer)',
    'public.ack_message_delivered(uuid)',
    'public.mark_conversation_read(text)',
  ]) {
    assert.ok(
      normalized.includes(`revoke all on function ${signature}`),
      `missing PUBLIC/anon revoke for ${signature}`,
    );
    assert.ok(
      normalized.includes(`grant execute on function ${signature}`),
      `missing explicit authenticated grant for ${signature}`,
    );
  }
  assert.match(normalized, /cp\.left_at is null/);
  assert.match(normalized, /mine\.left_at is null/);
  assert.match(normalized, /theirs\.left_at is null/);
});
