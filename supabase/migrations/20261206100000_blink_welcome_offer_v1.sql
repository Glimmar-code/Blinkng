-- BLINK new-user 3x coin offer (Paystack flow). NOT APPLIED to the live project. Apply to Testlab only until verified.
-- rollback-plan: restore public.create_blink_coin_purchase_order from the previous migration (it only reads private.blink_economy_config 'coin_packs'),
--   drop public.get_blink_welcome_offer, public.register_blink_welcome_device, private.blink_welcome_offer_status and table public.blink_welcome_offer_devices.
--
-- Rules (decided by the owner):
--  * Signup accounts only, 24 hours after auth.users.created_at (server time).
--  * 3x TOTAL: buy NGN 1,000 of coins -> 3,000 coins. The offer REPLACES the regular pack bonus (it does not stack).
--  * Cap: the 3x applies to the first NGN 5,000 spent inside the window; the rest of an order gets the normal pack ratio.
--  * Abuse controls: a phone number on the profile AND a registered device key, each usable by only one offer account.
--    NOTE: this proves a phone number is present, not that it was verified by SMS/OTP. Real OTP verification needs an SMS provider and an app change.
--    NOTE: user_devices only stores FCM tokens, so the app must send a stable device key (for example a hash of Android ID / Play Integrity token) to register_blink_welcome_device.
begin;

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

create or replace function public.create_blink_coin_purchase_order(p_pack_id text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_user uuid := auth.uid(); v_packs jsonb := '[]'::jsonb; v_pack jsonb; v_id uuid;
  v_price integer; v_coins integer; v_final integer; v_elig integer := 0;
  v_offer jsonb; v_meta jsonb := '{}'::jsonb;
begin
  if v_user is null then raise exception 'AUTH_REQUIRED'; end if;
  select coalesce(json_value, '[]'::jsonb) into v_packs from private.blink_economy_config where key = 'coin_packs';
  select value into v_pack from jsonb_array_elements(v_packs) where value->>'id' = trim(coalesce(p_pack_id, '')) limit 1;
  if v_pack is null then raise exception 'INVALID_COIN_PACK'; end if;
  v_price := (v_pack->>'price_ngn')::integer;
  v_coins := (v_pack->>'coins')::integer;
  v_final := v_coins;
  v_offer := private.blink_welcome_offer_status(v_user);
  if (v_offer->>'eligible')::boolean then
    v_elig := least(v_price, (v_offer->>'remaining_cap_ngn')::integer);
    -- 3x on the eligible part (replaces the regular bonus); the rest keeps the pack's normal coin ratio.
    v_final := floor(3 * v_elig + (v_price - v_elig) * v_coins::numeric / v_price)::integer;
    v_meta := jsonb_build_object('welcome_offer_ngn', v_elig, 'welcome_offer_multiplier', 3, 'regular_coins', v_coins);
  end if;
  insert into public.blink_coin_purchase_orders(user_id, pack_id, amount_ngn, coin_amount, bonus_coins, metadata)
  values (v_user, v_pack->>'id', v_price, v_final, greatest(0, v_final - v_price), v_meta)
  returning id into v_id;
  return jsonb_build_object('success', true, 'order_id', v_id, 'pack_id', v_pack->>'id',
    'amount_ngn', v_price, 'coins', v_final, 'bonus_coins', greatest(0, v_final - v_price),
    'status', 'pending', 'welcome_offer_applied', v_elig > 0, 'regular_coins', v_coins);
end $$;

revoke all on function private.blink_welcome_offer_status(uuid) from public, anon, authenticated;
revoke all on function public.register_blink_welcome_device(text), public.get_blink_welcome_offer() from public, anon;
grant execute on function public.register_blink_welcome_device(text), public.get_blink_welcome_offer() to authenticated;
notify pgrst, 'reload schema';
commit;

-- Test plan (Testlab):
--  1. New account, no phone: get_blink_welcome_offer -> PHONE_REQUIRED. Add phone + register device -> eligible.
--  2. create_blink_coin_purchase_order('coins_1000') -> coins 3000. ('coins_5000') -> 15000. Two NGN 5,000 packs: first 15000, second 7000 (cap used).
--  3. Second account on the same device -> register returns registered=false -> DEVICE_REQUIRED. Same phone on another account after a claim -> PHONE_ALREADY_USED.
--  4. Account older than 24h -> WINDOW_ENDED and normal pack coins.
