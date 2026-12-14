-- Stage 4: apply feed audience visibility to comments, not just feed cards.
-- Direct comments REST reads are protected by restrictive RLS; the SECURITY
-- DEFINER thread RPC and comment-write trigger enforce the same predicate.
-- Testlab only. Abort if upstream function bodies drift.

begin;

drop policy if exists comments_post_audience_guard on public.comments;
create policy comments_post_audience_guard
on public.comments
as restrictive
for select
to authenticated
using (public.blink_can_view_feed_post(post_id));

-- UPDATE triggers can return early before validating audience. Restrict both
-- the existing row and the resulting row so hidden comments cannot be edited
-- by UUID and cannot be moved onto a hidden parent post.
drop policy if exists comments_update_post_audience_guard on public.comments;
create policy comments_update_post_audience_guard
on public.comments
as restrictive
for update
to authenticated
using (public.blink_can_view_feed_post(post_id))
with check (public.blink_can_view_feed_post(post_id));

do $migration$
declare
  v_source text;
  v_before text;
  v_after text;
begin
  -- SECURITY DEFINER comment-thread projection must not reveal replies for a
  -- post the viewer cannot see.
  v_source := pg_get_functiondef('public.get_post_comments(uuid)'::regprocedure);
  v_before := $old$WHERE c.post_id = p_post_id$old$;
  v_after := $new$WHERE c.post_id = p_post_id
    AND public.blink_can_view_feed_post(c.post_id)$new$;
  if v_source is null or position(v_before in v_source) = 0 then
    raise exception 'COMMENT_THREAD_AUDIENCE_SOURCE_DRIFT';
  end if;
  v_source := replace(v_source, v_before, v_after);
  execute v_source;

  -- The SECURITY DEFINER validation trigger must reject writes against a post
  -- outside the caller's audience, even if the caller knows its UUID.
  v_source := pg_get_functiondef('public.validate_comment_write()'::regprocedure);
  v_before := $old$IF NOT coalesce(v_comments_allowed, true) THEN$old$;
  v_after := $new$IF NOT public.blink_can_view_feed_post(NEW.post_id) THEN
    RAISE EXCEPTION 'POST_NOT_FOUND';
  END IF;
  IF NOT coalesce(v_comments_allowed, true) THEN$new$;
  if v_source is null or position(v_before in v_source) = 0 then
    raise exception 'COMMENT_WRITE_AUDIENCE_SOURCE_DRIFT';
  end if;
  v_source := replace(v_source, v_before, v_after);
  execute v_source;
end;
$migration$;

commit;
