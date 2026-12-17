// Isolated PGlite regression for audience checks in SECURITY DEFINER engagement RPCs.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { PGlite } from '@electric-sql/pglite';

const migration = readFileSync(
  new URL('../migrations/20261214200000_guard_engagement_rpc_audience.sql', import.meta.url),
  'utf8',
);
const db = new PGlite();
const owner = '11111111-1111-4111-8111-111111111111';
const follower = '22222222-2222-4222-8222-222222222222';
const outsider = '33333333-3333-4333-8333-333333333333';
const publicPost = 'aaaaaaaa-aaaa-4aaa-8aaa-000000000001';
const followersPost = 'aaaaaaaa-aaaa-4aaa-8aaa-000000000002';

async function asUser(id) {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [id]);
}
try {
  await db.exec(`
    create role authenticated;
    create schema auth;
    create function auth.uid() returns uuid language sql stable
      as $$ select nullif(current_setting('request.jwt.claim.sub',true),'')::uuid $$;
    create table public.feed_posts (
      id uuid primary key, user_id uuid not null, audience text not null,
      is_active boolean not null default true, view_count integer not null default 0,
      repost_count integer not null default 0
    );
    create table public.follows(follower_id uuid, following_id uuid);
    create table public.blocks(blocker_id uuid, blocked_id uuid);
    create table public.profiles(id uuid primary key);
    create table public.post_reposts(
      id uuid primary key default gen_random_uuid(), post_id uuid not null,
      user_id uuid not null, unique(post_id,user_id)
    );
    create function public.blink_can_view_feed_post(p_post_id uuid)
    returns boolean language sql stable security definer set search_path to ''
    as $$ select exists (
      select 1 from public.feed_posts fp
      where fp.id=p_post_id and (
        fp.user_id=auth.uid()
        or (fp.is_active and fp.audience='Everyone'
          and not exists(select 1 from public.blocks b
            where (b.blocker_id=auth.uid() and b.blocked_id=fp.user_id)
               or (b.blocker_id=fp.user_id and b.blocked_id=auth.uid())))
        or (fp.is_active and fp.audience='Followers' and exists(
          select 1 from public.follows f
          where f.follower_id=auth.uid() and f.following_id=fp.user_id))
      )
    ) $$;
    create function public.toggle_post_repost(p_post_id uuid)
    returns jsonb language plpgsql security definer set search_path to 'public','pg_temp'
    as $function$
    declare v_uid uuid := auth.uid(); v_author_id uuid; v_existing_id uuid;
      v_repost_id uuid; v_reposted boolean; v_count integer;
    begin
      if v_uid is null then raise exception 'AUTHENTICATION_REQUIRED'; end if;
      select fp.user_id into v_author_id from public.feed_posts fp
      where fp.id = p_post_id and fp.is_active = true;
      if v_author_id is null then raise exception 'POST_NOT_FOUND'; end if;
      if v_author_id = v_uid then raise exception 'CANNOT_REPOST_OWN_POST'; end if;
      select r.id into v_existing_id from public.post_reposts r
      where r.post_id=p_post_id and r.user_id=v_uid for update;
      if v_existing_id is not null then
        delete from public.post_reposts where id=v_existing_id;
        v_reposted:=false; v_repost_id:=null;
      else
        insert into public.post_reposts(post_id,user_id) values(p_post_id,v_uid)
        returning id into v_repost_id;
        v_reposted:=true;
      end if;
      select coalesce(fp.repost_count,0) into v_count from public.feed_posts fp where fp.id=p_post_id;
      return jsonb_build_object('reposted',v_reposted,'repostCount',coalesce(v_count,0));
    end;
    $function$;
    create function public.record_post_view(p_post_id uuid)
    returns integer language plpgsql security definer set search_path to 'public','pg_temp'
    as $function$
    declare v_new_views integer;
    begin
      select fp.view_count into v_new_views from public.feed_posts fp
      where fp.id = p_post_id and fp.is_active = true;
      if not found then return 0; end if;
      update public.feed_posts set view_count=view_count+1 where id=p_post_id
      returning view_count into v_new_views;
      return coalesce(v_new_views,0);
    end;
    $function$;
    insert into public.feed_posts(id,user_id,audience) values
      ('aaaaaaaa-aaaa-4aaa-8aaa-000000000001','11111111-1111-4111-8111-111111111111','Everyone'),
      ('aaaaaaaa-aaaa-4aaa-8aaa-000000000002','11111111-1111-4111-8111-111111111111','Followers');
    insert into public.follows values
      ('22222222-2222-4222-8222-222222222222','11111111-1111-4111-8111-111111111111');
  `);
  await db.exec(migration);

  await asUser(outsider);
  await assert.rejects(
    db.query('select public.toggle_post_repost($1)', [followersPost]),
    /POST_NOT_FOUND/,
    'outsider cannot repost a followers-only post by UUID',
  );
  assert.equal((await db.query('select public.record_post_view($1) as count', [followersPost])).rows[0].count, 0,
    'outsider cannot record a view on a followers-only post');
  assert.equal((await db.query('select view_count from public.feed_posts where id=$1',[followersPost])).rows[0].view_count,0,
    'hidden post view counter remains unchanged');

  await asUser(follower);
  const repost = (await db.query('select public.toggle_post_repost($1) as result',[followersPost])).rows[0].result;
  assert.equal(repost.reposted,true,'authorized follower can repost');
  assert.equal((await db.query('select public.record_post_view($1) as count',[followersPost])).rows[0].count,1,
    'authorized follower can record a view');

  await asUser(owner);
  assert.equal((await db.query('select public.record_post_view($1) as count',[followersPost])).rows[0].count,2,
    'owner can view own post');
  console.log('PASS engagement RPC audience integration: repost and view reject hidden posts while preserving authorized actions');
} finally {
  await db.close();
}
