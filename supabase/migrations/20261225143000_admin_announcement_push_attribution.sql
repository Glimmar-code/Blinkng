-- Give admin announcements the real publishing actor and a canonical notification link.
-- This makes authenticated push attribution verifiable and prevents duplicate inbox mirrors.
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
as $$
declare
  v_actor uuid;
  v_message text := trim(coalesce(p_message, ''));
  v_filter text := lower(trim(coalesce(p_verification_filter, 'all')));
  v_count integer := 0;
  v_announcement uuid;
begin
  -- require_blink_admin returns the currently authenticated admin, not the owner.
  v_actor := private.require_blink_admin();

  if length(v_message) < 1 or length(v_message) > 2000 then
    raise exception 'INVALID_MESSAGE' using errcode = '22023';
  end if;
  if v_filter not in ('all', 'blue', 'gold') then
    raise exception 'INVALID_VERIFICATION_FILTER' using errcode = '22023';
  end if;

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

  with recipients as (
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
  notification_rows as (
    insert into public.notifications(
      user_id,
      actor_id,
      type,
      target_type,
      text,
      sub_text,
      metadata,
      is_read
    )
    select
      r.id,
      v_actor,
      'system'::public.notification_type_enum,
      'system',
      v_message,
      null,
      jsonb_build_object(
        'kind', 'blink_admin_announcement',
        'announcement_id', v_announcement
      ),
      false
    from recipients r
    returning id, user_id
  ),
  activity_rows as (
    insert into public.activities(
      recipient_id,
      actor_id,
      activity_type,
      entity_type,
      entity_id,
      message,
      is_read
    )
    select
      n.user_id,
      v_actor,
      'admin_announcement',
      'notification',
      n.id,
      left('Blink • ' || v_message, 2000),
      false
    from notification_rows n
    returning id
  )
  select count(*) into v_count from notification_rows;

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
$$;

notify pgrst, 'reload schema';
