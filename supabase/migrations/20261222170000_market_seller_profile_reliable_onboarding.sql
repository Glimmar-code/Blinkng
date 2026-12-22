-- Keep seller onboarding independent from a broad profile PATCH.
-- The authenticated owner supplies only seller fields; verification and
-- merchant moderation remain server-authoritative.
begin;

create or replace function public.register_verified_market_seller(
  p_store_name text,
  p_phone text,
  p_whatsapp text,
  p_state text,
  p_city text,
  p_university text
)
returns boolean
language plpgsql
security definer
set search_path = public, pg_temp
as $market_register$
declare
  v_user uuid := auth.uid();
  v_profile public.profiles%rowtype;
begin
  if v_user is null then raise exception 'AUTHENTICATION_REQUIRED'; end if;
  if length(trim(coalesce(p_store_name,''))) not between 2 and 80
     or length(trim(coalesce(p_city,''))) not between 2 and 120
     or length(trim(coalesce(p_state,''))) not between 2 and 100
     or length(trim(coalesce(p_university,''))) not between 3 and 140
     or length(regexp_replace(coalesce(p_phone,''),'[^0-9]','','g')) not between 10 and 15
     or length(regexp_replace(coalesce(p_whatsapp,''),'[^0-9]','','g')) not between 10 and 15
  then raise exception 'INVALID_SELLER_DETAILS'; end if;

  select * into v_profile from public.profiles where id = v_user for update;
  if not found then raise exception 'PROFILE_NOT_FOUND'; end if;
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
  ) then raise exception 'VERIFICATION_REQUIRED_OR_EXPIRED'; end if;

  update public.profiles
  set is_seller_active = true,
      seller_status = 'active',
      seller_store_name = trim(p_store_name),
      seller_activated_at = coalesce(seller_activated_at,now()),
      university = trim(p_university),
      phone = trim(p_phone),
      whatsapp = trim(p_whatsapp),
      current_city_state = trim(p_city) || ', ' || trim(p_state),
      updated_at = now()
  where id = v_user;
  return true;
end;
$market_register$;

revoke all on function public.register_verified_market_seller(text,text,text,text,text,text)
  from public, anon;
grant execute on function public.register_verified_market_seller(text,text,text,text,text,text)
  to authenticated;

notify pgrst, 'reload schema';
commit;
