-- Issue 6: atomic BLINK Market seller onboarding, storefront profile and review lifecycle.
-- Deployment is intentionally separate from merging this PR.
BEGIN;

ALTER TABLE public.market_seller_profiles
  ADD COLUMN IF NOT EXISTS banner_url text,
  ADD COLUMN IF NOT EXISTS state text NOT NULL DEFAULT '',
  ADD COLUMN IF NOT EXISTS city text NOT NULL DEFAULT '',
  ADD COLUMN IF NOT EXISTS pickup_location text NOT NULL DEFAULT '',
  ADD COLUMN IF NOT EXISTS delivery_areas text[] NOT NULL DEFAULT '{}',
  ADD COLUMN IF NOT EXISTS delivery_fee bigint NOT NULL DEFAULT 0,
  ADD COLUMN IF NOT EXISTS operating_hours text NOT NULL DEFAULT '',
  ADD COLUMN IF NOT EXISTS phone text NOT NULL DEFAULT '',
  ADD COLUMN IF NOT EXISTS whatsapp text NOT NULL DEFAULT '',
  ADD COLUMN IF NOT EXISTS show_phone boolean NOT NULL DEFAULT false,
  ADD COLUMN IF NOT EXISTS show_whatsapp boolean NOT NULL DEFAULT false,
  ADD COLUMN IF NOT EXISTS application_status text NOT NULL DEFAULT 'draft';

ALTER TABLE public.market_seller_profiles
  DROP CONSTRAINT IF EXISTS market_seller_application_status_check;
ALTER TABLE public.market_seller_profiles
  ADD CONSTRAINT market_seller_application_status_check
  CHECK(application_status IN ('draft','submitted','under_review','approved','rejected'));

UPDATE public.market_seller_profiles m
SET application_status = CASE a.decision
  WHEN 'approved' THEN 'approved' WHEN 'rejected' THEN 'rejected'
  WHEN 'revoked' THEN 'rejected' ELSE 'under_review' END
FROM private.market_seller_approvals a
WHERE a.user_id=m.user_id;

-- Seller profile records remain owner-readable only; public contact is exposed
-- exclusively through the explicit show_phone/show_whatsapp fields below.
CREATE TABLE IF NOT EXISTS private.market_seller_appeals (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  reason text NOT NULL CHECK(length(trim(reason)) BETWEEN 15 AND 1000),
  status text NOT NULL DEFAULT 'pending' CHECK(status IN ('pending','approved','rejected')),
  reviewer_id uuid REFERENCES public.profiles(id),
  reviewer_note text NOT NULL DEFAULT '',
  created_at timestamptz NOT NULL DEFAULT now(),
  reviewed_at timestamptz
);
REVOKE ALL ON private.market_seller_appeals FROM PUBLIC,anon,authenticated;
CREATE UNIQUE INDEX IF NOT EXISTS market_seller_one_open_appeal
  ON private.market_seller_appeals(user_id) WHERE status='pending';

CREATE TABLE IF NOT EXISTS public.market_university_requests (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  requested_by uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  institution_name text NOT NULL CHECK(length(trim(institution_name)) BETWEEN 4 AND 180),
  state text NOT NULL CHECK(length(trim(state)) BETWEEN 2 AND 100),
  ownership text NOT NULL CHECK(ownership IN ('federal','state','private','unknown')),
  status text NOT NULL DEFAULT 'pending' CHECK(status IN ('pending','approved','rejected')),
  reviewed_by uuid REFERENCES public.profiles(id),
  review_reason text NOT NULL DEFAULT '',
  created_at timestamptz NOT NULL DEFAULT now(),
  reviewed_at timestamptz
);
ALTER TABLE public.market_university_requests ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.market_university_requests FROM PUBLIC,anon,authenticated;
REVOKE ALL ON public.market_university_requests FROM service_role;
GRANT SELECT ON public.market_university_requests TO authenticated;
DROP POLICY IF EXISTS market_university_request_owner_read ON public.market_university_requests;
CREATE POLICY market_university_request_owner_read ON public.market_university_requests
  FOR SELECT TO authenticated USING(requested_by=(select auth.uid()));
CREATE UNIQUE INDEX IF NOT EXISTS market_university_request_pending_name
  ON public.market_university_requests(lower(trim(institution_name)),requested_by)
  WHERE status='pending';

-- This is the only client write path for seller registration. One transaction
-- persists the draft/application, approved-contact preferences and seller profile.
-- It never performs a broad profiles update and never treats a verification badge
-- as marketplace approval. Existing market_seller_has_approval() remains the
-- server-side publish/order gate after an explicit admin approval.
CREATE OR REPLACE FUNCTION public.save_market_seller_application(
  p_store_name text,p_kind text,p_logo_url text,p_banner_url text,
  p_description text,p_state text,p_city text,p_university text,
  p_pickup_location text,p_categories text[],p_delivery boolean,p_pickup boolean,
  p_delivery_areas text[],p_delivery_fee bigint,p_operating_hours text,
  p_phone text,p_whatsapp text,p_show_phone boolean,p_show_whatsapp boolean,
  p_submit boolean
) RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path=public,private,pg_temp
AS $market_application$
DECLARE
  v_user uuid:=auth.uid();
  v_profile public.profiles%ROWTYPE;
  v_decision text;
  v_reason text:='';
BEGIN
  IF v_user IS NULL THEN RAISE EXCEPTION 'AUTHENTICATION_REQUIRED'; END IF;
  IF length(trim(coalesce(p_store_name,'')))>80
     OR coalesce(p_kind,'') NOT IN ('individual','business')
     OR length(coalesce(p_description,''))>1000
     OR length(coalesce(p_state,''))>100
     OR length(coalesce(p_city,''))>120
     OR length(coalesce(p_university,''))>180
     OR length(coalesce(p_pickup_location,''))>180
     OR length(coalesce(p_operating_hours,''))>180
     OR coalesce(array_length(p_categories,1),0)>6
     OR coalesce(array_length(p_delivery_areas,1),0)>20
     OR coalesce(p_delivery_fee,0)<0
     OR length(coalesce(p_phone,''))>20 OR length(coalesce(p_whatsapp,''))>20
     OR (nullif(trim(coalesce(p_logo_url,'')),'') IS NOT NULL AND
         (length(p_logo_url)>500 OR p_logo_url !~ '^https://'))
     OR (nullif(trim(coalesce(p_banner_url,'')),'') IS NOT NULL AND
         (length(p_banner_url)>500 OR p_banner_url !~ '^https://'))
  THEN RAISE EXCEPTION 'INVALID_SELLER_APPLICATION'; END IF;
  IF nullif(trim(coalesce(p_phone,'')),'') IS NOT NULL AND
     length(regexp_replace(p_phone,'[^0-9]','','g')) NOT BETWEEN 10 AND 15
  THEN RAISE EXCEPTION 'INVALID_SELLER_PHONE'; END IF;
  IF nullif(trim(coalesce(p_whatsapp,'')),'') IS NOT NULL AND
     length(regexp_replace(p_whatsapp,'[^0-9]','','g')) NOT BETWEEN 10 AND 15
  THEN RAISE EXCEPTION 'INVALID_SELLER_WHATSAPP'; END IF;
  IF coalesce(p_show_phone,false) AND nullif(trim(coalesce(p_phone,'')),'') IS NULL
  THEN RAISE EXCEPTION 'PHONE_VISIBILITY_REQUIRES_NUMBER'; END IF;
  IF coalesce(p_show_whatsapp,false) AND nullif(trim(coalesce(p_whatsapp,'')),'') IS NULL
  THEN RAISE EXCEPTION 'WHATSAPP_VISIBILITY_REQUIRES_NUMBER'; END IF;

  SELECT * INTO v_profile FROM public.profiles WHERE id=v_user FOR UPDATE;
  IF NOT FOUND THEN RAISE EXCEPTION 'PROFILE_NOT_FOUND'; END IF;
  SELECT decision INTO v_decision FROM private.market_seller_approvals
    WHERE user_id=v_user FOR UPDATE;
  IF v_decision='approved' THEN
    RAISE EXCEPTION 'SELLER_ALREADY_APPROVED_USE_STOREFRONT_SETTINGS';
  END IF;
  IF v_decision='revoked' OR coalesce(v_profile.seller_status,'')='suspended' THEN
    RAISE EXCEPTION 'SELLER_REQUIRES_REVIEW';
  END IF;

  IF coalesce(p_submit,false) THEN
    IF length(trim(coalesce(p_store_name,''))) NOT BETWEEN 2 AND 80
       OR length(trim(coalesce(p_description,''))) NOT BETWEEN 20 AND 1000
       OR length(trim(coalesce(p_state,''))) NOT BETWEEN 2 AND 100
       OR length(trim(coalesce(p_city,''))) NOT BETWEEN 2 AND 120
       OR length(trim(coalesce(p_university,''))) NOT BETWEEN 3 AND 180
       OR coalesce(array_length(p_categories,1),0) NOT BETWEEN 1 AND 6
       OR (NOT coalesce(p_delivery,false) AND NOT coalesce(p_pickup,false))
       OR (coalesce(p_pickup,false) AND length(trim(coalesce(p_pickup_location,'')))<2)
       OR (coalesce(p_delivery,false) AND coalesce(array_length(p_delivery_areas,1),0)<1)
    THEN RAISE EXCEPTION 'INCOMPLETE_SELLER_APPLICATION'; END IF;
    IF NOT (
      coalesce(v_profile.is_verified,false)
      AND upper(coalesce(v_profile.verification_badge,'NONE')) IN ('BLUE','GOLD')
      AND (v_profile.verification_expires_at>now()
        OR (upper(coalesce(v_profile.verification_badge,'NONE'))='GOLD'
            AND v_profile.verification_expires_at IS NULL))
    ) THEN RAISE EXCEPTION 'VERIFICATION_REQUIRED_OR_EXPIRED'; END IF;
  END IF;

  INSERT INTO public.market_seller_profiles(
    user_id,seller_kind,headline,description,product_categories,
    offers_delivery,offers_campus_pickup,logo_url,banner_url,state,city,
    pickup_location,delivery_areas,delivery_fee,operating_hours,
    phone,whatsapp,show_phone,show_whatsapp,application_status,updated_at
  ) VALUES (
    v_user,p_kind,trim(coalesce(p_store_name,'')),trim(coalesce(p_description,'')),
    coalesce(p_categories,'{}'),coalesce(p_delivery,false),coalesce(p_pickup,false),
    nullif(trim(coalesce(p_logo_url,'')),''),nullif(trim(coalesce(p_banner_url,'')),''),
    trim(coalesce(p_state,'')),trim(coalesce(p_city,'')),trim(coalesce(p_pickup_location,'')),
    coalesce(p_delivery_areas,'{}'),coalesce(p_delivery_fee,0),trim(coalesce(p_operating_hours,'')),
    trim(coalesce(p_phone,'')),trim(coalesce(p_whatsapp,'')),coalesce(p_show_phone,false),
    coalesce(p_show_whatsapp,false),CASE WHEN coalesce(p_submit,false) THEN 'submitted' ELSE 'draft' END,now()
  )
  ON CONFLICT(user_id) DO UPDATE SET
    seller_kind=excluded.seller_kind,headline=excluded.headline,description=excluded.description,
    product_categories=excluded.product_categories,offers_delivery=excluded.offers_delivery,
    offers_campus_pickup=excluded.offers_campus_pickup,logo_url=excluded.logo_url,
    banner_url=excluded.banner_url,state=excluded.state,city=excluded.city,
    pickup_location=excluded.pickup_location,delivery_areas=excluded.delivery_areas,
    delivery_fee=excluded.delivery_fee,operating_hours=excluded.operating_hours,
    phone=excluded.phone,whatsapp=excluded.whatsapp,show_phone=excluded.show_phone,
    show_whatsapp=excluded.show_whatsapp,application_status=excluded.application_status,
    updated_at=now();

  IF coalesce(p_submit,false) THEN
    UPDATE public.profiles SET
      is_seller_active=true,seller_status='active',
      seller_store_name=trim(p_store_name),
      seller_activated_at=coalesce(seller_activated_at,now()),
      university=trim(p_university),
      current_city_state=concat_ws(', ',trim(p_city),trim(p_state))
    WHERE id=v_user;
    INSERT INTO private.market_seller_approvals(user_id,decision,reason,reviewed_by,reviewed_at)
      VALUES(v_user,'pending','',NULL,NULL)
    ON CONFLICT(user_id) DO UPDATE SET
      decision='pending',reason='',reviewed_by=NULL,reviewed_at=NULL,created_at=now()
    WHERE private.market_seller_approvals.decision='rejected';
  END IF;
  SELECT reason INTO v_reason FROM private.market_seller_approvals WHERE user_id=v_user;
  RETURN jsonb_build_object('saved',true,
    'status',(SELECT application_status FROM public.market_seller_profiles WHERE user_id=v_user),
    'review_reason',coalesce(v_reason,''));
END;
$market_application$;
REVOKE ALL ON FUNCTION public.save_market_seller_application(
 text,text,text,text,text,text,text,text,text,text[],boolean,boolean,text[],bigint,text,text,text,boolean,boolean,boolean
) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.save_market_seller_application(
 text,text,text,text,text,text,text,text,text,text[],boolean,boolean,text[],bigint,text,text,text,boolean,boolean,boolean
) TO authenticated;

-- A state change in the private moderation decision is mirrored into the
-- owner-visible application lifecycle. The merchant badge remains separate.
CREATE OR REPLACE FUNCTION private.sync_market_seller_application_status()
RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path=public,private,pg_temp
AS $seller_status_sync$
BEGIN
  UPDATE public.market_seller_profiles SET
    application_status=CASE NEW.decision
      WHEN 'approved' THEN 'approved'
      WHEN 'rejected' THEN 'rejected'
      WHEN 'revoked' THEN 'rejected'
      ELSE CASE WHEN application_status IN ('submitted','under_review') THEN application_status ELSE 'submitted' END
    END,
    updated_at=now()
  WHERE user_id=NEW.user_id;
  RETURN NEW;
END;
$seller_status_sync$;
DROP TRIGGER IF EXISTS market_seller_application_status_sync ON private.market_seller_approvals;
CREATE TRIGGER market_seller_application_status_sync
AFTER INSERT OR UPDATE OF decision ON private.market_seller_approvals
FOR EACH ROW EXECUTE FUNCTION private.sync_market_seller_application_status();
REVOKE ALL ON FUNCTION private.sync_market_seller_application_status() FROM PUBLIC,anon,authenticated;

CREATE OR REPLACE FUNCTION public.get_my_market_seller_application()
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=public,private,pg_temp
AS $market_application_read$
DECLARE v_user uuid:=auth.uid(); v_result jsonb;
BEGIN
  IF v_user IS NULL THEN RAISE EXCEPTION 'AUTHENTICATION_REQUIRED'; END IF;
  SELECT jsonb_build_object(
    'status',m.application_status,'review_reason',coalesce(a.reason,''),
    'seller_kind',m.seller_kind,'store_name',m.headline,'logo_url',coalesce(m.logo_url,''),
    'banner_url',coalesce(m.banner_url,''),'description',m.description,
    'state',m.state,'city',m.city,'university',p.university,
    'pickup_location',m.pickup_location,'categories',to_jsonb(m.product_categories),
    'offers_delivery',m.offers_delivery,'offers_pickup',m.offers_campus_pickup,
    'delivery_areas',to_jsonb(m.delivery_areas),'delivery_fee',m.delivery_fee,
    'operating_hours',m.operating_hours,'phone',m.phone,'whatsapp',m.whatsapp,
    'show_phone',m.show_phone,'show_whatsapp',m.show_whatsapp,
    'updated_at',m.updated_at,'appealable',coalesce(a.decision='rejected',false)
  ) INTO v_result
  FROM public.market_seller_profiles m
  JOIN public.profiles p ON p.id=m.user_id
  LEFT JOIN private.market_seller_approvals a ON a.user_id=m.user_id
  WHERE m.user_id=v_user;
  RETURN coalesce(v_result,jsonb_build_object('status','not_started','review_reason','','appealable',false));
END;
$market_application_read$;
REVOKE ALL ON FUNCTION public.get_my_market_seller_application() FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.get_my_market_seller_application() TO authenticated;

CREATE OR REPLACE FUNCTION public.appeal_market_seller_decision(p_reason text)
RETURNS boolean LANGUAGE plpgsql SECURITY DEFINER SET search_path=public,private,pg_temp
AS $market_seller_appeal$
DECLARE v_user uuid:=auth.uid(); v_decision text;
BEGIN
  IF v_user IS NULL THEN RAISE EXCEPTION 'AUTHENTICATION_REQUIRED'; END IF;
  IF length(trim(coalesce(p_reason,''))) NOT BETWEEN 15 AND 1000 THEN
    RAISE EXCEPTION 'INVALID_APPEAL_REASON'; END IF;
  SELECT decision INTO v_decision FROM private.market_seller_approvals
    WHERE user_id=v_user FOR UPDATE;
  IF v_decision IS DISTINCT FROM 'rejected' THEN RAISE EXCEPTION 'SELLER_APPEAL_NOT_AVAILABLE'; END IF;
  INSERT INTO private.market_seller_appeals(user_id,reason) VALUES(v_user,trim(p_reason));
  RETURN true;
EXCEPTION WHEN unique_violation THEN
  RAISE EXCEPTION 'SELLER_APPEAL_ALREADY_PENDING';
END;
$market_seller_appeal$;
REVOKE ALL ON FUNCTION public.appeal_market_seller_decision(text) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.appeal_market_seller_decision(text) TO authenticated;

CREATE OR REPLACE FUNCTION public.request_market_university_addition(p_name text,p_state text,p_ownership text)
RETURNS boolean LANGUAGE plpgsql SECURITY DEFINER SET search_path=public,pg_temp
AS $market_uni_request$
DECLARE v_user uuid:=auth.uid();
BEGIN
  IF v_user IS NULL THEN RAISE EXCEPTION 'AUTHENTICATION_REQUIRED'; END IF;
  IF length(trim(coalesce(p_name,''))) NOT BETWEEN 4 AND 180
     OR length(trim(coalesce(p_state,''))) NOT BETWEEN 2 AND 100
     OR coalesce(p_ownership,'unknown') NOT IN ('federal','state','private','unknown')
  THEN RAISE EXCEPTION 'INVALID_UNIVERSITY_REQUEST'; END IF;
  INSERT INTO public.market_university_requests(requested_by,institution_name,state,ownership)
  VALUES(v_user,trim(p_name),trim(p_state),coalesce(p_ownership,'unknown'))
  ON CONFLICT DO NOTHING;
  RETURN true;
END;
$market_uni_request$;
REVOKE ALL ON FUNCTION public.request_market_university_addition(text,text,text) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.request_market_university_addition(text,text,text) TO authenticated;

CREATE OR REPLACE FUNCTION public.admin_market_seller_applications(p_limit integer DEFAULT 40)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=public,private,pg_temp
AS $admin_market_seller_apps$
BEGIN
  PERFORM private.require_blink_admin();
  RETURN coalesce((SELECT jsonb_agg(to_jsonb(q)) FROM (
    SELECT a.user_id,p.seller_store_name,p.university,a.decision,a.reason,a.created_at,
      m.application_status,m.seller_kind,m.description,m.state,m.city,
      m.product_categories,m.offers_delivery,m.offers_campus_pickup
    FROM private.market_seller_approvals a
    JOIN public.profiles p ON p.id=a.user_id
    LEFT JOIN public.market_seller_profiles m ON m.user_id=a.user_id
    WHERE a.decision='pending'
    ORDER BY a.created_at LIMIT least(greatest(p_limit,1),100)
  ) q),'[]'::jsonb);
END;
$admin_market_seller_apps$;
REVOKE ALL ON FUNCTION public.admin_market_seller_applications(integer) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.admin_market_seller_applications(integer) TO authenticated;

CREATE OR REPLACE FUNCTION public.admin_mark_market_seller_application_under_review(p_user uuid)
RETURNS boolean LANGUAGE plpgsql SECURITY DEFINER SET search_path=public,private,pg_temp
AS $admin_seller_under_review$
BEGIN
  PERFORM private.require_blink_admin();
  UPDATE public.market_seller_profiles SET application_status='under_review',updated_at=now()
  WHERE user_id=p_user AND application_status='submitted'
    AND EXISTS(SELECT 1 FROM private.market_seller_approvals a
      WHERE a.user_id=p_user AND a.decision='pending');
  RETURN FOUND;
END;
$admin_seller_under_review$;
REVOKE ALL ON FUNCTION public.admin_mark_market_seller_application_under_review(uuid) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.admin_mark_market_seller_application_under_review(uuid) TO authenticated;

CREATE OR REPLACE FUNCTION public.admin_market_seller_appeals(p_limit integer DEFAULT 40)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=public,private,pg_temp
AS $admin_market_appeals$
BEGIN
  PERFORM private.require_blink_admin();
  RETURN coalesce((SELECT jsonb_agg(to_jsonb(q)) FROM (
    SELECT a.id,a.user_id,a.reason,a.status,a.created_at,p.seller_store_name,p.university
    FROM private.market_seller_appeals a JOIN public.profiles p ON p.id=a.user_id
    WHERE a.status='pending' ORDER BY a.created_at LIMIT least(greatest(p_limit,1),100)
  ) q),'[]'::jsonb);
END;
$admin_market_appeals$;
REVOKE ALL ON FUNCTION public.admin_market_seller_appeals(integer) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.admin_market_seller_appeals(integer) TO authenticated;

CREATE OR REPLACE FUNCTION public.admin_review_market_seller_appeal(
  p_appeal uuid,p_action text,p_reason text DEFAULT ''
) RETURNS boolean LANGUAGE plpgsql SECURITY DEFINER SET search_path=public,private,pg_temp
AS $admin_market_appeal_review$
DECLARE v_actor uuid; v_user uuid;
BEGIN
  v_actor:=private.require_blink_admin();
  IF p_action NOT IN ('approved','rejected') OR length(trim(coalesce(p_reason,'')))>1000 THEN
    RAISE EXCEPTION 'INVALID_APPEAL_DECISION'; END IF;
  UPDATE private.market_seller_appeals SET status=p_action,reviewer_id=v_actor,
    reviewer_note=trim(p_reason),reviewed_at=now()
  WHERE id=p_appeal AND status='pending' RETURNING user_id INTO v_user;
  IF v_user IS NULL THEN RAISE EXCEPTION 'MARKET_APPEAL_NOT_FOUND'; END IF;
  IF p_action='approved' THEN
    UPDATE private.market_seller_approvals SET decision='pending',
      reason='Appeal accepted; application returned to review.',reviewed_by=NULL,reviewed_at=NULL
    WHERE user_id=v_user;
    UPDATE public.market_seller_profiles SET application_status='submitted',updated_at=now()
      WHERE user_id=v_user AND application_status='rejected';
  END IF;
  INSERT INTO private.market_admin_action_log(actor_id,target_kind,target_id,decision,reason)
    VALUES(v_actor,'seller_appeal',p_appeal,p_action,trim(p_reason));
  INSERT INTO public.activities(recipient_id,actor_id,activity_type,entity_type,message,is_read)
    VALUES(v_user,NULL,'MARKET_MODERATION','market','Your seller appeal was reviewed: '||p_action,false);
  RETURN true;
END;
$admin_market_appeal_review$;
REVOKE ALL ON FUNCTION public.admin_review_market_seller_appeal(uuid,text,text) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.admin_review_market_seller_appeal(uuid,text,text) TO authenticated;

CREATE OR REPLACE FUNCTION public.admin_market_university_requests(p_limit integer DEFAULT 40)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=public,private,pg_temp
AS $admin_market_university_requests$
BEGIN
  PERFORM private.require_blink_admin();
  RETURN coalesce((SELECT jsonb_agg(to_jsonb(q)) FROM (
    SELECT id,institution_name,state,ownership,status,created_at
    FROM public.market_university_requests WHERE status='pending'
    ORDER BY created_at LIMIT least(greatest(p_limit,1),100)
  ) q),'[]'::jsonb);
END;
$admin_market_university_requests$;
REVOKE ALL ON FUNCTION public.admin_market_university_requests(integer) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.admin_market_university_requests(integer) TO authenticated;

CREATE OR REPLACE FUNCTION public.admin_review_market_university_request(
  p_request uuid,p_action text,p_reason text DEFAULT ''
) RETURNS boolean LANGUAGE plpgsql SECURITY DEFINER SET search_path=public,private,pg_temp
AS $admin_market_university_review$
DECLARE v_actor uuid;
BEGIN
  v_actor:=private.require_blink_admin();
  IF p_action NOT IN ('approved','rejected') OR length(trim(coalesce(p_reason,'')))>1000 THEN
    RAISE EXCEPTION 'INVALID_UNIVERSITY_REQUEST_DECISION'; END IF;
  UPDATE public.market_university_requests SET status=p_action,reviewed_by=v_actor,
    review_reason=trim(p_reason),reviewed_at=now()
  WHERE id=p_request AND status='pending';
  IF NOT FOUND THEN RAISE EXCEPTION 'UNIVERSITY_REQUEST_NOT_FOUND'; END IF;
  RETURN true;
END;
$admin_market_university_review$;
REVOKE ALL ON FUNCTION public.admin_review_market_university_request(uuid,text,text) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.admin_review_market_university_request(uuid,text,text) TO authenticated;

-- Public store front projection: contact is omitted unless the seller explicitly
-- chooses to disclose it; all other seller-only profile columns stay private.
CREATE OR REPLACE FUNCTION public.get_market_public_storefront(p_user uuid)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=public,private,pg_temp
AS $market_storefront$
DECLARE v_result jsonb;
BEGIN
  IF auth.uid() IS NULL THEN RAISE EXCEPTION 'AUTHENTICATION_REQUIRED'; END IF;
  IF NOT public.market_seller_has_approval(p_user) THEN
    RETURN jsonb_build_object('found',false);
  END IF;
  SELECT jsonb_build_object(
    'found',true,'seller_id',m.user_id,'store_name',p.seller_store_name,
    'seller_kind',m.seller_kind,'description',m.description,'logo_url',m.logo_url,
    'banner_url',m.banner_url,'university',p.university,'state',m.state,'city',m.city,
    'categories',to_jsonb(m.product_categories),'offers_delivery',m.offers_delivery,
    'offers_pickup',m.offers_campus_pickup,'delivery_areas',to_jsonb(m.delivery_areas),
    'delivery_fee',m.delivery_fee,'operating_hours',m.operating_hours,
    'show_phone',m.show_phone,'show_whatsapp',m.show_whatsapp,
    'phone',CASE WHEN m.show_phone THEN m.phone ELSE NULL END,
    'whatsapp',CASE WHEN m.show_whatsapp THEN m.whatsapp ELSE NULL END
  ) INTO v_result
  FROM public.market_seller_profiles m JOIN public.profiles p ON p.id=m.user_id
  WHERE m.user_id=p_user AND m.application_status='approved';
  RETURN coalesce(v_result,jsonb_build_object('found',false));
END;
$market_storefront$;
REVOKE ALL ON FUNCTION public.get_market_public_storefront(uuid) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.get_market_public_storefront(uuid) TO authenticated;

COMMIT;
