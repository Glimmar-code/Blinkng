-- Remove per-candidate post/profile/view lookups from the cursor-based feed ranker.
-- This idempotent source migration is retained alongside the production reconciliation migration.
-- Preserve the existing organic-velocity and verification formulas, but aggregate
-- early post views once across the bounded candidate page and calculate both
-- multipliers from the candidate projection.
begin;
set local lock_timeout = '5s';
set local statement_timeout = '30s';

do $migration$
declare
  v_oid regprocedure :=
    'public.get_ranked_feed_page(text,integer,numeric,timestamptz,uuid,timestamptz)'::regprocedure;
  v_source text := pg_get_functiondef(v_oid);
  v_organic_anchor text := 'public.creator_' || 'organic_distribution_factor(c.id,c.rank_as_of)';
  v_badge_anchor text := 'public.creator_' || 'badge_distribution_factor(c.id)';
  v_next text;
begin
  -- Production may already have this optimization through a later live migration.
  -- Treat that state as applied rather than rewriting the score expression twice.
  if position('early_views as materialized' in v_source) > 0
     and position('author_verification_badge' in v_source) > 0
     and position(v_organic_anchor in v_source) = 0
     and position(v_badge_anchor in v_source) = 0 then
    return;
  end if;
  v_next := replace(
    v_source,
    E'    ap.is_verified as author_verified,\n    ap.follower_count as author_followers,',
    E'    ap.is_verified as author_verified,\n    ap.follower_count as author_followers,\n    ap.verification_badge as author_verification_badge,\n    ap.verification_tier as author_verification_tier,'
  );
  if v_next = v_source then
    raise exception 'RANKED_FEED_AUTHOR_FACTOR_ANCHOR_MISSING';
  end if;
  v_source := v_next;

  v_next := replace(
    v_source,
    E'),\ncomponents as (',
    E'),\nearly_views as materialized (\n  select pv.post_id, count(*)::numeric as unique_viewers\n  from public.post_views pv\n  join candidates c on c.id=pv.post_id\n  cross join cfg\n  where pv.created_at >= c.created_at\n    and pv.created_at <= least(c.created_at + interval ''20 minutes'', cfg.rank_as_of)\n  group by pv.post_id\n),\ncomponents as ('
  );
  if v_next = v_source then
    raise exception 'RANKED_FEED_COMPONENT_CTE_ANCHOR_MISSING';
  end if;
  v_source := v_next;

  v_next := replace(
    v_source,
    E'  select\n    c.*,\n    30.0 * exp(',
    E'  select\n    c.*,\n    coalesce(ev.unique_viewers,0)::numeric as early_unique_views,\n    30.0 * exp('
  );
  if v_next = v_source then
    raise exception 'RANKED_FEED_COMPONENT_PROJECTION_ANCHOR_MISSING';
  end if;
  v_source := v_next;

  v_next := replace(
    v_source,
    E'  left join exposure ex on ex.target_key=c.id::text\n),',
    E'  left join exposure ex on ex.target_key=c.id::text\n  left join early_views ev on ev.post_id=c.id\n),'
  );
  if v_next = v_source then
    raise exception 'RANKED_FEED_COMPONENT_JOIN_ANCHOR_MISSING';
  end if;
  v_source := v_next;

  v_next := replace(
    v_source,
    E'      + exploration_component - exposure_penalty)\n      * public.creator_organic_distribution_factor(c.id,c.rank_as_of)\n      * public.creator_badge_distribution_factor(c.id) as base_score',
    E'      + exploration_component - exposure_penalty)\n      * coalesce(round(\n          (1::numeric + least(0.60::numeric,\n            ln(1::numeric + greatest(coalesce(c.author_followers,0),0)::numeric) * 0.05::numeric))\n          * (1::numeric + least(1.50::numeric,\n            ln(1::numeric + (c.early_unique_views / greatest(\n              1::numeric, least(20::numeric,\n                extract(epoch from (c.rank_as_of-c.created_at))::numeric / 60::numeric)\n            ))) * 0.35::numeric\n            + ln(1::numeric + c.early_unique_views) * 0.08::numeric)),\n          6), 1::numeric)\n      * case\n          when upper(coalesce(c.author_verification_badge,''''))=''GOLD''\n            or upper(coalesce(c.author_verification_tier::text,''''))=''GOLD'' then 5::numeric\n          when upper(coalesce(c.author_verification_badge,''''))=''BLUE''\n            or upper(coalesce(c.author_verification_tier::text,''''))=''STANDARD''\n            or coalesce(c.author_verified,false) then 3::numeric\n          else 1::numeric\n        end as base_score'
  );
  if v_next = v_source then
    raise exception 'RANKED_FEED_DISTRIBUTION_FACTOR_ANCHOR_MISSING';
  end if;

  execute v_next;
end;
$migration$;

commit;
