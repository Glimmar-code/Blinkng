// Isolated PGlite integration test for engagement/poll audience guards.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { PGlite } from '@electric-sql/pglite';

const migration = readFileSync(
  new URL('../migrations/20261214190000_guard_engagement_side_table_audience.sql', import.meta.url),
  'utf8',
);
const db = new PGlite();
const author = '11111111-1111-4111-8111-111111111111';
const follower = '22222222-2222-4222-8222-222222222222';
const outsider = '33333333-3333-4333-8333-333333333333';
const publicPost = 'aaaaaaaa-aaaa-4aaa-8aaa-000000000001';
const followersPost = 'aaaaaaaa-aaaa-4aaa-8aaa-000000000002';
const publicPoll = 'cccccccc-cccc-4ccc-8ccc-000000000001';
const privatePoll = 'cccccccc-cccc-4ccc-8ccc-000000000002';

async function asUser(id) {
  await db.exec('reset role;');
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [id]);
  await db.exec('set role authenticated;');
}
async function count(table) {
  return Number((await db.query('select count(*)::int as n from public.' + table)).rows[0].n);
}

try {
  await db.exec(`
    create role authenticated;
    create schema auth;
    create function auth.uid() returns uuid language sql stable
      as $$ select nullif(current_setting('request.jwt.claim.sub',true),'')::uuid $$;
    create table public.feed_posts(id uuid primary key,user_id uuid not null,audience text not null);
    create function public.blink_can_view_feed_post(p_post_id uuid)
    returns boolean language sql stable security definer set search_path to ''
    as $$ select exists (
      select 1 from public.feed_posts fp where fp.id=p_post_id and
      (fp.user_id=auth.uid() or fp.audience='Everyone' or
       (fp.audience='Followers' and auth.uid()='22222222-2222-4222-8222-222222222222'::uuid))
    ) $$;
    create table public.post_likes(id uuid primary key,post_id uuid,user_id uuid);
    create table public.post_reposts(id uuid primary key,post_id uuid,user_id uuid);
    create table public.post_bookmarks(id uuid primary key,post_id uuid,user_id uuid);
    create table public.post_shares(id uuid primary key,post_id uuid,user_id uuid);
    create table public.post_views(id uuid primary key,post_id uuid,viewer_id uuid);
    create table public.polls(id uuid primary key,post_id uuid);
    create table public.poll_options(id uuid primary key,poll_id uuid);
    create table public.poll_votes(id uuid primary key,poll_id uuid,user_id uuid);
    create table public.comments(id uuid primary key,post_id uuid);
    create table public.comment_replies(id uuid primary key,comment_id uuid);
    create table public.comment_likes(id uuid primary key,comment_id uuid,user_id uuid);
    grant select on public.comments to authenticated;
    ${[
      'post_likes','post_reposts','post_bookmarks','post_shares','post_views',
      'polls','poll_options','poll_votes','comment_replies','comment_likes'
    ].map(t => `alter table public.${t} enable row level security;
      grant select on public.${t} to authenticated;
      create policy ${t}_legacy_select on public.${t} for select to authenticated using (true);`).join('\n')}
    insert into public.feed_posts values
      ('aaaaaaaa-aaaa-4aaa-8aaa-000000000001','11111111-1111-4111-8111-111111111111','Everyone'),
      ('aaaaaaaa-aaaa-4aaa-8aaa-000000000002','11111111-1111-4111-8111-111111111111','Followers');
    insert into public.post_likes values
      ('10000000-0000-4000-8000-000000000001','aaaaaaaa-aaaa-4aaa-8aaa-000000000001','22222222-2222-4222-8222-222222222222'),
      ('10000000-0000-4000-8000-000000000002','aaaaaaaa-aaaa-4aaa-8aaa-000000000002','22222222-2222-4222-8222-222222222222');
    insert into public.post_reposts values
      ('20000000-0000-4000-8000-000000000001','aaaaaaaa-aaaa-4aaa-8aaa-000000000001','22222222-2222-4222-8222-222222222222'),
      ('20000000-0000-4000-8000-000000000002','aaaaaaaa-aaaa-4aaa-8aaa-000000000002','22222222-2222-4222-8222-222222222222');
    insert into public.post_bookmarks values
      ('30000000-0000-4000-8000-000000000001','aaaaaaaa-aaaa-4aaa-8aaa-000000000001','22222222-2222-4222-8222-222222222222'),
      ('30000000-0000-4000-8000-000000000002','aaaaaaaa-aaaa-4aaa-8aaa-000000000002','22222222-2222-4222-8222-222222222222');
    insert into public.post_shares values
      ('40000000-0000-4000-8000-000000000001','aaaaaaaa-aaaa-4aaa-8aaa-000000000001','22222222-2222-4222-8222-222222222222'),
      ('40000000-0000-4000-8000-000000000002','aaaaaaaa-aaaa-4aaa-8aaa-000000000002','22222222-2222-4222-8222-222222222222');
    insert into public.post_views values
      ('50000000-0000-4000-8000-000000000001','aaaaaaaa-aaaa-4aaa-8aaa-000000000001','22222222-2222-4222-8222-222222222222'),
      ('50000000-0000-4000-8000-000000000002','aaaaaaaa-aaaa-4aaa-8aaa-000000000002','22222222-2222-4222-8222-222222222222');
    insert into public.polls values
      ('cccccccc-cccc-4ccc-8ccc-000000000001','aaaaaaaa-aaaa-4aaa-8aaa-000000000001'),
      ('cccccccc-cccc-4ccc-8ccc-000000000002','aaaaaaaa-aaaa-4aaa-8aaa-000000000002');
    insert into public.poll_options values
      ('60000000-0000-4000-8000-000000000001','cccccccc-cccc-4ccc-8ccc-000000000001'),
      ('60000000-0000-4000-8000-000000000002','cccccccc-cccc-4ccc-8ccc-000000000002');
    insert into public.comments values
      ('80000000-0000-4000-8000-000000000001','aaaaaaaa-aaaa-4aaa-8aaa-000000000001'),
      ('80000000-0000-4000-8000-000000000002','aaaaaaaa-aaaa-4aaa-8aaa-000000000002');
    insert into public.comment_replies values
      ('90000000-0000-4000-8000-000000000001','80000000-0000-4000-8000-000000000001'),
      ('90000000-0000-4000-8000-000000000002','80000000-0000-4000-8000-000000000002');
    insert into public.comment_likes values
      ('a0000000-0000-4000-8000-000000000001','80000000-0000-4000-8000-000000000001','22222222-2222-4222-8222-222222222222'),
      ('a0000000-0000-4000-8000-000000000002','80000000-0000-4000-8000-000000000002','22222222-2222-4222-8222-222222222222');
    insert into public.poll_votes values
      ('70000000-0000-4000-8000-000000000001','cccccccc-cccc-4ccc-8ccc-000000000001','22222222-2222-4222-8222-222222222222'),
      ('70000000-0000-4000-8000-000000000002','cccccccc-cccc-4ccc-8ccc-000000000002','22222222-2222-4222-8222-222222222222');
  `);
  await db.exec(migration);

  await asUser(outsider);
  for (const table of ['post_likes','post_reposts','post_bookmarks','post_shares','post_views','polls','poll_options','poll_votes','comment_replies','comment_likes']) {
    assert.equal(await count(table), 1, table + ' must hide records for a post outside the viewer audience');
  }
  await asUser(follower);
  for (const table of ['post_likes','post_reposts','post_bookmarks','post_shares','post_views','polls','poll_options','poll_votes','comment_replies','comment_likes']) {
    assert.equal(await count(table), 2, table + ' must remain visible to authorized followers');
  }
  await asUser(author);
  for (const table of ['post_likes','post_reposts','post_bookmarks','post_shares','post_views','polls','poll_options','poll_votes','comment_replies','comment_likes']) {
    assert.equal(await count(table), 2, table + ' must remain visible to the post owner');
  }
  console.log('PASS engagement audience integration: likes, reposts, bookmarks, shares, views, polls, options, votes, comment replies and comment likes');
} finally {
  await db.close();
}
