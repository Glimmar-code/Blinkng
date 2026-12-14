-- Testlab-first: enforce feed audience visibility at the table boundary.
-- The existing feed_posts_select_active policy is permissive and admits every
-- active row. A RESTRICTIVE policy composes with every permissive SELECT policy,
-- including any additional policy introduced by later migrations.
--
-- This protects direct PostgREST reads. SECURITY DEFINER RPCs, media storage,
-- shares, profile projections and side tables still require separate review.
-- Do not apply to production until the isolated role tests and full endpoint
-- inventory pass.

create or replace function public.blink_can_view_feed_post(p_post_id uuid)
returns boolean
language sql
stable
security definer
set search_path to ''
as $function$
  select exists (
    select 1
    from public.feed_posts fp
    cross join (select auth.uid() as viewer_id) viewer
    where fp.id = p_post_id
      and (
        -- Owners retain access to their own active or archived content.
        fp.user_id = viewer.viewer_id
        or (
          viewer.viewer_id is not null
          and coalesce(fp.is_active, false) = true
          and coalesce(fp.is_flagged, false) = false
          and not exists (
            select 1
            from public.blocks b
            where (b.blocker_id = viewer.viewer_id and b.blocked_id = fp.user_id)
               or (b.blocker_id = fp.user_id and b.blocked_id = viewer.viewer_id)
          )
          and case lower(btrim(coalesce(fp.audience, 'everyone')))
            when 'everyone' then true
            when 'public' then true
            when 'followers' then exists (
              select 1
              from public.follows f
              where f.follower_id = viewer.viewer_id
                and f.following_id = fp.user_id
            )
            when 'following' then exists (
              select 1
              from public.follows f
              where f.follower_id = viewer.viewer_id
                and f.following_id = fp.user_id
            )
            when 'campus' then exists (
              select 1
              from public.profiles viewer_profile
              join public.profiles author_profile
                on author_profile.id = fp.user_id
              where viewer_profile.id = viewer.viewer_id
                and nullif(lower(btrim(coalesce(viewer_profile.university, ''))), '') is not null
                and lower(btrim(viewer_profile.university)) =
                    lower(btrim(coalesce(author_profile.university, '')))
            )
            when 'university' then exists (
              select 1
              from public.profiles viewer_profile
              join public.profiles author_profile
                on author_profile.id = fp.user_id
              where viewer_profile.id = viewer.viewer_id
                and nullif(lower(btrim(coalesce(viewer_profile.university, ''))), '') is not null
                and lower(btrim(viewer_profile.university)) =
                    lower(btrim(coalesce(author_profile.university, '')))
            )
            when 'faculty' then exists (
              select 1
              from public.profiles viewer_profile
              join public.profiles author_profile
                on author_profile.id = fp.user_id
              where viewer_profile.id = viewer.viewer_id
                and nullif(lower(btrim(coalesce(viewer_profile.faculty, ''))), '') is not null
                and lower(btrim(viewer_profile.faculty)) =
                    lower(btrim(coalesce(author_profile.faculty, '')))
            )
            -- Includes legacy "Only me"/"private" rows and unknown values:
            -- fail closed for everyone except the owner.
            else false
          end
        )
      )
  );
$function$;

revoke all on function public.blink_can_view_feed_post(uuid) from public, anon;
grant execute on function public.blink_can_view_feed_post(uuid) to authenticated;

drop policy if exists feed_posts_audience_guard on public.feed_posts;
create policy feed_posts_audience_guard
on public.feed_posts
as restrictive
for select
to authenticated
using (public.blink_can_view_feed_post(id));

comment on function public.blink_can_view_feed_post(uuid) is
  'Fail-closed authenticated feed row visibility predicate. SECURITY DEFINER is scoped to one post ID and auth.uid().';


-- get_feed_page is a SECURITY DEFINER legacy endpoint, so it does not inherit
-- the table's RLS policy. Keep its existing pagination, block, mute and filter
-- behavior, but explicitly apply the same trusted audience predicate.
create or replace function public.get_feed_page(
  p_limit integer default 30,
  p_before timestamptz default null,
  p_before_id uuid default null,
  p_feed_type text default 'posts',
  p_user_id uuid default null
)
returns setof public.feed_posts
language sql
stable
security definer
set search_path to ''
as $sql$
  select fp.*
  from public.feed_posts fp
  where (select auth.uid()) is not null
    and fp.is_active = true
    and public.blink_can_view_feed_post(fp.id)
    and (p_user_id is null or fp.user_id = p_user_id)
    and (
      p_before is null
      or fp.created_at < p_before
      or (fp.created_at = p_before and (p_before_id is null or fp.id < p_before_id))
    )
    and (
      private.is_blink_owner_id(fp.user_id)
      or not exists (
        select 1 from public.blocks b
        where (b.blocker_id = (select auth.uid()) and b.blocked_id = fp.user_id)
           or (b.blocker_id = fp.user_id and b.blocked_id = (select auth.uid()))
      )
    )
    and (
      private.is_blink_owner_id(fp.user_id)
      or not exists (
        select 1 from public.muted_users mu
        where mu.user_id = (select auth.uid()) and mu.muted_id = fp.user_id
      )
    )
    and (
      private.is_blink_owner_id(fp.user_id)
      or not exists (
        select 1 from public.feed_preferences pref
        where pref.user_id = (select auth.uid())
          and pref.post_id = fp.id and pref.preference = 'not_interested'
      )
    )
    and (
      case lower(coalesce(p_feed_type, 'posts'))
        when 'reels' then coalesce(fp.is_reel, false) or nullif(fp.video_url, '') is not null
        when 'following' then
          not (coalesce(fp.is_reel, false) or nullif(fp.video_url, '') is not null)
          and (
            private.is_blink_owner_id(fp.user_id)
            or exists (
              select 1 from public.follows f
              where f.follower_id = (select auth.uid()) and f.following_id = fp.user_id
            )
          )
        when 'all' then true
        else not (coalesce(fp.is_reel, false) or nullif(fp.video_url, '') is not null)
      end
    )
  order by case when private.is_blink_owner_id(fp.user_id) then 0 else 1 end,
           fp.created_at desc, fp.id desc
  limit greatest(1, least(coalesce(p_limit, 30), 60));
$sql$;

revoke all on function public.get_feed_page(integer,timestamptz,uuid,text,uuid) from public, anon;
grant execute on function public.get_feed_page(integer,timestamptz,uuid,text,uuid)
  to authenticated, service_role;
