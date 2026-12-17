-- Stage 6: enforce audience visibility inside SECURITY DEFINER engagement RPCs.
-- These functions bypass table RLS, so the caller's post visibility must be
-- checked explicitly before changing repost state or recording a view.
-- Testlab only; fail closed if the upstream function source has drifted.

begin;

do $migration$
declare
  v_source text;
  v_before text;
  v_after text;
begin
  v_source := pg_get_functiondef('public.toggle_post_repost(uuid)'::regprocedure);
  v_before := $old$and fp.is_active = true;$old$;
  v_after := $new$and fp.is_active = true
    and public.blink_can_view_feed_post(fp.id);$new$;
  if v_source is null or position(v_before in v_source) = 0 then
    raise exception 'REPOST_AUDIENCE_SOURCE_DRIFT';
  end if;
  v_source := replace(v_source, v_before, v_after);
  if v_source = pg_get_functiondef('public.toggle_post_repost(uuid)'::regprocedure) then
    raise exception 'REPOST_AUDIENCE_REWRITE_FAILED';
  end if;
  execute v_source;

  v_source := pg_get_functiondef('public.record_post_view(uuid)'::regprocedure);
  v_before := $old$and fp.is_active = true;$old$;
  v_after := $new$and fp.is_active = true
      and public.blink_can_view_feed_post(fp.id);$new$;
  if v_source is null or position(v_before in v_source) = 0 then
    raise exception 'POST_VIEW_AUDIENCE_SOURCE_DRIFT';
  end if;
  v_source := replace(v_source, v_before, v_after);
  execute v_source;
end;
$migration$;

commit;
