-- Stage 2: make discovery and feed telemetry use the canonical audience guard.
-- The discovery RPCs are SECURITY DEFINER and do not inherit feed_posts RLS.
-- Keep their existing private-account, block, mute, expiry and preference filters;
-- replace only their duplicated audience predicates with the shared helper.
-- Testlab first: do not apply this migration to production before CI review.

do $migration$
declare
  v_source text;
  v_before text;
  v_after text;
begin
  -- Cursor-based For You discovery.
  v_source := pg_get_functiondef(
    'private_ranking.get_discovery_feed(integer,numeric,uuid,timestamptz,uuid,text)'::regprocedure
  );
  v_before := $old$
    and (
      fp.user_id=cfg.viewer_id
      or lower(coalesce(fp.audience,'everyone')) in ('everyone','public')
      or (lower(coalesce(fp.audience,'')) in ('followers','following') and exists (
        select 1 from public.follows f where f.follower_id=cfg.viewer_id and f.following_id=fp.user_id
      ))
      or (lower(coalesce(fp.audience,''))='university'
          and nullif(lower(me.university),'')=nullif(lower(ap.university),''))
      or (lower(coalesce(fp.audience,''))='faculty'
          and nullif(lower(me.faculty),'')=nullif(lower(ap.faculty),''))
    )
$old$;
  v_after := $new$
    and public.blink_can_view_feed_post(fp.id)
$new$;
  if v_source is null or position(v_before in v_source)=0 then
    raise exception 'FEED_AUDIENCE_DISCOVERY_SOURCE_DRIFT';
  end if;
  v_source := replace(v_source,v_before,v_after);
  execute v_source;

  -- Impression telemetry must not record exposures for content the viewer
  -- cannot read. Retain private-account, block, mute and preference checks.
  v_source := pg_get_functiondef(
    'public.record_feed_impressions(text,uuid[],uuid)'::regprocedure
  );
  v_before := $old$
         and (
           fp.user_id = v_user
           or lower(coalesce(fp.audience,'everyone')) in ('everyone','public')
           or (lower(coalesce(fp.audience,'')) in ('followers','following') and exists (
             select 1 from public.follows f
              where f.follower_id = v_user and f.following_id = fp.user_id
           ))
           or (lower(coalesce(fp.audience,'')) = 'university'
               and exists (select 1 from public.profiles me where me.id=v_user
                 and nullif(lower(me.university),'')=nullif(lower(author.university),'')))
           or (lower(coalesce(fp.audience,'')) = 'faculty'
               and exists (select 1 from public.profiles me where me.id=v_user
                 and nullif(lower(me.faculty),'')=nullif(lower(author.faculty),'')))
         )
$old$;
  v_after := $new$
         and public.blink_can_view_feed_post(fp.id)
$new$;
  if v_source is null or position(v_before in v_source)=0 then
    raise exception 'FEED_AUDIENCE_IMPRESSION_SOURCE_DRIFT';
  end if;
  v_source := replace(v_source,v_before,v_after);
  execute v_source;

  -- Reel watch telemetry must reject the same hidden/inactive/blocked content.
  v_source := pg_get_functiondef(
    'public.record_reel_engagement(uuid,integer,integer,uuid,boolean,boolean)'::regprocedure
  );
  v_before := $old$
      and (
        lower(coalesce(fp.audience,'everyone')) in ('everyone','public')
        or (lower(coalesce(fp.audience,'')) in ('followers','following') and exists (
          select 1 from public.follows f where f.follower_id=v_viewer and f.following_id=fp.user_id
        ))
        or (lower(coalesce(fp.audience,''))='university' and exists (
          select 1 from public.profiles me join public.profiles author on author.id=fp.user_id
          where me.id=v_viewer and nullif(lower(me.university),'')=nullif(lower(author.university),'')
        ))
        or (lower(coalesce(fp.audience,''))='faculty' and exists (
          select 1 from public.profiles me join public.profiles author on author.id=fp.user_id
          where me.id=v_viewer and nullif(lower(me.faculty),'')=nullif(lower(author.faculty),'')
        ))
      )
$old$;
  v_after := $new$
      and public.blink_can_view_feed_post(fp.id)
$new$;
  if v_source is null or position(v_before in v_source)=0 then
    raise exception 'FEED_AUDIENCE_REEL_SOURCE_DRIFT';
  end if;
  v_source := replace(v_source,v_before,v_after);
  execute v_source;
end;
$migration$;
