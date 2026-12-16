// PGlite integration test for restrictive engagement INSERT policies.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { PGlite } from '@electric-sql/pglite';
const migration = readFileSync(new URL('../migrations/20261214210000_guard_engagement_write_audience.sql', import.meta.url), 'utf8');
const db = new PGlite();
const author='11111111-1111-4111-8111-111111111111';
const follower='22222222-2222-4222-8222-222222222222';
const outsider='33333333-3333-4333-8333-333333333333';
const publicPost='aaaaaaaa-aaaa-4aaa-8aaa-000000000001';
const followersPost='aaaaaaaa-aaaa-4aaa-8aaa-000000000002';
async function asUser(id) {
  await db.exec('reset role;');
  await db.query("select set_config('request.jwt.claim.sub',$1,false)",[id]);
  await db.exec('set role authenticated;');
}
async function denied(sql) { await assert.rejects(db.query(sql), /row-level security|policy/i); }
try {
  await db.exec([
    'create role authenticated;',
    'create schema auth;',
    "create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('request.jwt.claim.sub',true),'')::uuid $$;",
    'create table public.feed_posts(id uuid primary key,user_id uuid not null,audience text not null);',
    "create function public.blink_can_view_feed_post(p_post_id uuid) returns boolean language sql stable security definer set search_path to '' as $$ select exists(select 1 from public.feed_posts fp where fp.id=p_post_id and (fp.user_id=auth.uid() or fp.audience='Everyone' or (fp.audience='Followers' and auth.uid()='22222222-2222-4222-8222-222222222222'::uuid))) $$;",
    'create table public.post_likes(id uuid,post_id uuid,user_id uuid);',
    'create table public.post_reposts(id uuid,post_id uuid,user_id uuid);',
    'create table public.post_bookmarks(id uuid,post_id uuid,user_id uuid);',
    'create table public.post_shares(id uuid,post_id uuid,user_id uuid);',
    'create table public.post_views(id uuid,post_id uuid,viewer_id uuid);',
    'create table public.polls(id uuid,post_id uuid);',
    'create table public.poll_votes(id uuid,poll_id uuid,user_id uuid);',
    'create table public.comments(id uuid,post_id uuid);',
    'create table public.comment_replies(id uuid,comment_id uuid,author_id uuid);',
    'create table public.comment_likes(id uuid,comment_id uuid,user_id uuid);',
    "insert into public.feed_posts values ('"+publicPost+"','"+author+"','Everyone'),('"+followersPost+"','"+author+"','Followers');",
    "insert into public.polls values ('cccccccc-cccc-4ccc-8ccc-000000000001','"+publicPost+"'),('cccccccc-cccc-4ccc-8ccc-000000000002','"+followersPost+"');",
    "insert into public.comments values ('dddddddd-dddd-4ddd-8ddd-000000000001','"+publicPost+"'),('dddddddd-dddd-4ddd-8ddd-000000000002','"+followersPost+"');",
    ...['post_likes','post_reposts','post_bookmarks','post_shares','post_views','poll_votes','comment_replies','comment_likes'].flatMap(t=>[
      'alter table public.'+t+' enable row level security;',
      'grant insert on public.'+t+' to authenticated;',
      'create policy '+t+'_legacy_insert on public.'+t+' for insert to authenticated with check (true);'
    ]),
    'grant select on public.polls, public.comments to authenticated;'
  ].join('\n'));
  await db.exec(migration);
  await asUser(outsider);
  const hidden = [
    "insert into public.post_likes values ('10000000-0000-4000-8000-000000000001','"+followersPost+"','"+outsider+"')",
    "insert into public.post_reposts values ('20000000-0000-4000-8000-000000000001','"+followersPost+"','"+outsider+"')",
    "insert into public.post_bookmarks values ('30000000-0000-4000-8000-000000000001','"+followersPost+"','"+outsider+"')",
    "insert into public.post_shares values ('40000000-0000-4000-8000-000000000001','"+followersPost+"','"+outsider+"')",
    "insert into public.post_views values ('50000000-0000-4000-8000-000000000001','"+followersPost+"','"+outsider+"')",
    "insert into public.poll_votes values ('60000000-0000-4000-8000-000000000001','cccccccc-cccc-4ccc-8ccc-000000000002','"+outsider+"')",
    "insert into public.comment_replies values ('70000000-0000-4000-8000-000000000001','dddddddd-dddd-4ddd-8ddd-000000000002','"+outsider+"')",
    "insert into public.comment_likes values ('80000000-0000-4000-8000-000000000001','dddddddd-dddd-4ddd-8ddd-000000000002','"+outsider+"')"
  ];
  for (const sql of hidden) await denied(sql);
  await denied("insert into public.post_likes values ('90000000-0000-4000-8000-000000000001','"+publicPost+"','"+author+"')");
  await denied("insert into public.post_views values ('91000000-0000-4000-8000-000000000001','"+publicPost+"','"+author+"')");
  await asUser(follower);
  await db.query("insert into public.post_likes values ('a1000000-0000-4000-8000-000000000001',$1,$2)",[followersPost,follower]);
  await db.query("insert into public.post_views values ('a2000000-0000-4000-8000-000000000001',$1,$2)",[followersPost,follower]);
  await db.query("insert into public.poll_votes values ('a3000000-0000-4000-8000-000000000001','cccccccc-cccc-4ccc-8ccc-000000000002',$1)",[follower]);
  await db.query("insert into public.comment_replies values ('a4000000-0000-4000-8000-000000000001','dddddddd-dddd-4ddd-8ddd-000000000002',$1)",[follower]);
  await db.query("insert into public.comment_likes values ('a5000000-0000-4000-8000-000000000001','dddddddd-dddd-4ddd-8ddd-000000000002',$1)",[follower]);
  console.log('PASS engagement write audience integration: hidden-parent writes rejected; authorized follower and caller ownership accepted');
} finally { await db.close(); }
