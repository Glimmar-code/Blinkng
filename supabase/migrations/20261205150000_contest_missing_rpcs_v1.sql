-- Applied live as contest_missing_rpcs_v1. Additive only.
-- Adds the contest RPCs/tables the Android app already calls but the live DB was missing.
-- Does NOT replace vote_blink_contest, admin_save_blink_contest or list_blink_contests and does NOT seed topics.
-- Source: pieces of 20261028200000_blink_contest_growth_v1.sql and 20261101180000_blink_contest_topics_history.sql
-- (the full files were not applied: they replace live functions and the topics file is marked Testlab-only).

create table if not exists public.blink_contest_shares (
  id uuid primary key default gen_random_uuid(),
  contest_id uuid not null,
  entry_id uuid not null,
  sharer_id uuid not null references auth.users(id) on delete cascade,
  channel text not null default 'other' check (channel in ('native','copy','whatsapp','desktop','other')),
  created_at timestamptz not null default now(),
  foreign key (contest_id,entry_id) references public.blink_contest_entries(contest_id,id)
);
create index if not exists blink_contest_shares_entry_idx on public.blink_contest_shares(contest_id,entry_id,created_at desc);
create index if not exists blink_contest_shares_sharer_idx on public.blink_contest_shares(sharer_id,created_at desc);
alter table public.blink_contest_shares enable row level security;
revoke all on table public.blink_contest_shares from public,anon,authenticated;
grant select, insert, update, delete on table public.blink_contest_shares to service_role;

create table if not exists public.blink_contest_vote_audit (
  id uuid primary key default gen_random_uuid(),
  contest_id uuid not null references public.blink_contests(id) on delete restrict,
  vote_id uuid not null references public.blink_contest_votes(id) on delete restrict,
  previous_status text,
  next_status text not null,
  reason text not null,
  actor_id uuid references auth.users(id),
  created_at timestamptz not null default now()
);
create index if not exists blink_contest_vote_audit_idx on public.blink_contest_vote_audit(contest_id,created_at desc);
alter table public.blink_contest_vote_audit enable row level security;
revoke all on table public.blink_contest_vote_audit from public,anon,authenticated;
grant select, insert on table public.blink_contest_vote_audit to service_role;

-- Functions: record_blink_contest_share, admin_review_blink_contest_vote, admin_blink_contest_insights,
-- admin_record_blink_contest_prize come verbatim from 20261028200000_blink_contest_growth_v1.sql (created with
-- create or replace). get_blink_contest_topic, get_blink_contest_participant_profile, follow_blink_contest_topic,
-- unfollow_blink_contest_topic come verbatim from 20261101180000_blink_contest_topics_history.sql, except that
-- unfollow now also requires a signed-in user. See the live Supabase migration history for the exact applied text.

-- Permanent history snapshot when a contest becomes completed:
create or replace function private.blink_snapshot_contest_history()
returns trigger language plpgsql security definer set search_path='' as $$
begin
  if new.status='completed' and old.status is distinct from 'completed' then
    insert into public.blink_contest_history_participants(
      contest_id,entry_id,user_id,username,avatar_url,votes,final_place,prize_ngn)
    select new.id,e.id,e.user_id,coalesce(p.username,'Former BLINK user'),
      p.avatar_url,count(v.id) filter(where v.review_status='valid')::integer,
      w.place,coalesce(w.amount_ngn,0)
    from public.blink_contest_entries e
    left join public.profiles p on p.id=e.user_id
    left join public.blink_contest_votes v on v.entry_id=e.id and v.review_status='valid'
    left join public.blink_contest_prizes w on w.contest_id=e.contest_id and w.entry_id=e.id
    where e.contest_id=new.id and e.status in ('approved','disqualified')
    group by e.id,e.user_id,p.username,p.avatar_url,w.place,w.amount_ngn
    on conflict(contest_id,entry_id) do nothing;
  end if;
  return new;
end; $$;
revoke all on function private.blink_snapshot_contest_history() from public,anon,authenticated;
drop trigger if exists blink_contest_snapshot_history on public.blink_contests;
create trigger blink_contest_snapshot_history
after update of status on public.blink_contests
for each row execute function private.blink_snapshot_contest_history();

-- Grants: all eight RPCs are revoked from public/anon and granted to authenticated only.
