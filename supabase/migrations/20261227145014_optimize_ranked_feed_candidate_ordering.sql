do $migration$
declare
  v_oid regprocedure := 'private_ranking.get_discovery_feed(integer,integer,timestamptz,numeric,numeric,numeric,numeric,numeric)'::regprocedure;
  v_source text := pg_get_functiondef(v_oid);
  v_marker text := E'  for v_position in 1..v_target_count loop';
  v_rewrite text := E'  -- BLINK_TIMEOUT_RANKED_TEMP_INDEXES\n'
    || E'  create index discovery_candidates_score_idx\n'
    || E'    on pg_temp.discovery_candidates(feed_score desc, created_at desc, post_id desc);\n'
    || E'  create index discovery_candidates_lane_idx\n'
    || E'    on pg_temp.discovery_candidates(is_reel, creator_tier, feed_score desc, created_at desc, post_id desc);\n'
    || E'  analyze pg_temp.discovery_candidates;\n\n' || v_marker;
begin
  if v_source is null then raise exception 'DISCOVERY_FEED_FUNCTION_MISSING'; end if;
  if position('BLINK_TIMEOUT_RANKED_TEMP_INDEXES' in v_source)>0 then
    if position('discovery_candidates_score_idx' in v_source)=0 or position('discovery_candidates_lane_idx' in v_source)=0 then
      raise exception 'DISCOVERY_TEMP_INDEX_MARKER_INCOMPLETE';
    end if;
    return;
  end if;
  if position(v_marker in v_source)=0
     or length(v_source)-length(replace(v_source,v_marker,''))<>length(v_marker) then
    raise exception 'DISCOVERY_FEED_SELECTION_SOURCE_DRIFT';
  end if;
  v_source:=replace(v_source,v_marker,v_rewrite);
  execute v_source;
end;
$migration$;
