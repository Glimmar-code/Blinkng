-- Market Phase 1 integrity follow-up: only count contact channels the seller enabled.
-- STAGED ONLY: apply with 20261205090000_market_contact_intent.sql in a safe test environment.

create or replace function public.record_market_contact(p_item_id uuid, p_channel text)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_seller uuid;
  v_contact_options text[];
  v_inserted int;
begin
  if v_uid is null then
    raise exception 'authentication required' using errcode = '28000';
  end if;
  if p_channel not in ('blink_chat','whatsapp','phone') then
    raise exception 'invalid channel' using errcode = '22023';
  end if;

  select seller_id, contact_options into v_seller, v_contact_options
  from public.market_items
  where id = p_item_id and status = 'active' and coalesce(is_sold,false) = false;

  if v_seller is null then
    return false; -- unknown / inactive listing: ignore silently
  end if;
  if v_seller = v_uid then
    return false; -- sellers cannot inflate their own numbers
  end if;
  if not (p_channel = any(coalesce(v_contact_options, array[]::text[]))) then
    return false; -- disabled channels are not valid contact intent
  end if;

  insert into public.market_contact_events (item_id, seller_id, buyer_id, channel)
  values (p_item_id, v_seller, v_uid, p_channel)
  on conflict (item_id, buyer_id, channel, event_day) do nothing;
  get diagnostics v_inserted = row_count;
  return v_inserted > 0;
end;
$$;

revoke all on function public.record_market_contact(uuid, text) from public, anon;
grant execute on function public.record_market_contact(uuid, text) to authenticated;
