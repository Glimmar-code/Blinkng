// Isolated regression test for comment audience enforcement.
// Synthetic PGlite users only; never connects to hosted Supabase.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { PGlite } from '@electric-sql/pglite';

const migration = readFileSync(
  new URL('../migrations/20261214173000_guard_comment_audience_visibility.sql', import.meta.url),
  'utf8',
);
const db = new PGlite();
const owner = '11111111-1111-4111-8111-111111111111';
const follower = '22222222-2222-4222-8222-222222222222';
const stranger = '33333333-3333-4333-8333-333333333333';
const publicPost = 'aaaaaaaa-aaaa-4aaa-8aaa-000000000001';
const followersPost = 'aaaaaaaa-aaaa-4aaa-8aaa-000000000002';
const visibleComment = 'bbbbbbbb-bbbb-4bbb-8bbb-000000000001';
const hiddenComment = 'bbbbbbbb-bbbb-4bbb-8bbb-000000000002';

async function asUser(id) {
  await db.exec('reset role;');
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [id || '']);
  await db.exec('set role authenticated;');
}

try {
  await db.exec(`
    create role authenticated;
    create role anon;
    create schema auth;
    create function auth.uid() returns uuid language sql stable
      as $$ select nullif(current_setting('request.jwt.claim.sub',true),'')::uuid $$;
    create table public.feed_posts (
      id uuid primary key, user_id uuid not null, audience text not null,
      is_active boolean not null default true
    );
    create function public.blink_can_view_feed_post(p_post_id uuid)
    returns boolean language sql stable security definer set search_path to ''
    as $$ select exists (
      select 1 from public.feed_posts fp
      where fp.id=p_post_id and
        (fp.user_id=auth.uid() or fp.audience='Everyone'
         or (fp.audience='Followers' and auth.uid() = '22222222-2222-4222-8222-222222222222'::uuid))
    ) $$;
    create table public.comments (
      id uuid primary key, post_id uuid not null, author_id uuid not null,
      content text not null, parent_comment_id uuid, created_at timestamptz default now(),
      updated_at timestamptz default now()
    );
    alter table public.comments enable row level security;
    grant select, insert, update, delete on public.comments to authenticated;
    create policy comments_select_all on public.comments for select to authenticated using (true);
    create policy comments_update_all on public.comments for update to authenticated using (true) with check (true);
    create function public.get_post_comments(p_post_id uuid)
    returns table(id uuid, post_id uuid, content text)
    language plpgsql stable security definer set search_path to 'public','pg_temp'
    as $function$
    declare v_actor uuid := auth.uid();
    begin
      if v_actor is null then raise exception 'AUTHENTICATION_REQUIRED'; end if;
      return query select c.id,c.post_id,c.content
        from public.comments c
        WHERE c.post_id = p_post_id
          AND NOT EXISTS (
            select 1 from public.blocks b
            where b.blocker_id=v_actor and b.blocked_id=c.author_id
          );
    end;
    $function$;
    create table public.blocks(blocker_id uuid, blocked_id uuid);
    create function public.validate_comment_write()
    returns trigger language plpgsql security definer
    set search_path to 'public','pg_temp'
    as $function$
    declare v_post_owner uuid; v_comments_allowed boolean;
    begin
      select fp.user_id, true into v_post_owner,v_comments_allowed
      from public.feed_posts fp
      WHERE fp.id = NEW.post_id
        AND coalesce(fp.is_active, true) = true;
      IF NOT FOUND THEN
        RAISE EXCEPTION 'POST_NOT_FOUND';
      END IF;
      IF NOT coalesce(v_comments_allowed, true) THEN
        RAISE EXCEPTION 'COMMENTS_DISABLED';
      END IF;
      return NEW;
    end;
    $function$;
    create trigger validate_comment before insert or update on public.comments
      for each row execute function public.validate_comment_write();
    insert into public.feed_posts values
      ('aaaaaaaa-aaaa-4aaa-8aaa-000000000001','11111111-1111-4111-8111-111111111111','Everyone',true),
      ('aaaaaaaa-aaaa-4aaa-8aaa-000000000002','11111111-1111-4111-8111-111111111111','Followers',true);
    insert into public.comments(id,post_id,author_id,content) values
      ('bbbbbbbb-bbbb-4bbb-8bbb-000000000001','aaaaaaaa-aaaa-4aaa-8aaa-000000000001','11111111-1111-4111-8111-111111111111','public thread'),
      ('bbbbbbbb-bbbb-4bbb-8bbb-000000000002','aaaaaaaa-aaaa-4aaa-8aaa-000000000002','11111111-1111-4111-8111-111111111111','followers thread');
  `);

  await db.exec(migration);
  await asUser(stranger);
  const direct = (await db.query('select id from public.comments order by id')).rows.map(x => x.id);
  assert.deepEqual(direct, [visibleComment], 'direct comments SELECT must inherit post audience');
  const thread = (await db.query('select id from public.get_post_comments($1)', [publicPost])).rows;
  assert.equal(thread.length, 1, 'public thread remains readable');
  const hiddenThread = (await db.query('select id from public.get_post_comments($1)', [followersPost])).rows;
  assert.equal(hiddenThread.length, 0, 'hidden thread returns no comments');

  await assert.rejects(
    db.query('insert into public.comments(id,post_id,author_id,content) values ($1,$2,$3,$4)',
      ['bbbbbbbb-bbbb-4bbb-8bbb-000000000003', followersPost, stranger, 'should fail']),
    /POST_NOT_FOUND/,
  );
  const hiddenUpdate = await db.query(
    'update public.comments set content=$1 where id=$2 returning id',
    ['unauthorized edit', hiddenComment],
  );
  assert.equal(hiddenUpdate.rows.length, 0,
    'outsider cannot update a comment when its parent post is hidden');

  await asUser(follower);
  assert.equal((await db.query('select id from public.comments where id=$1', [hiddenComment])).rows.length, 1,
    'authorized follower can read followers-only comments');
  const allowedUpdate = await db.query(
    'update public.comments set content=$1 where id=$2 returning id',
    ['follower edit', hiddenComment],
  );
  assert.equal(allowedUpdate.rows.length, 1,
    'authorized follower can update a comment on a visible post');
  console.log('PASS comment audience RLS integration: direct reads, SECURITY DEFINER thread RPC and writes');
} finally {
  await db.close();
}
