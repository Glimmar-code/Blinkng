do $migration$
declare
  v_oid regprocedure := 'private_ranking.get_discovery_feed(integer,integer,timestamptz,numeric,numeric,numeric,numeric,numeric)'::regprocedure;
  v_source text := pg_get_functiondef(v_oid);
  v_old text := ') * c.verification_multiplier * c.cold_start_multiplier * private_ranking.active_blink_boost_factor(c.post_id,p_as_of) + private_ranking.viewer_personalization_bonus(v_user,c.post_id,c.creator_id,p_as_of) + case when private.is_blink_owner_id(c.creator_id) then 1000000000::numeric else 0::numeric end as final_score';
  v_new text := ') * c.verification_multiplier * c.cold_start_multiplier * coalesce(private_ranking.active_blink_boost_factor(c.post_id,p_as_of),1::numeric) + coalesce(private_ranking.viewer_personalization_bonus(v_user,c.post_id,c.creator_id,p_as_of),0::numeric) + case when private.is_blink_owner_id(c.creator_id) then 1000000000::numeric else 0::numeric end as final_score';
begin
  if position('coalesce(private_ranking.viewer_personalization_bonus(v_user,c.post_id,c.creator_id,p_as_of),0::numeric)' in v_source)>0
     and position('coalesce(private_ranking.active_blink_boost_factor(c.post_id,p_as_of),1::numeric)' in v_source)>0 then return; end if;
  if position(v_old in v_source)=0 or length(v_source)-length(replace(v_source,v_old,''))<>length(v_old) then
    raise exception 'DISCOVERY_SCORE_EXPRESSION_SOURCE_DRIFT';
  end if;
  v_source:=replace(v_source,v_old,v_new);
  execute v_source;
end;
$migration$;
