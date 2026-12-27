create or replace function private.market_inactive_listing_reminders()
returns integer language plpgsql security definer
set search_path='public','private','pg_temp'
as $function$
declare v_count integer:=0;
begin
  with should_remind as (
    select m.id,m.seller_id,m.title,m.availability_confirmed_at,
      case when m.availability_confirmed_at<now()-interval '30 days' then 'expired' else '25d' end as notice
    from public.market_items m
    where m.status in ('active','paused')
      and m.availability_confirmed_at<=now()-interval '25 days'
      and m.availability_confirmed_at>=now()-interval '120 days'
  ), logged as (
    insert into private.market_notification_log(user_id,kind,marker)
    select seller_id,'listing_'||notice,id::text||':'||availability_confirmed_at::date::text
    from should_remind on conflict do nothing returning user_id,kind,marker
  )
  insert into public.activities(recipient_id,actor_id,activity_type,entity_type,message,is_read)
  select user_id,null,'MARKET_LISTING','market',
    case when kind='listing_25d'
      then 'Your Market listing needs availability confirmation within 5 days.'
      else 'A Market listing was paused because its availability was not confirmed for 30 days.' end,
    false from logged;
  get diagnostics v_count=row_count;
  return v_count;
end;
$function$;
