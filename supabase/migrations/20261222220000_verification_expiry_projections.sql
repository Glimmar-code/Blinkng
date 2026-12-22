-- Keep verification badges time-bound on every public-facing profile projection.
-- New RPC names preserve compatibility with clients that still call the older projections.
-- Only redacted public fields are exposed; email, phone and other private profile data remain excluded.

begin;

create or replace function public.get_public_profiles_with_verification_by_ids(p_ids uuid[])
returns table(
  id uuid,
  username text,
  avatar_url text,
  is_verified boolean,
  verification_badge text,
  verification_tier text,
  verification_expires_at timestamptz,
  full_name text,
  blink_vip_until timestamptz,
  university text,
  faculty text
)
language sql
stable
security definer
set search_path = ''
as $function$
  select
    p.id,
    p.username,
    p.avatar_url,
    coalesce(p.is_verified, false),
    coalesce(p.verification_badge, p.verification_tier::text, ''),
    coalesce(p.verification_tier::text, ''),
    p.verification_expires_at,
    coalesce(p.full_name, p.username, ''),
    p.blink_vip_until,
    p.university,
    p.faculty
  from public.profiles p
  where (select auth.uid()) is not null
    and p.id = any(coalesce(p_ids, array[]::uuid[]))
    and not exists (
      select 1 from public.blocks b
      where (b.blocker_id = (select auth.uid()) and b.blocked_id = p.id)
         or (b.blocker_id = p.id and b.blocked_id = (select auth.uid()))
    );
$function$;
revoke all on function public.get_public_profiles_with_verification_by_ids(uuid[]) from public, anon, authenticated;
grant execute on function public.get_public_profiles_with_verification_by_ids(uuid[]) to authenticated;

create or replace function public.get_profile_connections_with_verification(
  p_profile_id uuid,
  p_kind text,
  p_limit integer default 100
)
returns table(
  id uuid,
  username text,
  full_name text,
  avatar_url text,
  university text,
  faculty text,
  department text,
  academic_level text,
  verification_badge text,
  is_verified boolean,
  verification_tier text,
  verification_expires_at timestamptz,
  online_now boolean,
  last_seen_at timestamptz
)
language sql
stable
security definer
set search_path = ''
as $function$
  select
    p.id, p.username, p.full_name, p.avatar_url, p.university, p.faculty,
    p.department, p.academic_level, p.verification_badge, p.is_verified,
    coalesce(p.verification_tier::text, ''),
    p.verification_expires_at,
    case
      when p.id = (select auth.uid()) then p.online_now
      when coalesce((select us.show_online_status from public.user_settings us where us.user_id = p.id), true)
           and p.presence_visibility = 'PUBLIC' then p.online_now
      when coalesce((select us.show_online_status from public.user_settings us where us.user_id = p.id), true)
           and p.presence_visibility = 'FOLLOWERS'
           and exists (
             select 1 from public.follows f
             where f.follower_id = (select auth.uid()) and f.following_id = p.id
           ) then p.online_now
      else false
    end,
    case
      when p.id = (select auth.uid()) then p.last_seen_at
      when coalesce((select us.show_online_status from public.user_settings us where us.user_id = p.id), true)
           and p.presence_visibility = 'PUBLIC' then p.last_seen_at
      when coalesce((select us.show_online_status from public.user_settings us where us.user_id = p.id), true)
           and p.presence_visibility = 'FOLLOWERS'
           and exists (
             select 1 from public.follows f
             where f.follower_id = (select auth.uid()) and f.following_id = p.id
           ) then p.last_seen_at
      else null
    end
  from public.profiles p
  where (select auth.uid()) is not null
    and p.id in (
      select case
        when upper(coalesce(p_kind,'')) = 'FOLLOWERS' then f.follower_id
        else f.following_id
      end
      from public.follows f
      where (upper(coalesce(p_kind,'')) = 'FOLLOWERS' and f.following_id = p_profile_id)
         or (upper(coalesce(p_kind,'')) = 'FOLLOWING' and f.follower_id = p_profile_id)
    )
    and not exists (
      select 1 from public.blocks b
      where (b.blocker_id = (select auth.uid()) and b.blocked_id = p.id)
         or (b.blocker_id = p.id and b.blocked_id = (select auth.uid()))
    )
  order by lower(p.username), p.id
  limit greatest(1, least(coalesce(p_limit,100), 200));
$function$;
revoke all on function public.get_profile_connections_with_verification(uuid,text,integer) from public, anon, authenticated;
grant execute on function public.get_profile_connections_with_verification(uuid,text,integer) to authenticated;

create or replace function public.search_profiles_page_with_verification(
  p_query text,
  p_limit integer default 30,
  p_after_username text default null,
  p_after_id uuid default null
)
returns table(
  id uuid,
  full_name text,
  name text,
  username text,
  handle text,
  avatar_url text,
  university text,
  faculty text,
  department text,
  academic_level text,
  bio text,
  professional_headline text,
  is_verified boolean,
  verification_badge text,
  verification_tier text,
  follower_count integer,
  following_count integer,
  posts_count integer,
  online_now boolean,
  is_online boolean,
  last_seen_at timestamptz,
  points integer,
  total_xp bigint,
  xp_level integer,
  created_at timestamptz,
  blink_vip_until timestamptz,
  verified_at timestamptz,
  daily_streak integer,
  world_rank integer,
  campus_rank integer,
  verification_expires_at timestamptz
)
language sql
stable
security definer
set search_path = ''
as $function$
  with q as (select lower(trim(coalesce(p_query,''))) as term)
  select
    p.id,
    coalesce(p.full_name,p.username,''),
    coalesce(p.name,p.full_name,p.username,''),
    p.username,
    coalesce(p.handle,p.username,''),
    p.avatar_url,
    p.university,
    p.faculty,
    p.department,
    p.academic_level,
    p.bio,
    p.professional_headline,
    coalesce(p.is_verified,false),
    coalesce(p.verification_badge,p.verification_tier::text,''),
    coalesce(p.verification_tier::text,''),
    greatest(coalesce(p.follower_count,0),0),
    greatest(coalesce(p.following_count,0),0),
    greatest(coalesce(p.posts_count,0),0),
    case
      when p.id=(select auth.uid()) then coalesce(p.online_now,false)
      when coalesce((select us.show_online_status from public.user_settings us where us.user_id=p.id),true)
           and p.presence_visibility='PUBLIC' then coalesce(p.online_now,false)
      when coalesce((select us.show_online_status from public.user_settings us where us.user_id=p.id),true)
           and p.presence_visibility='FOLLOWERS'
           and exists(select 1 from public.follows f where f.follower_id=(select auth.uid()) and f.following_id=p.id)
        then coalesce(p.online_now,false)
      else false
    end,
    case
      when p.id=(select auth.uid()) then coalesce(p.is_online,false)
      when coalesce((select us.show_online_status from public.user_settings us where us.user_id=p.id),true)
           and p.presence_visibility='PUBLIC' then coalesce(p.is_online,false)
      when coalesce((select us.show_online_status from public.user_settings us where us.user_id=p.id),true)
           and p.presence_visibility='FOLLOWERS'
           and exists(select 1 from public.follows f where f.follower_id=(select auth.uid()) and f.following_id=p.id)
        then coalesce(p.is_online,false)
      else false
    end,
    case
      when p.id=(select auth.uid()) then p.last_seen_at
      when coalesce((select us.show_online_status from public.user_settings us where us.user_id=p.id),true)
           and p.presence_visibility='PUBLIC' then p.last_seen_at
      when coalesce((select us.show_online_status from public.user_settings us where us.user_id=p.id),true)
           and p.presence_visibility='FOLLOWERS'
           and exists(select 1 from public.follows f where f.follower_id=(select auth.uid()) and f.following_id=p.id)
        then p.last_seen_at
      else null
    end,
    greatest(coalesce(p.points,0),0),
    greatest(coalesce(p.total_xp,0),0),
    greatest(coalesce(p.xp_level,1),1),
    p.created_at,
    p.blink_vip_until,
    p.verified_at,
    greatest(coalesce(p.daily_streak,0),0),
    greatest(coalesce(p.world_rank,0),0),
    greatest(coalesce(p.campus_rank,0),0),
    p.verification_expires_at
  from public.profiles p
  cross join q
  where (select auth.uid()) is not null
    and q.term <> ''
    and nullif(trim(p.username),'') is not null
    and (
      lower(coalesce(p.username,'')) like '%'||q.term||'%'
      or lower(coalesce(p.full_name,'')) like '%'||q.term||'%'
      or lower(coalesce(p.university,'')) like '%'||q.term||'%'
      or lower(coalesce(p.faculty,'')) like '%'||q.term||'%'
      or lower(coalesce(p.department,'')) like '%'||q.term||'%'
    )
    and (
      p_after_username is null
      or lower(p.username)>lower(p_after_username)
      or (lower(p.username)=lower(p_after_username) and (p_after_id is null or p.id>p_after_id))
    )
    and not exists (
      select 1 from public.user_settings private_settings
      where private_settings.user_id=p.id and coalesce(private_settings.private_account,false)=true
    )
    and not exists (
      select 1 from public.blocks b
      where (b.blocker_id=(select auth.uid()) and b.blocked_id=p.id)
         or (b.blocker_id=p.id and b.blocked_id=(select auth.uid()))
    )
  order by lower(p.username),p.id
  limit greatest(1,least(coalesce(p_limit,30),60));
$function$;
revoke all on function public.search_profiles_page_with_verification(text,integer,text,uuid) from public, anon, authenticated;
grant execute on function public.search_profiles_page_with_verification(text,integer,text,uuid) to authenticated;

create or replace function public.get_leaderboard_with_verification_expiry()
returns table(
  user_id uuid,
  score bigint,
  coins bigint,
  streak integer,
  best_streak integer,
  name text,
  username text,
  avatar_url text,
  university text,
  world_rank bigint,
  faculty text,
  academic_level text,
  verification_badge text,
  verification_tier text,
  verification_expires_at timestamptz,
  campus_rank bigint
)
language sql
stable
security definer
set search_path = ''
as $function$
  with ranked as (
    select
      p.id as user_id,
      coalesce(p.points,0)::bigint as score,
      coalesce(gp.coins,0)::bigint as coins,
      coalesce(gp.streak,0)::integer as streak,
      coalesce(gp.best_streak,0)::integer as best_streak,
      coalesce(nullif(p.name,''),nullif(p.full_name,''),p.username)::text as name,
      p.username::text as username,
      nullif(p.avatar_url,'')::text as avatar_url,
      nullif(nullif(btrim(p.university),''),'null')::text as raw_university,
      nullif(regexp_replace(lower(coalesce(nullif(nullif(btrim(p.university),''),'null'),'')),'[^a-z0-9]+','','g'),'') as campus_key,
      rank() over(order by coalesce(p.points,0) desc,p.created_at asc,p.id asc)::bigint as world_rank,
      p.faculty::text as faculty,
      p.academic_level::text as academic_level,
      coalesce(nullif(p.verification_badge,''),'NONE')::text as verification_badge,
      coalesce(p.verification_tier::text,'') as verification_tier,
      p.verification_expires_at,
      rank() over(
        partition by nullif(regexp_replace(lower(coalesce(nullif(nullif(btrim(p.university),''),'null'),'')),'[^a-z0-9]+','','g'),'')
        order by coalesce(p.points,0) desc,p.created_at asc,p.id asc
      )::bigint as campus_rank
    from public.profiles p
    left join public.game_profiles gp on gp.user_id=p.id
    where (select auth.uid()) is not null
      and nullif(btrim(p.username),'') is not null
  )
  select
    ranked.user_id, ranked.score, ranked.coins, ranked.streak, ranked.best_streak,
    ranked.name, ranked.username, ranked.avatar_url,
    case when ranked.campus_key='federaluniversityoftechnologyakure'
      then 'Federal University of Technology Akure'
      else ranked.raw_university end as university,
    ranked.world_rank, ranked.faculty, ranked.academic_level,
    ranked.verification_badge, ranked.verification_tier, ranked.verification_expires_at,
    case when ranked.campus_key is null then null::bigint else ranked.campus_rank end as campus_rank
  from ranked;
$function$;
revoke all on function public.get_leaderboard_with_verification_expiry() from public, anon, authenticated;
grant execute on function public.get_leaderboard_with_verification_expiry() to authenticated;


-- Phase 3 discovery results are already audience-filtered by search_discovery.
-- This invoker wrapper enriches only those returned records through the separately
-- redacted profile projection; it does not read raw profile/contact columns.
create or replace function public.search_discovery_with_verification(
  p_query text,
  p_types text[] default array['post','profile','market_item','connect_listing']::text[],
  p_limit integer default 30,
  p_cursor_score numeric default null,
  p_cursor_type text default null,
  p_cursor_id uuid default null,
  p_as_of timestamptz default now()
)
returns table(
  result_type text,
  result_id uuid,
  payload jsonb,
  relevance_score numeric,
  ranking_reason text,
  as_of timestamptz
)
language sql
stable
security invoker
set search_path = ''
as $function$
  with base as materialized (
    select *
    from public.search_discovery(
      p_query, p_types, p_limit, p_cursor_score, p_cursor_type, p_cursor_id, p_as_of
    )
  ),
  keyed as (
    select
      b.*,
      case
        when b.result_type in ('post','reel')
          then coalesce(b.payload #>> '{author,id}', b.payload #>> '{author_profile,id}')
        when b.result_type = 'profile'
          then b.payload ->> 'id'
        when b.result_type = 'market_item'
          then b.payload ->> 'seller_id'
        when b.result_type = 'connect_listing'
          then b.payload #>> '{profile,id}'
        else null
      end as author_id_text
    from base b
  )
  select
    k.result_type,
    k.result_id,
    case
      when profile_row.id is null then k.payload
      when k.result_type in ('post','reel') then
        k.payload || jsonb_build_object(
          'author_profile',
          coalesce(k.payload -> 'author','{}'::jsonb) ||
          jsonb_build_object(
            'verification_badge', profile_row.verification_badge,
            'verification_tier', profile_row.verification_tier,
            'verification_expires_at', profile_row.verification_expires_at
          )
        )
      when k.result_type = 'profile' then
        k.payload || jsonb_build_object(
          'verification_badge', profile_row.verification_badge,
          'verification_tier', profile_row.verification_tier,
          'verification_expires_at', profile_row.verification_expires_at
        )
      when k.result_type = 'market_item' then
        k.payload || jsonb_build_object(
          'verification_badge', profile_row.verification_badge,
          'verification_tier', profile_row.verification_tier,
          'verification_expires_at', profile_row.verification_expires_at
        )
      when k.result_type = 'connect_listing' then
        k.payload || jsonb_build_object(
          'verification_badge', profile_row.verification_badge,
          'verification_tier', profile_row.verification_tier,
          'verification_expires_at', profile_row.verification_expires_at,
          'profile',
          coalesce(k.payload -> 'profile','{}'::jsonb) ||
          jsonb_build_object(
            'verification_badge', profile_row.verification_badge,
            'verification_tier', profile_row.verification_tier,
            'verification_expires_at', profile_row.verification_expires_at
          )
        )
      else k.payload
    end,
    k.relevance_score,
    k.ranking_reason,
    k.as_of
  from keyed k
  left join lateral (
    select public_profile.*
    from public.get_public_profiles_with_verification_by_ids(
      case
        when k.author_id_text ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}
          then array[k.author_id_text::uuid]
        else array[]::uuid[]
      end
    ) public_profile
    limit 1
  ) profile_row on true;
$function$;
revoke all on function public.search_discovery_with_verification(text,text[],integer,numeric,text,uuid,timestamptz) from public, anon, authenticated;
grant execute on function public.search_discovery_with_verification(text,text[],integer,numeric,text,uuid,timestamptz) to authenticated;

commit;

          then array[k.author_id_text::uuid]
        else array[]::uuid[]
      end
    ) public_profile
    limit 1
  ) profile_row on true;
$function$;
revoke all on function public.search_discovery_with_verification(text,text[],integer,numeric,text,uuid,timestamptz) from public, anon, authenticated;
grant execute on function public.search_discovery_with_verification(text,text[],integer,numeric,text,uuid,timestamptz) to authenticated;

commit;
