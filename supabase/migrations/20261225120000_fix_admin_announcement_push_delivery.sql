-- Ensure official admin announcements enter the authenticated FCM pipeline.
--
-- send-activity-notification verifies that the notification actor matches the
-- signed-in admin whose JWT initiated admin_send_announcement. The previous
-- implementation wrote the BLINK owner as notifications.actor_id instead,
-- so the push function rejected the event before creating a dispatch-ledger row.
-- Activities keep the owner actor for their existing official/admin presentation.

create or replace function private.admin_send_announcement_impl(
  p_message text,
  p_target_user_id uuid default null,
  p_target_university text default null,
  p_verification_filter text default 'all'
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $function$
declare
  v_actor uuid;
  v_owner uuid;
  v_message text := trim(coalesce(p_message, ''));
  v_filter text := lower(trim(coalesce(p_verification_filter, 'all')));
  v_count integer := 0;
  v_announcement uuid;
begin
  v_actor := private.require_blink_admin();

  if length(v_message) < 1 or length(v_message) > 2000 then
    raise exception 'INVALID_MESSAGE' using errcode = '22023';
  end if;
  if v_filter not in ('all', 'blue', 'gold') then
    raise exception 'INVALID_VERIFICATION_FILTER' using errcode = '22023';
  end if;

  select user_id into v_owner
  from private.admin_roles
  where role = 'owner'
  limit 1;

  insert into private.admin_announcements(
    sender_id, message, target_user_id, target_university, verification_filter
  )
  values (
    v_actor,
    v_message,
    p_target_user_id,
    nullif(trim(coalesce(p_target_university, '')), ''),
    v_filter
  )
  returning id into v_announcement;

  with recipients as materialized (
    select p.id
    from public.profiles p
    where (p_target_user_id is null or p.id = p_target_user_id)
      and (
        p_target_user_id is not null
        or p_target_university is null
        or trim(p_target_university) = ''
        or lower(trim(p_target_university)) = 'all universities'
        or lower(coalesce(p.university, '')) = lower(trim(p_target_university))
      )
      and (
        p_target_user_id is not null
        or v_filter = 'all'
        or upper(coalesce(p.verification_badge, 'NONE')) = upper(v_filter)
      )
  ),
  activity_rows as (
    insert into public.activities(
      recipient_id, actor_id, activity_type, entity_type, message, is_read
    )
    select
      r.id,
      v_owner,
      'admin_announcement',
      'system',
      'Blink • ' || v_message,
      false
    from recipients r
    returning recipient_id
  ),
  notification_rows as (
    insert into public.notifications(
      user_id,
      actor_id,
      type,
      target_type,
      target_id,
      text,
      sub_text,
      is_read,
      metadata
    )
    select
      r.id,
      v_actor,
      'system'::public.notification_type_enum,
      'announcement',
      v_announcement,
      v_message,
      'Blink',
      false,
      jsonb_build_object(
        'kind', 'blink_admin_announcement',
        'announcement_id', v_announcement
      )
    from recipients r
    returning id
  )
  select count(*) into v_count from activity_rows;

  update private.admin_announcements
  set delivered_count = v_count
  where id = v_announcement;

  insert into private.admin_audit_log(actor_id, action, details)
  values (
    v_actor,
    'send_announcement',
    jsonb_build_object(
      'announcement_id', v_announcement,
      'delivered', v_count,
      'university', p_target_university,
      'verification_filter', v_filter
    )
  );

  return jsonb_build_object(
    'ok', true,
    'delivered', v_count,
    'announcement_id', v_announcement
  );
end;
$function$;

revoke all on function private.admin_send_announcement_impl(text, uuid, text, text)
  from public, anon, authenticated;
