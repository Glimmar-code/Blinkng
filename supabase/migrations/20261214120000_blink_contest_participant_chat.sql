-- BLINK contest participant threads: isolated, entry-scoped messaging and moderation.
-- Drafted from the verified live schema. Do not apply to production until local migration
-- replay and SQL integration tests pass in an isolated Testlab database.
-- destructive-change-reviewed
-- rollback-plan: drop the six RPCs in reverse dependency order, then drop the four newly-created
-- chat tables (reports, pins, moderation audit, messages); no pre-existing table or data is altered.
begin;

create table public.blink_contest_messages (
  id uuid primary key default gen_random_uuid(),
  entry_id uuid not null references public.blink_contest_entries(id) on delete restrict,
  author_id uuid not null references auth.users(id) on delete restrict,
  content text not null check (length(btrim(content)) between 1 and 1000),
  moderation_status text not null default 'visible'
    check (moderation_status in ('visible','hidden','removed')),
  request_id uuid not null,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique (entry_id,id),
  unique (entry_id,author_id,request_id)
);
create index blink_contest_messages_thread_page_idx
  on public.blink_contest_messages(entry_id,created_at desc,id desc)
  where moderation_status='visible';
create index blink_contest_messages_author_time_idx
  on public.blink_contest_messages(author_id,created_at desc);
alter table public.blink_contest_messages enable row level security;
revoke all on table public.blink_contest_messages from public,anon,authenticated;
grant select,insert,update,delete on table public.blink_contest_messages to service_role;

create table public.blink_contest_thread_pins (
  entry_id uuid primary key references public.blink_contest_entries(id) on delete restrict,
  message_id uuid not null,
  pinned_by uuid not null references auth.users(id) on delete restrict,
  pinned_at timestamptz not null default now(),
  foreign key (entry_id,message_id)
    references public.blink_contest_messages(entry_id,id) on delete restrict
);
alter table public.blink_contest_thread_pins enable row level security;
revoke all on table public.blink_contest_thread_pins from public,anon,authenticated;
grant select,insert,update,delete on table public.blink_contest_thread_pins to service_role;

create table public.blink_contest_message_reports (
  id uuid primary key default gen_random_uuid(),
  message_id uuid not null references public.blink_contest_messages(id) on delete restrict,
  entry_id uuid not null references public.blink_contest_entries(id) on delete restrict,
  reporter_id uuid not null references auth.users(id) on delete restrict,
  reason text not null check (length(btrim(reason)) between 8 and 500),
  status text not null default 'open' check (status in ('open','reviewed','dismissed','actioned')),
  created_at timestamptz not null default now(),
  reviewed_at timestamptz,
  reviewed_by uuid references auth.users(id) on delete restrict,
  unique(message_id,reporter_id),
  foreign key(entry_id,message_id)
    references public.blink_contest_messages(entry_id,id) on delete restrict
);
create index blink_contest_message_reports_queue_idx
  on public.blink_contest_message_reports(status,created_at);
alter table public.blink_contest_message_reports enable row level security;
revoke all on table public.blink_contest_message_reports from public,anon,authenticated;
grant select,insert,update on table public.blink_contest_message_reports to service_role;

create table public.blink_contest_message_moderation_audit (
  id uuid primary key default gen_random_uuid(),
  message_id uuid not null references public.blink_contest_messages(id) on delete restrict,
  actor_id uuid not null references auth.users(id) on delete restrict,
  previous_status text not null,
  next_status text not null check (next_status in ('visible','hidden','removed')),
  reason text not null check (length(btrim(reason)) between 8 and 500),
  created_at timestamptz not null default now()
);
alter table public.blink_contest_message_moderation_audit enable row level security;
revoke all on table public.blink_contest_message_moderation_audit from public,anon,authenticated;
grant select,insert on table public.blink_contest_message_moderation_audit to service_role;

create or replace function public.get_blink_contest_thread(
  p_entry_id uuid, p_before_created_at timestamptz default null,
  p_before_id uuid default null, p_limit integer default 30
) returns jsonb
language plpgsql stable security definer set search_path='' as $$
declare
  v_uid uuid := auth.uid();
  v_limit integer := least(greatest(coalesce(p_limit,30),1),50);
  v_result jsonb;
begin
  if v_uid is null then raise exception 'AUTH_REQUIRED' using errcode='42501'; end if;
  if not exists (
    select 1 from public.blink_contest_entries e
    join public.blink_contests c on c.id=e.contest_id
    where e.id=p_entry_id and e.status='approved'
      and c.status in ('published','paused','completed')
  ) then raise exception 'CONTEST_THREAD_NOT_AVAILABLE' using errcode='22023'; end if;

  with page as (
    select m.id,m.entry_id,m.author_id,m.content,m.created_at,
           p.username,coalesce(nullif(p.full_name,''),p.username) as full_name,p.avatar_url
    from public.blink_contest_messages m
    join public.profiles p on p.id=m.author_id
    where m.entry_id=p_entry_id and m.moderation_status='visible'
      and (p_before_created_at is null or
        (m.created_at,m.id)<(p_before_created_at,coalesce(p_before_id,'ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid)))
      and not exists (
        select 1 from public.blocks b
        where (b.blocker_id=v_uid and b.blocked_id=m.author_id)
           or (b.blocker_id=m.author_id and b.blocked_id=v_uid)
      )
    order by m.created_at desc,m.id desc limit v_limit
  )
  select jsonb_build_object(
    'messages',coalesce((select jsonb_agg(jsonb_build_object(
      'id',p.id,'entry_id',p.entry_id,'author_id',p.author_id,
      'username',p.username,'full_name',p.full_name,'avatar_url',p.avatar_url,
      'content',p.content,'created_at',p.created_at,
      'is_mine',(p.author_id=v_uid)
    ) order by p.created_at,p.id) from page p),'[]'::jsonb),
    'pin',(select jsonb_build_object('message_id',pin.message_id,'pinned_at',pin.pinned_at)
      from public.blink_contest_thread_pins pin
      join public.blink_contest_messages m on m.entry_id=pin.entry_id and m.id=pin.message_id
      where pin.entry_id=p_entry_id and m.moderation_status='visible'
        and not exists (
          select 1 from public.blocks b
          where (b.blocker_id=v_uid and b.blocked_id=m.author_id)
             or (b.blocker_id=m.author_id and b.blocked_id=v_uid)
        ))
  ) into v_result;
  return v_result;
end; $$;

create or replace function public.send_blink_contest_message(
  p_entry_id uuid,p_content text,p_request_id uuid
) returns jsonb
language plpgsql security definer set search_path='' as $$
declare
  v_uid uuid := auth.uid();
  v_content text := btrim(coalesce(p_content,''));
  v_message public.blink_contest_messages%rowtype;
  v_owner uuid;
  v_contest_status text;
  v_closes timestamptz;
begin
  if v_uid is null then raise exception 'AUTH_REQUIRED' using errcode='42501'; end if;
  if p_request_id is null then raise exception 'REQUEST_ID_REQUIRED' using errcode='22023'; end if;
  if length(v_content) not between 1 and 1000 then
    raise exception 'MESSAGE_LENGTH_INVALID' using errcode='22023';
  end if;
  select e.user_id,c.status,c.voting_closes_at into v_owner,v_contest_status,v_closes
  from public.blink_contest_entries e join public.blink_contests c on c.id=e.contest_id
  where e.id=p_entry_id and e.status='approved';
  if not found then raise exception 'CONTEST_THREAD_NOT_AVAILABLE' using errcode='22023'; end if;
  if v_contest_status<>'published' or now()>=v_closes then
    raise exception 'CONTEST_THREAD_READ_ONLY' using errcode='22023';
  end if;
  if exists(select 1 from public.blocks b where
    (b.blocker_id=v_uid and b.blocked_id=v_owner) or
    (b.blocker_id=v_owner and b.blocked_id=v_uid)) then
    raise exception 'USER_BLOCKED' using errcode='42501';
  end if;

  -- Serialize per-author sends so concurrent clients cannot bypass the 8/minute cap.
  perform pg_advisory_xact_lock(hashtextextended(v_uid::text,731902));
  select * into v_message from public.blink_contest_messages
    where entry_id=p_entry_id and author_id=v_uid and request_id=p_request_id;
  if not found then
    if (select count(*) from public.blink_contest_messages
        where author_id=v_uid and created_at>now()-interval '1 minute')>=8 then
      raise exception 'MESSAGE_RATE_LIMITED' using errcode='22023';
    end if;
    insert into public.blink_contest_messages(entry_id,author_id,content,request_id)
      values(p_entry_id,v_uid,v_content,p_request_id) returning * into v_message;
  end if;
  return jsonb_build_object('id',v_message.id,'entry_id',v_message.entry_id,
    'author_id',v_message.author_id,'content',v_message.content,
    'moderation_status',v_message.moderation_status,'created_at',v_message.created_at);
end; $$;

create or replace function public.set_blink_contest_thread_pin(
  p_entry_id uuid,p_message_id uuid default null
) returns jsonb
language plpgsql security definer set search_path='' as $$
declare v_uid uuid := auth.uid(); v_owner uuid;
begin
  if v_uid is null then raise exception 'AUTH_REQUIRED' using errcode='42501'; end if;
  select user_id into v_owner from public.blink_contest_entries
    where id=p_entry_id and status='approved';
  if not found then raise exception 'CONTEST_THREAD_NOT_AVAILABLE' using errcode='22023'; end if;
  if v_owner<>v_uid then raise exception 'THREAD_OWNER_ONLY' using errcode='42501'; end if;
  if p_message_id is null then
    delete from public.blink_contest_thread_pins where entry_id=p_entry_id;
    return jsonb_build_object('pinned',false);
  end if;
  if not exists(select 1 from public.blink_contest_messages m
      where m.id=p_message_id and m.entry_id=p_entry_id and m.moderation_status='visible'
        and not exists (
          select 1 from public.blocks b
          where (b.blocker_id=v_uid and b.blocked_id=m.author_id)
             or (b.blocker_id=m.author_id and b.blocked_id=v_uid)
        )) then
    raise exception 'PIN_MESSAGE_NOT_AVAILABLE' using errcode='22023';
  end if;
  insert into public.blink_contest_thread_pins(entry_id,message_id,pinned_by)
    values(p_entry_id,p_message_id,v_uid)
    on conflict(entry_id) do update set message_id=excluded.message_id,
      pinned_by=excluded.pinned_by,pinned_at=now();
  return jsonb_build_object('pinned',true,'message_id',p_message_id);
end; $$;

create or replace function public.report_blink_contest_message(
  p_message_id uuid,p_reason text
) returns jsonb
language plpgsql security definer set search_path='' as $$
declare v_uid uuid := auth.uid(); v_entry uuid; v_author uuid; v_report uuid;
  v_reason text := btrim(coalesce(p_reason,''));
begin
  if v_uid is null then raise exception 'AUTH_REQUIRED' using errcode='42501'; end if;
  if length(v_reason) not between 8 and 500 then
    raise exception 'REPORT_REASON_INVALID' using errcode='22023';
  end if;
  select entry_id,author_id into v_entry,v_author from public.blink_contest_messages
    where id=p_message_id;
  if not found then raise exception 'MESSAGE_NOT_FOUND' using errcode='22023'; end if;
  if v_author=v_uid then raise exception 'CANNOT_REPORT_OWN_MESSAGE' using errcode='22023'; end if;
  insert into public.blink_contest_message_reports(message_id,entry_id,reporter_id,reason)
    values(p_message_id,v_entry,v_uid,v_reason)
    on conflict(message_id,reporter_id) do nothing returning id into v_report;
  if v_report is null then
    select id into v_report from public.blink_contest_message_reports
      where message_id=p_message_id and reporter_id=v_uid;
  end if;
  return jsonb_build_object('report_id',v_report,'status','received');
end; $$;

create or replace function public.admin_list_blink_contest_message_reports(
  p_limit integer default 50,p_offset integer default 0
) returns jsonb
language plpgsql stable security definer set search_path='' as $$
declare v_actor uuid := private.require_blink_admin(); v_result jsonb;
begin
  select coalesce(jsonb_agg(jsonb_build_object(
    'id',r.id,'message_id',r.message_id,'entry_id',r.entry_id,
    'reporter_id',r.reporter_id,'reason',r.reason,'status',r.status,
    'created_at',r.created_at,'content',m.content,'author_id',m.author_id
  ) order by r.created_at), '[]'::jsonb) into v_result
  from (select * from public.blink_contest_message_reports
    where status='open' order by created_at limit least(greatest(coalesce(p_limit,50),1),100)
    offset least(greatest(coalesce(p_offset,0),0),10000)) r
  join public.blink_contest_messages m on m.id=r.message_id;
  return v_result;
end; $$;

create or replace function public.admin_set_blink_contest_message_moderation(
  p_message_id uuid,p_status text,p_reason text
) returns jsonb
language plpgsql security definer set search_path='' as $$
declare v_actor uuid := private.require_blink_admin();
  v_previous text; v_reason text := btrim(coalesce(p_reason,''));
begin
  if p_status is null or p_status not in ('visible','hidden','removed') then
    raise exception 'INVALID_MODERATION_STATUS' using errcode='22023';
  end if;
  if length(v_reason) not between 8 and 500 then
    raise exception 'MODERATION_REASON_REQUIRED' using errcode='22023';
  end if;
  select moderation_status into v_previous from public.blink_contest_messages
    where id=p_message_id for update;
  if not found then raise exception 'MESSAGE_NOT_FOUND' using errcode='22023'; end if;
  update public.blink_contest_messages set moderation_status=p_status,updated_at=now()
    where id=p_message_id;
  insert into public.blink_contest_message_moderation_audit(
    message_id,actor_id,previous_status,next_status,reason)
    values(p_message_id,v_actor,v_previous,p_status,v_reason);
  if p_status<>'visible' then
    delete from public.blink_contest_thread_pins where message_id=p_message_id;
  end if;
  update public.blink_contest_message_reports
    set status=case when p_status='visible' then 'dismissed' else 'actioned' end,
      reviewed_at=now(),reviewed_by=v_actor
    where message_id=p_message_id and status='open';
  return jsonb_build_object('message_id',p_message_id,
    'previous_status',v_previous,'status',p_status);
end; $$;

revoke all on function public.get_blink_contest_thread(uuid,timestamptz,uuid,integer) from public,anon,authenticated;
revoke all on function public.send_blink_contest_message(uuid,text,uuid) from public,anon,authenticated;
revoke all on function public.set_blink_contest_thread_pin(uuid,uuid) from public,anon,authenticated;
revoke all on function public.report_blink_contest_message(uuid,text) from public,anon,authenticated;
revoke all on function public.admin_list_blink_contest_message_reports(integer,integer) from public,anon,authenticated;
revoke all on function public.admin_set_blink_contest_message_moderation(uuid,text,text) from public,anon,authenticated;
grant execute on function public.get_blink_contest_thread(uuid,timestamptz,uuid,integer) to authenticated;
grant execute on function public.send_blink_contest_message(uuid,text,uuid) to authenticated;
grant execute on function public.set_blink_contest_thread_pin(uuid,uuid) to authenticated;
grant execute on function public.report_blink_contest_message(uuid,text) to authenticated;
grant execute on function public.admin_list_blink_contest_message_reports(integer,integer) to authenticated;
grant execute on function public.admin_set_blink_contest_message_moderation(uuid,text,text) to authenticated;

notify pgrst,'reload schema';
commit;
