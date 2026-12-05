-- Follow-up applied live as contest_finalization_v1_results_gate.
-- Results can only be finalized once BOTH voting has closed AND results_at has passed (matches
-- the earlier blink_contest_growth_v1 contract: RESULTS_NOT_READY / VOTE_REVIEWS_PENDING).
-- Prize rows are only created for places with a prize amount greater than zero.
create or replace function private.finalize_blink_contest_core(p_contest_id uuid)
returns jsonb language plpgsql security definer set search_path = '' as $fn$
declare
  c public.blink_contests%rowtype;
  v_under int; v_prizes int; v_n int := 0; v_amt int; r record;
begin
  select * into c from public.blink_contests where id = p_contest_id for update;
  if not found then raise exception 'CONTEST_NOT_FOUND'; end if;
  if c.status not in ('published','paused') then
    return jsonb_build_object('finalized', false, 'reason', 'STATUS_' || c.status);
  end if;
  if now() < c.voting_closes_at or now() < c.results_at then raise exception 'RESULTS_NOT_READY'; end if;
  select count(*) into v_under from public.blink_contest_votes
    where contest_id = c.id and review_status = 'under_review';
  if v_under > 0 then raise exception 'VOTE_REVIEWS_PENDING'; end if;
  select count(*) into v_prizes from public.blink_contest_prizes where contest_id = c.id;
  if v_prizes = 0 then
    for r in
      select e.id as entry_id, e.user_id
      from public.blink_contest_entries e
      left join public.blink_contest_votes v
        on v.entry_id = e.id and v.contest_id = e.contest_id and v.review_status = 'valid'
      where e.contest_id = c.id and e.status = 'approved'
      group by e.id, e.user_id, e.submitted_at
      having count(v.id) > 0
      order by count(v.id) desc, e.submitted_at asc, e.id asc
      limit 3
    loop
      v_n := v_n + 1;
      v_amt := case v_n when 1 then c.prize_first when 2 then c.prize_second else c.prize_third end;
      if coalesce(v_amt, 0) > 0 then
        insert into public.blink_contest_prizes (contest_id, entry_id, user_id, place, amount_ngn, payment_status)
        values (c.id, r.entry_id, r.user_id, v_n, v_amt, 'pending');
      end if;
    end loop;
  end if;
  update public.blink_contests set status = 'completed', updated_at = now() where id = c.id;
  begin
    insert into public.notifications (user_id, type, text, sub_text, target_type, target_id, metadata)
    select e.user_id, 'system',
           case when p.place is not null then 'You placed #' || p.place || ' in ' || c.title
                else 'Results are in for ' || c.title end,
           'Open Contest to see the final leaderboard.', 'contest', c.id,
           jsonb_build_object('contest_id', c.id, 'place', p.place)
    from public.blink_contest_entries e
    left join public.blink_contest_prizes p on p.contest_id = c.id and p.entry_id = e.id
    where e.contest_id = c.id and e.status = 'approved';
  exception when others then
    null;
  end;
  return jsonb_build_object('status', 'completed', 'winner_count', v_n);
end $fn$;

revoke all on function private.finalize_blink_contest_core(uuid) from public, anon, authenticated;
