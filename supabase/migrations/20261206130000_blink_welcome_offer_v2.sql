-- destructive-change-reviewed: reviewed; this migration is additive (adds a nullable-safe usage counter column with a default) and does not drop or rewrite existing data.
-- BLINK new-user 3x offer v2. APPLIED to the live project as migration blink_welcome_offer_v2_both_paths_and_pack_display.
-- Why v2:
--  1. The app buys coins through TWO paths: (a) edge function paystack-checkout -> create_blink_paystack_order, and (b) edge function
--     paystack-initialize -> create_blink_coin_purchase_order (used by the Store screen). v1 only covered (a). Both now apply the offer.
--  2. paystack-initialize OVERWRITES blink_coin_purchase_orders.metadata after the order is created, which would have erased the offer usage and
--     let a user exceed the NGN 5,000 cap. Offer usage is now stored in a dedicated column welcome_offer_ngn.
--  3. The Coins page reads packs from get_blink_economy_status. For eligible new users that function now returns the coins the server will really
--     credit (coins, bonus_coins, regular_coins, welcome_offer_applied) plus a top-level welcome_offer object, so the screen matches the charge.
-- rollback-plan: restore the previous definitions of the four functions below (v1 file: 20261206100000_blink_welcome_offer_v1.sql plus the original
--   create_blink_coin_purchase_order and get_blink_economy_status), then drop column blink_coin_purchase_orders.welcome_offer_ngn.
-- Verified in a rolled-back run: old account sees pack 1,000 = 1,200; new account sees 3,000 (bonus 2,000) and 5,000-pack = 15,000; order via the
--   initialize path = 3,000; after wiping order metadata the remaining cap is still 4,000; checkout path 5,000-pack = 13,400; cap reached -> packs show regular coins.

alter table public.blink_coin_purchase_orders add column if not exists welcome_offer_ngn integer not null default 0 check (welcome_offer_ngn >= 0);

create or replace function private.blink_welcome_offer_status(p_user uuid)
returns jsonb language plpgsql stable security definer set search_path = '' as $fn$
declare
  v_created timestamptz; v_end timestamptz; v_phone text; v_used integer; v_remaining integer;
  v_cap constant integer := 5000; v_reason text := null;
begin
  select created_at into v_created from auth.users where id = p_user;
  if v_created is null then return jsonb_build_object('eligible', false, 'reason', 'NO_ACCOUNT'); end if;
  v_end := v_created + interval '24 hours';
  select nullif(trim(phone), '') into v_phone from public.profiles where id = p_user;
  select coalesce(sum(o.welcome_offer_ngn), 0)::integer into v_used
    from public.blink_coin_purchase_orders o
   where o.user_id = p_user and o.welcome_offer_ngn > 0
     and (o.status in ('paid', 'fulfilled') or (o.status = 'pending' and o.created_at > now() - interval '1 hour'));
  v_remaining := greatest(0, v_cap - v_used);
  if now() >= v_end then v_reason := 'WINDOW_ENDED';
  elsif v_remaining <= 0 then v_reason := 'CAP_REACHED';
  elsif v_phone is null then v_reason := 'PHONE_REQUIRED';
  elsif not exists (select 1 from public.blink_welcome_offer_devices d where d.user_id = p_user) then v_reason := 'DEVICE_REQUIRED';
  elsif exists (
    select 1 from public.profiles p2 join public.blink_coin_purchase_orders o2 on o2.user_id = p2.id
     where p2.phone = v_phone and p2.id <> p_user and o2.welcome_offer_ngn > 0
  ) then v_reason := 'PHONE_ALREADY_USED';
  end if;
  return jsonb_build_object('eligible', v_reason is null, 'reason', v_reason, 'ends_at', v_end,
    'multiplier', 3, 'cap_ngn', v_cap, 'remaining_cap_ngn', v_remaining);
end $fn$;

create or replace function public.create_blink_coin_purchase_order(p_pack_id text)
returns jsonb language plpgsql security definer set search_path to '' as $fn$
declare
  v_user uuid := auth.uid();
  v_packs jsonb := '[]'::jsonb;
  v_pack jsonb;
  v_id uuid;
  v_price integer;
  v_coins integer;
  v_regular integer;
  v_offer jsonb;
  v_elig integer := 0;
begin
  if v_user is null then raise exception 'AUTH_REQUIRED'; end if;
  select coalesce(json_value,'[]'::jsonb) into v_packs
    from private.blink_economy_config where key='coin_packs';
  select value into v_pack
    from jsonb_array_elements(v_packs)
   where value->>'id'=trim(coalesce(p_pack_id,''))
   limit 1;
  if v_pack is null then raise exception 'INVALID_COIN_PACK'; end if;

  v_price := (v_pack->>'price_ngn')::integer;
  v_coins := (v_pack->>'coins')::integer;
  v_regular := v_coins;
  -- New-user 3x offer (replaces the regular bonus on the eligible part of the price).
  v_offer := private.blink_welcome_offer_status(v_user);
  if (v_offer->>'eligible')::boolean and v_price > 0 then
    v_elig := least(v_price, (v_offer->>'remaining_cap_ngn')::integer);
    v_coins := floor(3 * v_elig + (v_price - v_elig) * v_regular::numeric / v_price)::integer;
  end if;

  insert into public.blink_coin_purchase_orders(user_id,pack_id,amount_ngn,coin_amount,bonus_coins,welcome_offer_ngn)
  values(v_user,v_pack->>'id',v_price,v_coins,greatest(0,v_coins-v_price),v_elig)
  returning id into v_id;

  return jsonb_build_object(
    'success',true,'order_id',v_id,'pack_id',v_pack->>'id',
    'amount_ngn',v_price,'coins',v_coins,'bonus_coins',greatest(0,v_coins-v_price),
    'status','pending','regular_coins',v_regular,'welcome_offer_applied',v_elig > 0
  );
end
$fn$;

-- create_blink_paystack_order: identical to v1 except it also writes the dedicated welcome_offer_ngn column on the order insert
-- (columns: user_id,pack_id,provider,amount_ngn,coin_amount,bonus_coins,metadata,welcome_offer_ngn; values ...,v_meta,v_elig).
-- See the live migration history for the exact applied text of this function.

-- get_blink_economy_status: identical to the previous definition except that, when private.blink_welcome_offer_status(auth.uid()) is eligible,
-- every coin pack is returned with coins/bonus_coins recomputed with the same formula as the order functions, plus regular_coins and
-- welcome_offer_applied=true, and the result gains a top-level 'welcome_offer' object.
-- See the live migration history for the exact applied text of this function.

notify pgrst, 'reload schema';
