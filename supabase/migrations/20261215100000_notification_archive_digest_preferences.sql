-- BLINK notification archive/undo and explicit digest preference foundation.
-- Additive only. No digest email delivery is enabled by this migration.

alter table public.notifications
  add column if not exists archived_at timestamptz;

create index if not exists idx_notifications_active_inbox
  on public.notifications(user_id, created_at desc, id desc)
  where archived_at is null;

alter table public.notification_preferences
  add column if not exists digest_frequency text not null default 'off'
    check (digest_frequency in ('off', 'daily', 'weekly')),
  add column if not exists digest_consent_at timestamptz;

comment on column public.notification_preferences.digest_frequency is
  'Explicit opt-in preference only. Delivery remains disabled until a separately reviewed worker is deployed.';
comment on column public.notification_preferences.digest_consent_at is
  'Timestamp of the user action that opted into notification email digests. Null means no recorded consent.';

create or replace function public.blink_archive_notification(p_notification_id uuid)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_user_id uuid := auth.uid();
  v_updated integer;
begin
  if v_user_id is null then
    raise exception 'Authentication required' using errcode = '28000';
  end if;

  update public.notifications
     set archived_at = coalesce(archived_at, now())
   where id = p_notification_id
     and user_id = v_user_id
     and archived_at is null;
  get diagnostics v_updated = row_count;
  return v_updated = 1;
end;
$$;

create or replace function public.blink_restore_notification(p_notification_id uuid)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_user_id uuid := auth.uid();
  v_updated integer;
begin
  if v_user_id is null then
    raise exception 'Authentication required' using errcode = '28000';
  end if;

  update public.notifications
     set archived_at = null
   where id = p_notification_id
     and user_id = v_user_id
     and archived_at is not null;
  get diagnostics v_updated = row_count;
  return v_updated = 1;
end;
$$;

revoke all on function public.blink_archive_notification(uuid) from public, anon;
revoke all on function public.blink_restore_notification(uuid) from public, anon;
grant execute on function public.blink_archive_notification(uuid) to authenticated;
grant execute on function public.blink_restore_notification(uuid) to authenticated;
