create or replace function public.blink_claim_failed_activity_push_notifications(p_limit integer default 30)
returns table(notification_id uuid)
language sql stable security definer set search_path = ''
as $$
  select n.id
  from public.notifications n
  join public.notification_push_dispatches d on d.notification_id=n.id
  where n.actor_id is not null
    and n.created_at >= now()-interval '7 days'
    and coalesce(n.metadata->>'kind','') not in ('blink_channel_update','blink_contest_launch')
    and not (n.type::text='system' and coalesce(n.text,'') ilike '% sent you a message%')
    and d.attempts<8
    and (
      (d.status='failed' and d.updated_at<now()-make_interval(secs=>least(1800,30*power(2,least(d.attempts,6)))::integer))
      or (d.status='sending' and d.updated_at<now()-interval '3 minutes')
    )
  order by d.updated_at,n.created_at,n.id
  limit greatest(1,least(coalesce(p_limit,30),100))
$$;
revoke all on function public.blink_claim_failed_activity_push_notifications(integer) from public,anon,authenticated;
grant execute on function public.blink_claim_failed_activity_push_notifications(integer) to service_role;

create or replace function private.expire_blink_items_and_remind_vip()
returns void language plpgsql security definer set search_path = ''
as $function$
begin
  update public.blink_inventory set status='EXPIRED',updated_at=now()
  where status='ACTIVE' and expires_at is not null and expires_at<=now();
  update public.blink_boosts set status='ENDED' where status='ACTIVE' and ends_at<=now();
  insert into public.notifications(user_id,type,text,sub_text,is_read)
  select v.user_id,'system'::public.notification_type_enum,
    '👑 Your Blink VIP expires in less than 24 hours. Open Blink Store to review or renew.',
    'Blink VIP expiry reminder',false
  from public.blink_vip_passes v
  where v.expires_at>now() and v.expires_at<=now()+interval '24 hours'
    and not v.expiry_reminder_sent;
  update public.blink_vip_passes set expiry_reminder_sent=true
  where expires_at>now() and expires_at<=now()+interval '24 hours' and not expiry_reminder_sent;
  update public.profiles p set blink_vip_until=(
    select max(v.expires_at) from public.blink_vip_passes v where v.user_id=p.id and v.expires_at>now()
  ) where p.blink_vip_until is not null and p.blink_vip_until<=now();
end;
$function$;
notify pgrst,'reload schema';
