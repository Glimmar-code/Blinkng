// Isolated PGlite integration test for the staged feed audience RLS guard.
// Uses synthetic accounts only; never connects to a hosted Supabase project.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { PGlite } from '@electric-sql/pglite';

const migration = readFileSync(
  new URL('../migrations/20261214120000_feed_post_audience_rls_guard.sql', import.meta.url),
  'utf8',
);
const db = new PGlite();
const ids = {
  author: '11111111-1111-4111-8111-111111111111',
  follower: '22222222-2222-4222-8222-222222222222',
  campusMate: '33333333-3333-4333-8333-333333333333',
  outsider: '44444444-4444-4444-8444-444444444444',
  blocked: '55555555-5555-4555-8555-555555555555',
};
const post = n => 'aaaaaaaa-aaaa-4aaa-8aaa-' + String(n).padStart(12, '0');

async function asUser(id) {
  await db.exec('reset role;');
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [id || '']);
  await db.exec('set role authenticated;');
}
async function visible(id) {
  return (await db.query('select id from public.feed_posts where id=$1', [id])).rows.length === 1;
}

try {
  await db.exec(`
    create role authenticated;
    create role anon;
    create role service_role;
    create schema auth;
    create schema private;
    create function private.is_blink_owner_id(p_id uuid) returns boolean
      language sql stable as $$ select false $$;
    create function auth.uid() returns uuid language sql stable
      as $$ select nullif(current_setting('request.jwt.claim.sub',true),'')::uuid $$;
    create table public.profiles (
      id uuid primary key,
      university text,
      faculty text
    );
    create table public.feed_posts (
      id uuid primary key,
      user_id uuid not null,
      is_active boolean not null default true,
      is_flagged boolean not null default false,
      is_reel boolean not null default false,
      video_url text,
      created_at timestamptz not null default now(),
      audience text
    );
    create table public.follows (follower_id uuid, following_id uuid);
    create table public.blocks (blocker_id uuid, blocked_id uuid);
    create table public.muted_users (user_id uuid, muted_id uuid);
    create table public.feed_preferences (user_id uuid, post_id uuid, preference text);
    create function public.get_feed_page(
      p_limit integer default 30,
      p_before timestamptz default null,
      p_before_id uuid default null,
      p_feed_type text default 'posts',
      p_user_id uuid default null
    ) returns setof public.feed_posts
      language sql stable security definer set search_path to ''
      as $$ select fp.* from public.feed_posts fp
            where auth.uid() is not null and fp.is_active = true
            order by fp.id limit greatest(1,least(coalesce(p_limit,30),60)) $$;
    alter table public.feed_posts enable row level security;
    grant select on public.feed_posts to authenticated;
    create policy feed_posts_select_active on public.feed_posts
      as permissive for select to authenticated
      using (is_active = true or user_id = auth.uid());
  `);
  await db.query(
    'insert into public.profiles(id,university,faculty) values ($1,$2,$3),($4,$5,$6),($7,$8,$9),($10,$11,$12),($13,$14,$15)',
    [ids.author,'FUTA','Engineering',
      ids.follower,'FUTA','Engineering',
      ids.campusMate,'FUTA','Science',
      ids.outsider,'UNILAG','Engineering',
      ids.blocked,'FUTA','Engineering'],
  );
  await db.query(
    'insert into public.feed_posts(id,user_id,audience) values ($1,$2,$3),($4,$2,$5),($6,$2,$7),($8,$2,$9),($10,$2,$11),($12,$2,$13),($14,$2,$15),($16,$2,$17)',
    [post(1),ids.author,'Everyone',
      post(2),'Followers',
      post(3),'Campus',
      post(4),'Only me',
      post(5),'private',
      post(6),'Unknown audience',
      post(7),'Faculty',
      post(8),'Everyone'],
  );
  await db.query('update public.feed_posts set is_active=false where id=$1',[post(8)]);
  await db.query('insert into public.follows(follower_id,following_id) values ($1,$2)',[ids.follower,ids.author]);
  await db.query('insert into public.blocks(blocker_id,blocked_id) values ($1,$2)',[ids.author,ids.blocked]);

  await db.exec(migration);

  await asUser(ids.follower);
  assert.equal(await visible(post(1)), true, 'Everyone posts remain visible');
  assert.equal(await visible(post(2)), true, 'Followers posts are visible to followers');
  assert.equal(await visible(post(3)), true, 'Campus posts are visible within the same university');
  assert.equal(await visible(post(4)), false, 'Only me is owner-only');
  assert.equal(await visible(post(5)), false, 'private is owner-only');
  assert.equal(await visible(post(6)), false, 'unknown audiences fail closed');
  assert.equal(await visible(post(7)), true, 'Faculty posts are visible to matching faculty');
  assert.equal(await visible(post(8)), false, 'inactive posts are hidden from non-owners');
  const legacyRpcRows = (await db.query(
    "select id from public.get_feed_page(60,null,null,'all',null)",
  )).rows.map(row => row.id);
  for (const hidden of [post(4),post(5),post(6)]) {
    assert.ok(!legacyRpcRows.includes(hidden),
      'SECURITY DEFINER get_feed_page must not bypass audience guard for ' + hidden);
  }

  await asUser(ids.campusMate);
  assert.equal(await visible(post(2)), false, 'non-followers cannot read Followers posts');
  assert.equal(await visible(post(3)), true, 'same-campus users can read Campus posts');
  assert.equal(await visible(post(7)), false, 'different faculties cannot read Faculty posts');

  await asUser(ids.outsider);
  assert.equal(await visible(post(3)), false, 'other campuses cannot read Campus posts');
  const outsiderRpcRows = (await db.query(
    "select id from public.get_feed_page(60,null,null,'all',null)",
  )).rows.map(row => row.id);
  assert.ok(!outsiderRpcRows.includes(post(3)),
    'SECURITY DEFINER get_feed_page must not bypass Campus restrictions');

  await asUser(ids.blocked);
  assert.equal(await visible(post(1)), false, 'either-direction blocks hide another author');

  await asUser(ids.author);
  for (const n of [1,2,3,4,5,6,7,8]) {
    assert.equal(await visible(post(n)), true, 'author retains access to own post ' + n);
  }

  await asUser(null);
  assert.equal((await db.query('select id from public.feed_posts')).rows.length, 0,
    'anonymous/no-identity reads fail closed');
  const grants = (await db.query(
    "select has_function_privilege('anon','public.blink_can_view_feed_post(uuid)','execute') as anon_exec, has_function_privilege('authenticated','public.blink_can_view_feed_post(uuid)','execute') as user_exec",
  )).rows[0];
  assert.deepEqual(grants,{anon_exec:false,user_exec:true},
    'visibility helper is callable only by authenticated users');
  console.log('PASS feed audience RLS PGlite integration: owner, Everyone, Followers, Campus, Faculty, blocks, inactive, unknown and anonymous');
} finally {
  await db.close();
}
