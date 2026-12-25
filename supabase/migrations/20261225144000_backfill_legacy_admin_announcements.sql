-- Repair only legacy admin-announcement rows with a unique, exact campaign match.
-- Existing notification read state is retained; this does not replay old push sends.
do $$
declare
  v_notifications integer := 0;
  v_activities integer := 0;
begin
  with candidates as materialized (
    select
      n.id as notification_id,
      a.id as activity_id,
      c.id as campaign_id,
      c.sender_id,
      count(*) over (partition by n.id) as notification_match_count,
      count(*) over (partition by a.id) as activity_match_count
    from private.admin_announcements c
    join public.notifications n
      on n.text = c.message
     and n.type::text = 'system'
     and n.sub_text = 'Blink'
     and n.metadata = '{}'::jsonb
     and n.target_type is null
     and n.created_at = c.created_at
    join public.profiles p
      on p.id = n.user_id
    join public.activities a
      on a.recipient_id = n.user_id
     and a.actor_id = n.actor_id
     and a.activity_type = 'admin_announcement'
     and a.entity_type = 'system'
     and a.entity_id is null
     and a.message = left('Blink • ' || c.message, 2000)
     and a.created_at = n.created_at
    where
      (
        c.target_user_id is not null
        and p.id = c.target_user_id
      )
      or
      (
        c.target_user_id is null
        and (
          c.target_university is null
          or trim(c.target_university) = ''
          or lower(trim(c.target_university)) = 'all universities'
          or lower(coalesce(p.university, '')) = lower(trim(c.target_university))
        )
        and (
          c.verification_filter = 'all'
          or upper(coalesce(p.verification_badge, 'NONE')) = upper(c.verification_filter)
        )
      )
  ),
  safe_pairs as materialized (
    select notification_id, activity_id, campaign_id, sender_id
    from candidates
    where notification_match_count = 1
      and activity_match_count = 1
  ),
  updated_notifications as (
    update public.notifications n
       set actor_id = s.sender_id,
           target_type = 'system',
           metadata = coalesce(n.metadata, '{}'::jsonb) ||
             jsonb_build_object(
               'kind', 'blink_admin_announcement',
               'announcement_id', s.campaign_id
             ),
           sub_text = null
      from safe_pairs s
     where n.id = s.notification_id
    returning n.id
  ),
  updated_activities as (
    update public.activities a
       set actor_id = s.sender_id,
           entity_type = 'notification',
           entity_id = s.notification_id
      from safe_pairs s
     where a.id = s.activity_id
    returning a.id
  )
  select
    (select count(*) from updated_notifications),
    (select count(*) from updated_activities)
  into v_notifications, v_activities;

  raise notice 'Backfilled % BLINK announcement notifications and % activity mirrors',
    v_notifications, v_activities;
end;
$$;

notify pgrst, 'reload schema';
