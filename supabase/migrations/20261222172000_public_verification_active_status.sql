-- One consistent, privacy-minimal active verification projection for public UI.
-- Do not expose a user's exact subscription expiry timestamp to other accounts.
begin;

create or replace function public.get_public_profile_verification_statuses(p_ids uuid[])
returns table(id uuid, verification_active boolean)
language sql
stable
security definer
set search_path = public, pg_temp
as $verification_status$
  select
    p.id,
    (
      coalesce(p.is_verified,false)
      and upper(coalesce(p.verification_badge,p.verification_tier::text,'NONE')) in ('BLUE','GOLD')
      and (
        p.verification_expires_at > now()
        or (
          upper(coalesce(p.verification_badge,p.verification_tier::text,'NONE'))='GOLD'
          and p.verification_expires_at is null
        )
      )
    ) as verification_active
  from public.profiles p
  where auth.uid() is not null
    and p.id = any(coalesce(p_ids, array[]::uuid[]))
    and not exists (
      select 1 from public.blocks b
      where (b.blocker_id=auth.uid() and b.blocked_id=p.id)
         or (b.blocker_id=p.id and b.blocked_id=auth.uid())
    );
$verification_status$;

revoke all on function public.get_public_profile_verification_statuses(uuid[]) from public, anon;
grant execute on function public.get_public_profile_verification_statuses(uuid[]) to authenticated;

-- Ranking users now carry a server-computed active flag so the Android badge
-- cannot be kept alive by a stale verification_badge snapshot.
create or replace view public.game_rankings
with (security_invoker = true)
as
select
  p.id as user_id,
  coalesce(gp.score, 0)::bigint as score,
  coalesce(gp.coins, 0)::bigint as coins,
  coalesce(gp.streak, 0)::integer as streak,
  coalesce(gp.best_streak, 0)::integer as best_streak,
  coalesce(nullif(p.name, ''), nullif(p.full_name, ''), p.username) as name,
  p.username,
  nullif(p.avatar_url, '') as avatar_url,
  nullif(nullif(p.university, ''), 'null') as university,
  rank() over (
    order by coalesce(gp.score, 0) desc, gp.updated_at asc nulls last, p.created_at asc
  ) as world_rank,
  p.faculty,
  p.academic_level,
  p.verification_badge,
  (
    coalesce(p.is_verified,false)
    and upper(coalesce(p.verification_badge,p.verification_tier::text,'NONE')) in ('BLUE','GOLD')
    and (
      p.verification_expires_at > now()
      or (
        upper(coalesce(p.verification_badge,p.verification_tier::text,'NONE'))='GOLD'
        and p.verification_expires_at is null
      )
    )
  ) as verification_active
from public.profiles p
left join public.game_profiles gp on gp.user_id = p.id
where nullif(trim(p.username), '') is not null
order by coalesce(gp.score, 0) desc, gp.updated_at asc nulls last, p.created_at asc;

revoke all on public.game_rankings from anon;
grant select on public.game_rankings to authenticated;

notify pgrst, 'reload schema';
commit;
