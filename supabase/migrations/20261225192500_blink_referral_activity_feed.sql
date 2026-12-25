-- Private, read-only referral timeline for the authenticated account.
-- Referred account identifiers are used only for stable ordering and are never returned.
begin;

create or replace function public.blink_referral_activity(p_limit integer default 30)
returns table(
  event_id text,
  event_type text,
  event_status text,
  event_at timestamptz,
  channel text
)
language sql
stable
security invoker
set search_path = ''
as $$
  with viewer as (
    select auth.uid() as user_id
  ),
  activity as (
    select
      e.created_at as event_at,
      'share'::text as event_type,
      'opened'::text as event_status,
      e.channel::text as channel,
      ('share:' || e.id::text) as sort_key
    from public.blink_referral_share_events e
    join viewer v on e.user_id = v.user_id

    union all

    select
      coalesce(r.confirmed_at, r.created_at) as event_at,
      'referral'::text as event_type,
      r.status::text as event_status,
      null::text as channel,
      ('referral:' || r.referred_user_id::text) as sort_key
    from public.blink_referrals r
    join viewer v on r.referrer_user_id = v.user_id
  ),
  limited as (
    select *
    from activity
    order by event_at desc, sort_key desc
    limit greatest(1, least(coalesce(p_limit, 30), 50))
  )
  select
    row_number() over (order by limited.event_at desc, limited.sort_key desc)::text,
    limited.event_type,
    limited.event_status,
    limited.event_at,
    limited.channel
  from limited
  order by limited.event_at desc, limited.sort_key desc;
$$;

revoke all on function public.blink_referral_activity(integer) from public, anon;
grant execute on function public.blink_referral_activity(integer) to authenticated;

commit;
