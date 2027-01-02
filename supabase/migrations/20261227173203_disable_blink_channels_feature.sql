-- BLINK Channels is disabled by owner request.
-- This preserves existing community/member/update/notification rows and the
-- private storage bucket; it only removes client access and notification work.
begin;

drop trigger if exists blink_channel_immediate_notify on public.blink_channel_updates;

revoke all privileges on table
  public.blink_communities,
  public.blink_community_members,
  public.blink_channel_updates,
  public.blink_channel_reactions,
  public.blink_channel_poll_votes,
  public.blink_channel_reports,
  public.blink_channel_views,
  public.blink_channel_notifications
from public, anon, authenticated;

grant all privileges on table
  public.blink_communities,
  public.blink_community_members,
  public.blink_channel_updates,
  public.blink_channel_reactions,
  public.blink_channel_poll_votes,
  public.blink_channel_reports,
  public.blink_channel_views,
  public.blink_channel_notifications
to service_role;

do $disable_channel_rpc$
declare
  r record;
begin
  for r in
    select p.oid::regprocedure as signature
    from pg_proc p
    join pg_namespace n on n.oid=p.pronamespace
    where n.nspname='public'
      and p.prokind='f'
      and (p.proname like 'blink_channel_%' or p.proname like 'blink_community_%')
  loop
    execute format(
      'revoke execute on function %s from public, anon, authenticated',
      r.signature
    );
  end loop;
end
$disable_channel_rpc$;

-- The bucket is retained (and currently empty); user upload/read policies are
-- removed without deleting stored objects or the bucket itself.
drop policy if exists blink_channel_media_read on storage.objects;
drop policy if exists blink_channel_media_upload on storage.objects;

-- This legacy RPC is also used by the shared retry worker for Contest launch
-- pushes. Keep its signature, but no longer return Channel update notifications.
create or replace function public.blink_claim_channel_push_notifications(
  p_limit integer default 30
) returns table(notification_id uuid)
language sql
security definer
set search_path = ''
as $function$
  select n.id
  from public.notifications n
  left join public.notification_push_dispatches d
    on d.notification_id=n.id
  where n.target_type='contest'
    and n.metadata->>'kind'='blink_contest_launch'
    and n.created_at >= now()-interval '30 days'
    and (
      d.notification_id is null
      or (
        d.status='failed'
        and d.attempts<8
        and d.updated_at < now()-make_interval(
          secs=>least(1800,30*power(2,least(d.attempts,6)))::integer
        )
      )
      or (
        d.status='sending'
        and d.attempts<8
        and d.updated_at<now()-interval '3 minutes'
      )
    )
  order by n.created_at,n.id
  limit greatest(1,least(coalesce(p_limit,30),100))
$function$;

revoke all on function public.blink_claim_channel_push_notifications(integer)
  from public,anon,authenticated;
grant execute on function public.blink_claim_channel_push_notifications(integer)
  to service_role;

-- Retain the existing shared worker for direct-message/activity/Contest retry
-- work, but remove every Channel notification scan/emission from its wake-up.
create or replace function private.blink_channel_dispatch_due()
returns boolean
language plpgsql
security definer
set search_path = ''
as $function$
declare
  secret text;
begin
  if not exists(select 1 from public.blink_claim_channel_push_notifications(1))
     and not exists(select 1 from public.blink_claim_failed_activity_push_notifications(1))
     and not exists(select 1 from public.blink_list_due_message_push_retries(1))
     and not exists(
       select 1 from private.blink_message_rank_reward_outbox
       where status='pending'
          or (
            status='failed' and attempts<8
            and updated_at <= now()-make_interval(
              secs=>least(1800,(30*power(2,greatest(attempts-1,0)))::integer)
            )
          )
          or (
            status='processing' and attempts<8
            and updated_at <= now()-interval '2 minutes'
          )
     )
     and not exists(
       select 1 from public.blink_essential_email_outbox
       where kind='contest_launch' and (
         (status='pending' and available_at<=now())
         or (status='sending' and updated_at<now()-interval '10 minutes')
       )
     ) then
    return false;
  end if;

  select worker_token into secret
  from private.blink_channel_worker_credentials
  where singleton;

  if secret is null then
    raise exception 'CHANNEL_WORKER_SECRET_MISSING';
  end if;

  perform net.http_post(
    url := 'https://jhwgifrlxwspoedxjaly.supabase.co/functions/v1/blink-channel-push-worker',
    headers := jsonb_build_object(
      'Content-Type','application/json',
      'x-blink-channel-worker',secret
    ),
    body := '{}'::jsonb,
    timeout_milliseconds := 5000
  );
  return true;
end
$function$;

commit;
