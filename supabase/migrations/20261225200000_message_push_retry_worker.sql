-- Retry failed direct/group message push dispatches from the existing private
-- minute worker. The per-message claim in send-push-notification remains the
-- atomic compare-and-swap, and its per-device ledger prevents duplicate FCMs.
create index if not exists idx_message_push_dispatch_retry
  on public.message_push_dispatches(status, updated_at)
  where status in ('failed', 'sending');

create or replace function public.blink_list_due_message_push_retries(
  p_limit integer default 30
) returns table(message_id uuid)
language sql
stable
security definer
set search_path = ''
as $$
  select d.message_id
  from public.message_push_dispatches d
  join public.messages m on m.id = d.message_id
  where m.created_at >= now() - interval '7 days'
    and d.attempts < 8
    and (
      (d.status = 'failed'
        and d.updated_at < now() - make_interval(
          secs => least(1800, 30 * power(2, least(d.attempts, 6)))::integer
        ))
      or
      (d.status = 'sending' and d.updated_at < now() - interval '3 minutes')
    )
  order by d.updated_at, m.created_at, d.message_id
  limit greatest(1, least(coalesce(p_limit, 30), 100))
$$;

revoke all on function public.blink_list_due_message_push_retries(integer)
  from public, anon, authenticated;
grant execute on function public.blink_list_due_message_push_retries(integer)
  to service_role;

-- Extend the already scheduled one-minute worker. No second cron job or
-- additional secret is required: the existing server-only worker token and
-- atomic message/device claims protect concurrent invocations.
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
     and not exists(select 1 from public.blink_list_due_message_push_retries(1))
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
