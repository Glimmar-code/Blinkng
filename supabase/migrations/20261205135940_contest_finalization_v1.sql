-- Stage 1: automatic contest finalization with admin override. Additive only.
-- Applied to the live Blink project as migration 20261205135940 (contest_finalization_v1).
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
  if now() < c.voting_closes_at then raise exception 'CONTEST_STILL_OPEN'; end if;
  select count(*) into v_under from public.blink_contest_votes
    where contest_id = c.id and review_status = 'under_review';
  if v_under > 0 then
    return jsonb_build_object('finalized', false, 'reason', 'VOTES_UNDER_REVIEW', 'count', v_under);
  end if;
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
      insert into public.blink_contest_prizes (contest_id, entry_id, user_id, place, amount_ngn, payment_status)
      values (c.id, r.entry_id, r.user_id, v_n, coalesce(v_amt, 0), 'pending');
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
  return jsonb_build_object('finalized', true, 'contest_id', c.id, 'winners', v_n);
end $fn$;

create or replace function private.finalize_due_blink_contests()
returns int language plpgsql security definer set search_path = '' as $fn$
declare r record; n int := 0;
begin
  -- Only contests whose results time is on or after 2026-12-05 are auto-finalized,
  -- so older overdue contests are left for an admin to decide.
  for r in select id from public.blink_contests
           where status = 'published' and results_at <= now() and results_at >= timestamptz '2026-12-05 00:00+00'
  loop
    begin
      perform private.finalize_blink_contest_core(r.id);
      n := n + 1;
    exception when others then
      null;
    end;
  end loop;
  return n;
end $fn$;

create or replace function public.admin_finalize_blink_contest(p_contest_id uuid)
returns jsonb language plpgsql security definer set search_path = '' as $fn$
begin
  perform private.require_blink_admin();
  return private.finalize_blink_contest_core(p_contest_id);
end $fn$;

revoke all on function private.finalize_blink_contest_core(uuid) from public, anon, authenticated;
revoke all on function private.finalize_due_blink_contests() from public, anon, authenticated;
revoke all on function public.admin_finalize_blink_contest(uuid) from public, anon;
grant execute on function public.admin_finalize_blink_contest(uuid) to authenticated;

select cron.schedule('blink-finalize-due-contests', '*/5 * * * *', 'select private.finalize_due_blink_contests();');
