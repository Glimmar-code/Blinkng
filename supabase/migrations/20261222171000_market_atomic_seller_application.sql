-- Submit one complete seller application in a single transaction.
-- Merchant approval stays independent from BLUE/GOLD profile verification.
begin;

alter table public.market_seller_profiles
  add column if not exists policies_accepted_at timestamptz;

create or replace function public.submit_market_seller_application(
  p_store_name text,
  p_phone text,
  p_whatsapp text,
  p_state text,
  p_city text,
  p_university text,
  p_kind text,
  p_description text,
  p_categories text[],
  p_delivery boolean,
  p_pickup boolean,
  p_policies_accepted boolean,
  p_logo_url text default null
)
returns boolean
language plpgsql
security definer
set search_path = public, private, pg_temp
as $market_application$
declare
  v_user uuid := auth.uid();
  v_profile public.profiles%rowtype;
begin
  if v_user is null then
    raise exception 'AUTHENTICATION_REQUIRED';
  end if;

  if length(trim(coalesce(p_store_name,''))) not between 2 and 80
     or length(trim(coalesce(p_city,''))) not between 2 and 120
     or length(trim(coalesce(p_state,''))) not between 2 and 100
     or length(trim(coalesce(p_university,''))) not between 3 and 140
     or length(regexp_replace(coalesce(p_phone,''),'[^0-9]','','g')) not between 10 and 15
     or length(regexp_replace(coalesce(p_whatsapp,''),'[^0-9]','','g')) not between 10 and 15
  then
    raise exception 'INVALID_SELLER_DETAILS';
  end if;

  if p_kind not in ('individual','business')
     or length(trim(coalesce(p_description,''))) not between 20 and 1000
     or coalesce(array_length(p_categories,1),0) not between 1 and 6
     or (not coalesce(p_delivery,false) and not coalesce(p_pickup,false))
     or coalesce(p_policies_accepted,false) is not true
     or (p_logo_url is not null and
         (length(p_logo_url)>500 or p_logo_url !~ '^https://'))
  then
    raise exception 'INVALID_SELLER_PROFILE';
  end if;

  select * into v_profile
    from public.profiles
    where id = v_user
    for update;

  if not found then
    raise exception 'PROFILE_NOT_FOUND';
  end if;

  if v_profile.seller_status in ('suspended','rejected') then
    raise exception 'SELLER_REQUIRES_REVIEW';
  end if;

  if not (
    coalesce(v_profile.is_verified,false)
    and upper(coalesce(v_profile.verification_badge,'NONE')) in ('BLUE','GOLD')
    and (
      v_profile.verification_expires_at > now()
      or (upper(coalesce(v_profile.verification_badge,'NONE')) = 'GOLD'
          and v_profile.verification_expires_at is null)
    )
  ) then
    raise exception 'VERIFICATION_REQUIRED_OR_EXPIRED';
  end if;

  update public.profiles
  set is_seller_active = true,
      seller_status = 'active',
      seller_store_name = trim(p_store_name),
      seller_activated_at = coalesce(seller_activated_at, now()),
      university = trim(p_university),
      phone = trim(p_phone),
      whatsapp = trim(p_whatsapp),
      current_city_state = trim(p_city) || ', ' || trim(p_state),
      updated_at = now()
  where id = v_user;

  insert into public.market_seller_profiles
    (user_id, seller_kind, description, product_categories,
     offers_delivery, offers_campus_pickup, logo_url, policies_accepted_at)
  values
    (v_user, p_kind, trim(p_description), p_categories,
     coalesce(p_delivery,false), coalesce(p_pickup,false), p_logo_url, now())
  on conflict (user_id) do update set
    seller_kind = excluded.seller_kind,
    description = excluded.description,
    product_categories = excluded.product_categories,
    offers_delivery = excluded.offers_delivery,
    offers_campus_pickup = excluded.offers_campus_pickup,
    logo_url = excluded.logo_url,
    policies_accepted_at = now(),
    updated_at = now();

  -- First submission enters review. A retry/edit never resets an existing
  -- approval or exposes the private moderation record to the applicant.
  insert into private.market_seller_approvals(user_id)
  values (v_user)
  on conflict (user_id) do nothing;

  return true;
end;
$market_application$;

revoke all on function public.submit_market_seller_application(
  text,text,text,text,text,text,text,text,text[],boolean,boolean,boolean,text
) from public, anon;
grant execute on function public.submit_market_seller_application(
  text,text,text,text,text,text,text,text,text[],boolean,boolean,boolean,text
) to authenticated;

notify pgrst, 'reload schema';
commit;
