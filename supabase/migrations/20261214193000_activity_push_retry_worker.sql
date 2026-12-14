-- Extend the existing private minute worker to retry previously verified
-- social/activity notifications, while preserving service-role-only access.
create or replace function public.blink_claim_failed_activity_push_notifications(
  p_limit integer default 30
) returns table(notification_id uuid)
language sql
stable
security definer
set search_path = ''
as $$
  select n.id
  from public.notifications n
  join public.notification_push_dispatches d on d.notification_id = n.id
  where n.actor_id is not null
    and n.created_at >= now() - interval '7 days'
    and coalesce(n.metadata->>'kind', '') not in ('blink_channel_update', 'blink_contest_launch')
    and not (
      n.type::text = 'system'
      and coalesce(n.text, '') ilike '% sent you a message%'
    )
    and d.attempts < 8
    and (
      (d.status = 'failed'
        and d.updated_at < now() - make_interval(
          secs => least(1800, 30 * power(2, least(d.attempts, 6)))::integer
        ))
      or
      (d.status = 'sending' and d.updated_at < now() - interval '3 minutes')
    )
  order by d.updated_at, n.created_at, n.id
  limit greatest(1, least(coalesce(p_limit, 30), 100))
$$;

revoke all on function public.blink_claim_failed_activity_push_notifications(integer)
  from public, anon, authenticated;
grant execute on function public.blink_claim_failed_activity_push_notifications(integer)
  to service_role;

-- Keep the current minute scheduler as the single private entry point. It
-- wakes the worker for channel/contest outbox rows, failed social pushes, or
-- due contest email. Each sender still performs its own atomic dispatch claim.
create or replace function private.blink_channel_dispatch_due()
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  secret text;
begin
  perform private.blink_channel_emit_due(200);

  if not exists(select 1 from public.blink_claim_channel_push_notifications(1))
     and not exists(select 1 from public.blink_claim_failed_activity_push_notifications(1))
     and not exists(select 1 from public.blink_essential_email_outbox
       where kind = 'contest_launch' and (
         (status = 'pending' and available_at <= now())
         or (status = 'sending' and updated_at < now() - interval '10 minutes')
       )) then
    return false;
  end if;

  select worker_token into secret
  from private.blink_channel_worker_credentials
  where singleton;
  if secret is null then raise exception 'CHANNEL_WORKER_SECRET_MISSING'; end if;

  perform net.http_post(
    url := 'https://jhwgifrlxwspoedxjaly.supabase.co/functions/v1/blink-channel-push-worker',
    headers := jsonb_build_object(
      'Content-Type', 'application/json',
      'x-blink-channel-worker', secret
    ),
    body := '{}'::jsonb,
    timeout_milliseconds := 5000
  );
  return true;
end
$$;

revoke all on function private.blink_channel_dispatch_due()
  from public, anon, authenticated, service_role;

notify pgrst, 'reload schema';
