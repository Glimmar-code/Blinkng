-- BLINK new-user 3x coin offer (Paystack flow). APPLIED to the live project as migration blink_welcome_offer_v1.
-- This REPLACES the earlier draft of this file, which targeted create_blink_coin_purchase_order. The real Paystack coin path is
--   app -> create_blink_paystack_order_v2 -> create_blink_paystack_order(p_kind='coin_pack', p_item_code), so the offer is applied there.
-- rollback-plan: restore the previous public.create_blink_paystack_order (identical except the offer block marked below and the extra
--   'regular_coins' / 'welcome_offer_applied' keys in the returned json), then drop public.get_blink_welcome_offer, public.register_blink_welcome_device,
--   private.blink_welcome_offer_status and table public.blink_welcome_offer_devices.
--
-- Rules (decided by the owner):
--  * Signup accounts only, 24 hours after auth.users.created_at (server time).
--  * 3x TOTAL: buy NGN 1,000 of coins -> 3,000 coins. The offer REPLACES the regular pack bonus (it does not stack).
--  * Cap: the 3x applies to the first NGN 5,000 spent inside the window; the rest of an order gets the normal pack coin ratio.
--  * Abuse controls: a phone number on the profile AND a registered device key, each usable by only one offer account.
--    NOTE: this proves a phone number is present, not that it was verified by SMS/OTP. Real OTP verification needs an SMS provider.
--    NOTE: the app sends a SHA-256 of (package + ANDROID_ID) to register_blink_welcome_device. ANDROID_ID changes after a factory reset.
-- Verified in a rolled-back transaction on the live schema: old account -> WINDOW_ENDED and 1,200 coins for NGN 1,000 (unchanged);
--   new account -> 3,000 for NGN 1,000; then NGN 5,000 -> 13,400 (4,000 eligible); cap reached -> NGN 100 gives 100.

create table if not exists public.blink_welcome_offer_devices (
  device_key text primary key check (length(device_key) between 16 and 128),
  user_id uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now()
);
create index if not exists blink_welcome_offer_devices_user_idx on public.blink_welcome_offer_devices(user_id);
alter table public.blink_welcome_offer_devices enable row level security;
revoke all on table public.blink_welcome_offer_devices from public, anon, authenticated;
grant select, insert on table public.blink_welcome_offer_devices to service_role;

create or replace function public.register_blink_welcome_device(p_device_key text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare v_user uuid := auth.uid(); v_owner uuid;
begin
  if v_user is null then raise exception 'AUTH_REQUIRED' using errcode = '42501'; end if;
  if length(coalesce(p_device_key, '')) not between 16 and 128 then raise exception 'INVALID_DEVICE_KEY'; end if;
  insert into public.blink_welcome_offer_devices(device_key, user_id) values (p_device_key, v_user) on conflict do nothing;
  select user_id into v_owner from public.blink_welcome_offer_devices where device_key = p_device_key;
  return jsonb_build_object('registered', v_owner = v_user);
end $$;

create or replace function private.blink_welcome_offer_status(p_user uuid)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
  v_created timestamptz; v_end timestamptz; v_phone text; v_used integer; v_remaining integer;
  v_cap constant integer := 5000; v_reason text := null;
begin
  select created_at into v_created from auth.users where id = p_user;
  if v_created is null then return jsonb_build_object('eligible', false, 'reason', 'NO_ACCOUNT'); end if;
  v_end := v_created + interval '24 hours';
  select nullif(trim(phone), '') into v_phone from public.profiles where id = p_user;
  select coalesce(sum((o.metadata->>'welcome_offer_ngn')::integer), 0)::integer into v_used
    from public.blink_coin_purchase_orders o
   where o.user_id = p_user and (o.metadata->>'welcome_offer_ngn') is not null
     and (o.status in ('paid', 'fulfilled') or (o.status = 'pending' and o.created_at > now() - interval '1 hour'));
  v_remaining := greatest(0, v_cap - v_used);
  if now() >= v_end then v_reason := 'WINDOW_ENDED';
  elsif v_remaining <= 0 then v_reason := 'CAP_REACHED';
  elsif v_phone is null then v_reason := 'PHONE_REQUIRED';
  elsif not exists (select 1 from public.blink_welcome_offer_devices d where d.user_id = p_user) then v_reason := 'DEVICE_REQUIRED';
  elsif exists (
    select 1 from public.profiles p2 join public.blink_coin_purchase_orders o2 on o2.user_id = p2.id
     where p2.phone = v_phone and p2.id <> p_user and (o2.metadata->>'welcome_offer_ngn') is not null
  ) then v_reason := 'PHONE_ALREADY_USED';
  end if;
  return jsonb_build_object('eligible', v_reason is null, 'reason', v_reason, 'ends_at', v_end,
    'multiplier', 3, 'cap_ngn', v_cap, 'remaining_cap_ngn', v_remaining);
end $$;

create or replace function public.get_blink_welcome_offer()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  if auth.uid() is null then raise exception 'AUTH_REQUIRED' using errcode = '42501'; end if;
  return private.blink_welcome_offer_status(auth.uid());
end $$;

CREATE OR REPLACE FUNCTION public.create_blink_paystack_order(p_kind text, p_item_code text)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
declare
  v_user uuid := auth.uid();
  v_kind text := lower(trim(coalesce(p_kind,'')));
  v_item text := upper(trim(coalesce(p_item_code,'')));
  v_enabled boolean;
  v_price integer;
  v_coins integer;
  v_order_id uuid;
  v_ref text;
  v_pack jsonb;
  v_packs jsonb;
  v_followers integer := 0;
  v_badge text;
  v_expires timestamptz;
  v_recent integer;
  v_regular integer;
  v_offer jsonb;
  v_elig integer := 0;
  v_meta jsonb := '{}'::jsonb;
begin
  if v_user is null then raise exception 'AUTH_REQUIRED'; end if;
  if v_kind not in ('verification','coin_pack') then raise exception 'INVALID_PURCHASE_KIND'; end if;
  perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtext(v_user::text)::bigint);

  select coalesce(bool_value,false) into v_enabled from private.blink_economy_config
   where key='cash_checkout_enabled';
  if not coalesce(v_enabled,false) and not (v_user = '6cfec578-97a7-4d51-8873-97ac36195055'::uuid and v_kind = 'coin_pack') then raise exception 'CASH_CHECKOUT_DISABLED'; end if;

  -- Guard excessive abandoned orders and API abuse.
  select count(*) into v_recent from public.blink_paystack_payments
   where user_id=v_user and created_at>now()-interval '30 minutes';
  if v_recent >= 8 then raise exception 'PAYMENT_RATE_LIMIT'; end if;

  if v_kind='verification' then
    if v_item not in ('BLUE','GOLD') then raise exception 'INVALID_TIER'; end if;
    select upper(coalesce(verification_badge,'NONE')),verification_expires_at
      into v_badge,v_expires from public.profiles where id=v_user;
    if not found then raise exception 'PROFILE_NOT_FOUND'; end if;
    if v_item='GOLD' then
      select count(*)::integer into v_followers from public.follows where following_id=v_user;
      if v_followers < 1000 then raise exception 'GOLD_FOLLOWER_REQUIREMENT_NOT_MET'; end if;
    elsif v_badge='GOLD' and (v_expires is null or v_expires>now()) then
      raise exception 'ALREADY_GOLD_VERIFIED';
    end if;
    if v_item='BLUE' then
      select coalesce(int_value,800)::integer into v_price
        from private.blink_economy_config where key='blue_verification_cash_ngn';
    else
      select coalesce(int_value,2000)::integer into v_price
        from private.blink_economy_config where key='gold_verification_cash_ngn';
    end if;
  else
    select json_value into v_packs from private.blink_economy_config where key='coin_packs';
    select value into v_pack from jsonb_array_elements(coalesce(v_packs,'[]'::jsonb))
      where upper(value->>'id')=v_item limit 1;
    if v_pack is null then raise exception 'INVALID_COIN_PACK'; end if;
    v_item := v_pack->>'id';
    v_price := (v_pack->>'price_ngn')::integer;
    v_coins := (v_pack->>'coins')::integer;
    if v_coins < 1 then raise exception 'INVALID_COIN_PACK'; end if;
    -- New-user 3x offer: replaces the regular pack bonus on the eligible part of the price.
    v_regular := v_coins;
    v_offer := private.blink_welcome_offer_status(v_user);
    if (v_offer->>'eligible')::boolean then
      v_elig := least(v_price, (v_offer->>'remaining_cap_ngn')::integer);
      v_coins := floor(3 * v_elig + (v_price - v_elig) * v_regular::numeric / v_price)::integer;
      v_meta := jsonb_build_object('welcome_offer_ngn', v_elig, 'welcome_offer_multiplier', 3, 'regular_coins', v_regular);
    end if;
    insert into public.blink_coin_purchase_orders
      (user_id,pack_id,provider,amount_ngn,coin_amount,bonus_coins,metadata)
      values (v_user,v_item,'paystack',v_price,v_coins,greatest(0,v_coins-v_price),v_meta)
      returning id into v_order_id;
  end if;

  if coalesce(v_price,0) <= 0 then raise exception 'INVALID_PAYMENT_AMOUNT'; end if;
  v_ref := 'blink-ps-' || replace(gen_random_uuid()::text,'-','');
  insert into public.blink_paystack_payments
    (user_id,reference,purchase_kind,item_code,coin_order_id,amount_ngn,coin_amount,duration_days)
    values(v_user,v_ref,v_kind,v_item,v_order_id,v_price,v_coins,
      case when v_kind='verification' then 30 else null end);

  return jsonb_build_object('reference',v_ref,'kind',v_kind,'item_code',v_item,
    'amount_ngn',v_price,'currency','NGN','coins',v_coins,'status','pending',
    'regular_coins',v_regular,'welcome_offer_applied',v_elig > 0);
end;
$function$;

revoke all on function private.blink_welcome_offer_status(uuid) from public, anon, authenticated;
revoke all on function public.register_blink_welcome_device(text), public.get_blink_welcome_offer() from public, anon;
grant execute on function public.register_blink_welcome_device(text), public.get_blink_welcome_offer() to authenticated;
notify pgrst, 'reload schema';
