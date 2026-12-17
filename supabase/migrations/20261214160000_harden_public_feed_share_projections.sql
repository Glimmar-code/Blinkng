-- Stage 3: public web/share projections must exclude moderated and expired posts.
-- Keep the existing explicit EVERYONE audience and private-account restrictions.
-- This is a narrow hardening change; it does not expose private media or alter storage.

do $migration$
declare
  v_source text;
  v_before text;
  v_after text;
begin
  v_source := pg_get_functiondef('public.get_public_web_content(uuid,text)'::regprocedure);
  v_before := $old$
       and fp.is_active = true
       and upper(coalesce(fp.audience, 'EVERYONE')) = 'EVERYONE'
$old$;
  v_after := $new$
       and fp.is_active = true
       and coalesce(fp.is_flagged,false) = false
       and (fp.expires_at is null or fp.expires_at > now())
       and upper(coalesce(fp.audience, 'EVERYONE')) = 'EVERYONE'
$new$;
  if v_source is null or position(v_before in v_source)=0 then
    raise exception 'PUBLIC_WEB_CONTENT_SOURCE_DRIFT';
  end if;
  v_source := replace(v_source,v_before,v_after);
  execute v_source;

  v_source := pg_get_functiondef('public.get_public_web_profile(text)'::regprocedure);
  v_before := $old$
           where fp.user_id = v_profile.id
             and fp.is_active = true
             and upper(coalesce(fp.audience, 'EVERYONE')) = 'EVERYONE'
$old$;
  v_after := $new$
           where fp.user_id = v_profile.id
             and fp.is_active = true
             and coalesce(fp.is_flagged,false) = false
             and (fp.expires_at is null or fp.expires_at > now())
             and upper(coalesce(fp.audience, 'EVERYONE')) = 'EVERYONE'
$new$;
  if v_source is null or position(v_before in v_source)=0 then
    raise exception 'PUBLIC_WEB_PROFILE_SOURCE_DRIFT';
  end if;
  v_source := replace(v_source,v_before,v_after);
  execute v_source;
end;
$migration$;
