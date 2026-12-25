-- Admin-only aggregate analytics for official BLINK announcements.
-- Recipient identities, device tokens and raw provider errors are never returned.
-- Notification rows are linked by target_type/target_id and the dedicated metadata
-- written by the admin-announcement delivery migration.

create or replace function public.admin_announcement_delivery_analytics(
  p_limit integer default 20
)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $function$
declare
  v_admin uuid;
  v_result jsonb;
begin
  v_admin := private.require_blink_admin();

  select coalesce(
    jsonb_agg(
      jsonb_build_object(
        'announcement_id', q.id,
        'message_preview', q.message_preview,
        'created_at', q.created_at,
        'recipient_count', q.recipient_count,
        'linked_notification_count', q.linked_notification_count,
        'read_count', q.read_count,
        'unread_count', greatest(q.linked_notification_count - q.read_count, 0),
        'push_complete_count', q.push_complete_count,
        'push_failed_count', q.push_failed_count,
        'push_pending_count', q.push_pending_count,
        'push_untracked_count', q.push_untracked_count,
        'notification_tracking_available', q.linked_notification_count > 0
      )
      order by q.created_at desc
    ),
    '[]'::jsonb
  )
  into v_result
  from (
    select
      a.id,
      left(a.message, 180) as message_preview,
      a.created_at,
      greatest(a.delivered_count::bigint, count(n.id)) as recipient_count,
      count(n.id)::bigint as linked_notification_count,
      count(n.id) filter (
        where coalesce(n.is_read, false) or n.read_at is not null
      )::bigint as read_count,
      count(d.notification_id) filter (where d.status = 'sent')::bigint
        as push_complete_count,
      count(d.notification_id) filter (where d.status = 'failed')::bigint
        as push_failed_count,
      count(d.notification_id) filter (where d.status = 'sending')::bigint
        as push_pending_count,
      count(n.id) filter (where d.notification_id is null)::bigint
        as push_untracked_count
    from private.admin_announcements a
    left join public.notifications n
      on (
        (n.target_type = 'announcement' and n.target_id = a.id)
        or (
          n.metadata ->> 'kind' = 'blink_admin_announcement'
          and n.metadata ->> 'announcement_id' = a.id::text
        )
      )
    left join public.notification_push_dispatches d
      on d.notification_id = n.id
    group by a.id
    order by a.created_at desc
    limit greatest(1, least(coalesce(p_limit, 20), 50))
  ) q;

  return v_result;
end;
$function$;

revoke all on function public.admin_announcement_delivery_analytics(integer)
  from public, anon;
grant execute on function public.admin_announcement_delivery_analytics(integer)
  to authenticated, service_role;

create index if not exists idx_notifications_admin_announcement_target
  on public.notifications(target_id, created_at desc)
  where target_type = 'announcement';

create index if not exists idx_notifications_admin_announcement_metadata
  on public.notifications((metadata ->> 'announcement_id'), created_at desc)
  where metadata ->> 'kind' = 'blink_admin_announcement';
