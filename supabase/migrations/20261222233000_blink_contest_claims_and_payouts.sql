-- BLINK Contest winner claims, official payout inbox and Paystack transfer ledger.
-- Bank account numbers are passed directly to Paystack for resolution/recipient creation.
-- BLINK stores only the provider recipient code, verified name and a masked account.
-- Automatic transfers are fail-closed until merchant/configuration and acceptance tests pass.

begin;

create table if not exists public.blink_contest_prize_claims (
  prize_id uuid primary key references public.blink_contest_prizes(id) on delete restrict,
  contest_id uuid not null references public.blink_contests(id) on delete restrict,
  user_id uuid not null references auth.users(id) on delete restrict,
  bank_code text not null check(length(bank_code) between 2 and 20),
  bank_name text not null check(length(trim(bank_name)) between 2 and 100),
  account_name text not null check(length(trim(account_name)) between 2 and 120),
  masked_account text not null check(masked_account ~ '^••••[0-9]{4}$'),
  provider_recipient_code text not null unique check(provider_recipient_code ~ '^RCP_[A-Za-z0-9]+$'),
  status text not null default 'verified'
    check(status in ('verified','approved','submitted','processing','paid','failed','rejected')),
  approval_reason text,
  approved_by uuid references auth.users(id),
  approved_at timestamptz,
  provider_transfer_reference text unique,
  provider_transfer_id text,
  transfer_attempt integer not null default 0 check(transfer_attempt >= 0),
  submitted_at timestamptz,
  paid_at timestamptz,
  failed_at timestamptz,
  failure_code text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique(prize_id, user_id)
);
alter table public.blink_contest_prize_claims enable row level security;
revoke all on public.blink_contest_prize_claims from public, anon, authenticated;
grant select, insert, update on public.blink_contest_prize_claims to service_role;
create index if not exists blink_contest_prize_claims_finance_idx
  on public.blink_contest_prize_claims(status, created_at desc);

-- Both switches are deliberately off in every fresh environment. Provider test
-- credentials and finance acceptance checks are prerequisites for enabling them.
insert into private.blink_economy_config(key,bool_value,updated_at)
values
  ('blink_contest_claims_enabled',false,now()),
  ('blink_contest_payouts_enabled',false,now())
on conflict(key) do update set bool_value=false,updated_at=now();

create table if not exists private.blink_contest_payout_audit (
  id uuid primary key default gen_random_uuid(),
  prize_id uuid not null references public.blink_contest_prizes(id) on delete restrict,
  contest_id uuid not null references public.blink_contests(id) on delete restrict,
  actor_id uuid references auth.users(id),
  event text not null check(event in ('claim_verified','approved','submitted','processing','paid','failed','reversed','manual_note')),
  provider_reference text,
  note text,
  created_at timestamptz not null default now()
);
revoke all on private.blink_contest_payout_audit from public, anon, authenticated;

create table if not exists public.blink_contest_payout_messages (
  id uuid primary key default gen_random_uuid(),
  prize_id uuid not null unique references public.blink_contest_prizes(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  contest_id uuid not null references public.blink_contests(id) on delete cascade,
  sender_label text not null default 'BLINK Payouts',
  sender_is_official boolean not null default true check(sender_is_official),
  title text not null,
  body text not null,
  message_kind text not null default 'winner_congratulations'
    check(message_kind in ('winner_congratulations','claim_received','payment_processing','payment_paid','payment_failed','results_corrected')),
  created_at timestamptz not null default now(),
  read_at timestamptz
);
alter table public.blink_contest_payout_messages enable row level security;
revoke all on public.blink_contest_payout_messages from public, anon, service_role;
grant select on public.blink_contest_payout_messages to authenticated;
drop policy if exists blink_contest_payout_messages_read_own on public.blink_contest_payout_messages;
create policy blink_contest_payout_messages_read_own
  on public.blink_contest_payout_messages for select to authenticated
  using(user_id = (select auth.uid()));

-- Finance is a distinct privilege. A normal contest moderator cannot approve or execute cash prizes.
create or replace function private.require_blink_contest_finance_admin()
returns uuid
language plpgsql
stable
security definer
set search_path = ''
as $fn$
declare v_uid uuid := auth.uid();
begin
  if v_uid is null then raise exception 'AUTH_REQUIRED' using errcode='42501'; end if;
  if not exists (
    select 1 from private.admin_roles r
    where r.user_id = v_uid
      and (r.role = 'owner' or 'contest_payouts' = any(r.permissions))
      and (r.role = 'owner' or r.expires_at is null or r.expires_at > now())
      and (r.suspended_until is null or r.suspended_until <= now())
  ) then raise exception 'CONTEST_FINANCE_PERMISSION_REQUIRED' using errcode='42501'; end if;
  return v_uid;
end;
$fn$;
revoke all on function private.require_blink_contest_finance_admin() from public, anon, authenticated;

-- The only claim data available to the winner is their own prize and their own redacted destination.
create or replace function public.get_blink_contest_prize_claim_context(p_prize_id uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $fn$
declare v_uid uuid := auth.uid(); p public.blink_contest_prizes%rowtype; c public.blink_contests%rowtype;
  cl public.blink_contest_prize_claims%rowtype;
begin
  if v_uid is null then raise exception 'AUTH_REQUIRED' using errcode='42501'; end if;
  select * into p from public.blink_contest_prizes where id=p_prize_id and user_id=v_uid;
  if not found then raise exception 'PRIZE_NOT_FOUND' using errcode='42501'; end if;
  select * into c from public.blink_contests where id=p.contest_id;
  if not found or c.status <> 'completed' or c.finalized_at is null or c.results_at > now()
    then raise exception 'CONTEST_RESULTS_NOT_FINAL' using errcode='42501'; end if;
  select * into cl from public.blink_contest_prize_claims where prize_id=p.id;
  return jsonb_build_object(
    'prize_id',p.id,'contest_id',p.contest_id,'contest_title',c.title,
    'user_id',p.user_id,'place',p.place,'amount_ngn',p.amount_ngn,
    'payment_status',p.payment_status,
    'claim_status',case when cl.prize_id is null then 'claim_required' else cl.status end,
    'bank_name',cl.bank_name,'account_name',cl.account_name,
    'masked_account',cl.masked_account,'paid_at',cl.paid_at
  );
end;
$fn$;
revoke all on function public.get_blink_contest_prize_claim_context(uuid) from public, anon;
grant execute on function public.get_blink_contest_prize_claim_context(uuid) to authenticated;

create or replace function public.get_my_blink_contest_prize_claims(p_limit integer default 50)
returns jsonb
language sql
stable
security definer
set search_path = ''
as $fn$
  with rows as (
    select p.id,p.contest_id,c.title as contest_title,p.place,p.amount_ngn,p.payment_status,
      coalesce(cl.status,'claim_required') as claim_status,cl.bank_name,cl.account_name,
      cl.masked_account,cl.provider_transfer_reference,cl.paid_at,p.announced_at
    from public.blink_contest_prizes p
    join public.blink_contests c on c.id=p.contest_id
    left join public.blink_contest_prize_claims cl on cl.prize_id=p.id
    where p.user_id=(select auth.uid())
      and c.status='completed' and c.finalized_at is not null and c.results_at<=now()
    order by p.announced_at desc
    limit greatest(1,least(coalesce(p_limit,50),100))
  )
  select coalesce(jsonb_agg(jsonb_build_object(
    'prize_id',id,'contest_id',contest_id,'contest_title',contest_title,
    'place',place,'amount_ngn',amount_ngn,'payment_status',payment_status,
    'claim_status',claim_status,'bank_name',bank_name,'account_name',account_name,
    'masked_account',masked_account,'provider_transfer_reference',provider_transfer_reference,
    'paid_at',paid_at,'created_at',announced_at
  ) order by announced_at desc),'[]'::jsonb)
  from rows;
$fn$;
revoke all on function public.get_my_blink_contest_prize_claims(integer) from public, anon;
grant execute on function public.get_my_blink_contest_prize_claims(integer) to authenticated;

create or replace function public.get_my_blink_contest_payout_messages(p_limit integer default 50)
returns jsonb
language sql
stable
security definer
set search_path = ''
as $fn$
  with rows as (
    select m.id,m.prize_id,m.contest_id,m.sender_label,m.sender_is_official,
      m.title,m.body,m.message_kind,m.created_at,m.read_at
    from public.blink_contest_payout_messages m
    where m.user_id=(select auth.uid())
    order by m.created_at desc
    limit greatest(1,least(coalesce(p_limit,50),100))
  )
  select coalesce(jsonb_agg(jsonb_build_object(
    'id',id,'prize_id',prize_id,'contest_id',contest_id,
    'sender_label',sender_label,'sender_is_official',sender_is_official,
    'title',title,'body',body,'message_kind',message_kind,
    'created_at',created_at,'read_at',read_at
  ) order by created_at desc),'[]'::jsonb)
  from rows;
$fn$;
revoke all on function public.get_my_blink_contest_payout_messages(integer) from public, anon;
grant execute on function public.get_my_blink_contest_payout_messages(integer) to authenticated;

create or replace function public.mark_blink_contest_payout_message_read(p_message_id uuid)
returns boolean
language plpgsql
security definer
set search_path = ''
as $fn$
declare v_uid uuid := auth.uid(); v_count integer;
begin
  if v_uid is null then raise exception 'AUTH_REQUIRED' using errcode='42501'; end if;
  update public.blink_contest_payout_messages set read_at=coalesce(read_at,now())
  where id=p_message_id and user_id=v_uid;
  get diagnostics v_count = row_count;
  return v_count=1;
end;
$fn$;
revoke all on function public.mark_blink_contest_payout_message_read(uuid) from public, anon;
grant execute on function public.mark_blink_contest_payout_message_read(uuid) to authenticated;

-- Only the authenticated winner may begin a claim; the Edge Function re-resolves the
-- account with Paystack and passes only the returned recipient code plus masked details here.
create or replace function public.record_blink_contest_prize_claim(
  p_prize_id uuid,p_user_id uuid,p_bank_code text,p_bank_name text,
  p_account_name text,p_masked_account text,p_recipient_code text
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $fn$
declare p public.blink_contest_prizes%rowtype; c public.blink_contests%rowtype;
  existing public.blink_contest_prize_claims%rowtype;
begin
  if coalesce(current_setting('request.jwt.claim.role',true),'') <> 'service_role'
    then raise exception 'SERVICE_ROLE_REQUIRED' using errcode='42501'; end if;
  if p_bank_code !~ '^[A-Za-z0-9_-]{2,20}$' or
    length(trim(coalesce(p_bank_name,''))) not between 2 and 100 or
    length(trim(coalesce(p_account_name,''))) not between 2 and 120 or
    p_masked_account !~ '^••••[0-9]{4}$' or
    p_recipient_code !~ '^RCP_[A-Za-z0-9]+$'
    then raise exception 'INVALID_VERIFIED_DESTINATION'; end if;
  select * into p from public.blink_contest_prizes where id=p_prize_id and user_id=p_user_id for update;
  if not found then raise exception 'PRIZE_NOT_FOUND'; end if;
  select * into c from public.blink_contests where id=p.contest_id;
  if not found or c.status<>'completed' or c.finalized_at is null or c.results_at>now()
    then raise exception 'CONTEST_RESULTS_NOT_FINAL'; end if;
  if p.payment_status in ('processing','paid') then raise exception 'PRIZE_PAYMENT_LOCKED'; end if;
  select * into existing from public.blink_contest_prize_claims where prize_id=p_prize_id for update;
  if found and existing.status not in ('verified','failed')
    then raise exception 'CLAIM_ALREADY_LOCKED'; end if;
  insert into public.blink_contest_prize_claims(
    prize_id,contest_id,user_id,bank_code,bank_name,account_name,masked_account,
    provider_recipient_code,status,updated_at
  ) values(
    p.id,p.contest_id,p.user_id,trim(p_bank_code),trim(p_bank_name),trim(p_account_name),
    p_masked_account,p_recipient_code,'verified',now()
  )
  on conflict(prize_id) do update set
    bank_code=excluded.bank_code,bank_name=excluded.bank_name,account_name=excluded.account_name,
    masked_account=excluded.masked_account,provider_recipient_code=excluded.provider_recipient_code,
    status='verified',failure_code=null,updated_at=now();
  insert into private.blink_contest_payout_audit(prize_id,contest_id,actor_id,event,note)
  values(p.id,p.contest_id,p.user_id,'claim_verified','Paystack account name and recipient verified; BLINK stores no full account number.');
  update public.blink_contest_payout_messages set
    message_kind='claim_received',
    title='Prize claim received',
    body='Your bank destination has been verified. Your prize is awaiting BLINK Finance approval.'
  where prize_id=p.id;
  return jsonb_build_object('status','verified','prize_id',p.id,'bank_name',trim(p_bank_name),
    'account_name',trim(p_account_name),'masked_account',p_masked_account);
end;
$fn$;
revoke all on function public.record_blink_contest_prize_claim(uuid,uuid,text,text,text,text,text) from public, anon, authenticated;
grant execute on function public.record_blink_contest_prize_claim(uuid,uuid,text,text,text,text,text) to service_role;

create or replace function public.admin_list_blink_contest_payouts(p_status text default null,p_limit integer default 100)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $fn$
declare v_admin uuid := private.require_blink_contest_finance_admin();
begin
  return (
    with rows as (
      select p.id as prize_id,p.contest_id,c.title as contest_title,p.user_id,u.username,u.full_name,
        p.place,p.amount_ngn,p.payment_status,coalesce(cl.status,'claim_required') as claim_status,
        cl.bank_name,cl.account_name,cl.masked_account,cl.provider_transfer_reference,
        coalesce(cl.transfer_attempt,0) as transfer_attempt,
        coalesce(cl.created_at,p.announced_at) as created_at,
        cl.approved_at,cl.submitted_at,cl.paid_at,cl.failure_code
      from public.blink_contest_prizes p
      join public.blink_contests c on c.id=p.contest_id
      join public.profiles u on u.id=p.user_id
      left join public.blink_contest_prize_claims cl on cl.prize_id=p.id
      where c.status='completed' and c.finalized_at is not null and c.results_at<=now()
        and (p_status is null or coalesce(cl.status,'claim_required')=p_status)
      order by coalesce(cl.created_at,p.announced_at) asc
      limit greatest(1,least(coalesce(p_limit,100),200))
    )
    select coalesce(jsonb_agg(jsonb_build_object(
      'prize_id',prize_id,'contest_id',contest_id,'contest_title',contest_title,
      'user_id',user_id,'username',username,'full_name',full_name,
      'place',place,'amount_ngn',amount_ngn,'payment_status',payment_status,
      'claim_status',claim_status,'bank_name',bank_name,'account_name',account_name,
      'masked_account',masked_account,'transfer_reference',provider_transfer_reference,
      'transfer_attempt',transfer_attempt,'created_at',created_at,
      'approved_at',approved_at,'submitted_at',submitted_at,'paid_at',paid_at,
      'failure_code',failure_code
    ) order by created_at asc),'[]'::jsonb)
    from rows
  );
end;
$fn$;
revoke all on function public.admin_list_blink_contest_payouts(text,integer) from public, anon;
grant execute on function public.admin_list_blink_contest_payouts(text,integer) to authenticated;

create or replace function public.admin_approve_blink_contest_payout(p_prize_id uuid,p_reason text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $fn$
declare v_admin uuid := private.require_blink_contest_finance_admin();
  cl public.blink_contest_prize_claims%rowtype;
  p public.blink_contest_prizes%rowtype;
  c public.blink_contests%rowtype;
begin
  if length(trim(coalesce(p_reason,''))) not between 8 and 300
    then raise exception 'PAYOUT_APPROVAL_REASON_REQUIRED'; end if;
  select * into p from public.blink_contest_prizes where id=p_prize_id for update;
  if not found or p.payment_status not in ('pending','failed')
    then raise exception 'PRIZE_NOT_APPROVABLE'; end if;
  select * into c from public.blink_contests where id=p.contest_id;
  if not found or c.status<>'completed' or c.finalized_at is null or c.results_at>now()
    then raise exception 'CONTEST_RESULTS_NOT_RELEASED'; end if;
  select * into cl from public.blink_contest_prize_claims where prize_id=p_prize_id for update;
  if not found or cl.status not in ('verified','failed')
    then raise exception 'VERIFIED_CLAIM_REQUIRED'; end if;
  update public.blink_contest_prize_claims set status='approved',
    approved_by=v_admin,approved_at=now(),approval_reason=trim(p_reason),
    failure_code=null,updated_at=now()
  where prize_id=p_prize_id;
  insert into private.blink_contest_payout_audit(prize_id,contest_id,actor_id,event,note)
  values(p.id,p.contest_id,v_admin,'approved',trim(p_reason));
  return jsonb_build_object('prize_id',p.id,'status','approved');
end;
$fn$;
revoke all on function public.admin_approve_blink_contest_payout(uuid,text) from public, anon;
grant execute on function public.admin_approve_blink_contest_payout(uuid,text) to authenticated;

-- Finance-only lookup used by the authenticated Edge Function immediately before transfer.
create or replace function public.get_blink_contest_payout_transfer_request(p_prize_id uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $fn$
declare cl public.blink_contest_prize_claims%rowtype;
  p public.blink_contest_prizes%rowtype;
  c public.blink_contests%rowtype;
begin
  perform private.require_blink_contest_finance_admin();
  select * into p from public.blink_contest_prizes where id=p_prize_id;
  if not found then raise exception 'PAYOUT_NOT_APPROVED'; end if;
  select * into c from public.blink_contests where id=p.contest_id;
  select * into cl from public.blink_contest_prize_claims where prize_id=p_prize_id;
  if not found or cl.status<>'approved' or p.payment_status not in ('pending','failed') or
    c.status<>'completed' or c.finalized_at is null or c.results_at>now()
    then raise exception 'PAYOUT_NOT_APPROVED'; end if;
  return jsonb_build_object('prize_id',p.id,'amount_kobo',p.amount_ngn::bigint*100,
    'recipient_code',cl.provider_recipient_code,'claim_status',cl.status);
end;
$fn$;
revoke all on function public.get_blink_contest_payout_transfer_request(uuid) from public, anon;
grant execute on function public.get_blink_contest_payout_transfer_request(uuid) to authenticated;

-- Immutable provider-reference ledger. A claim row stores the latest attempt for
-- the winner UX; each provider attempt remains independently addressable for late webhooks.
create table if not exists private.blink_contest_payout_transfer_attempts (
  id uuid primary key default gen_random_uuid(),
  prize_id uuid not null references public.blink_contest_prizes(id) on delete restrict,
  attempt_number integer not null check(attempt_number > 0),
  provider_reference text not null unique,
  recipient_code text not null,
  amount_kobo bigint not null check(amount_kobo > 0),
  status text not null default 'submitted'
    check(status in ('submitted','processing','paid','failed','reversed')),
  provider_transfer_id text,
  submitted_at timestamptz not null default now(),
  completed_at timestamptz,
  updated_at timestamptz not null default now(),
  unique(prize_id,attempt_number)
);
revoke all on private.blink_contest_payout_transfer_attempts from public, anon, authenticated;
grant select,insert,update on private.blink_contest_payout_transfer_attempts to service_role;
create index if not exists blink_contest_payout_attempts_prize_idx
  on private.blink_contest_payout_transfer_attempts(prize_id,attempt_number desc);

create or replace function public.get_blink_contest_payout_attempt(p_reference text)
returns jsonb
language sql
stable
security definer
set search_path = ''
as $fn$
  select jsonb_build_object(
    'prize_id',a.prize_id,'reference',a.provider_reference,
    'amount_kobo',a.amount_kobo,'status',a.status,
    'transfer_id',a.provider_transfer_id
  )
  from private.blink_contest_payout_transfer_attempts a
  where a.provider_reference=p_reference
    and coalesce(current_setting('request.jwt.claim.role',true),'')='service_role';
$fn$;
revoke all on function public.get_blink_contest_payout_attempt(text) from public, anon, authenticated;
grant execute on function public.get_blink_contest_payout_attempt(text) to service_role;

-- A transfer attempt is reserved before calling Paystack. An ambiguous timeout remains
-- submitted and must be reconciled, never re-submitted under the same reference.
create or replace function public.mark_blink_contest_payout_submitted(p_prize_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $fn$
declare cl public.blink_contest_prize_claims%rowtype; p public.blink_contest_prizes%rowtype;
  v_ref text; v_attempt integer; v_open_attempts integer;
begin
  if coalesce(current_setting('request.jwt.claim.role',true),'') <> 'service_role'
    then raise exception 'SERVICE_ROLE_REQUIRED' using errcode='42501'; end if;
  select * into p from public.blink_contest_prizes where id=p_prize_id for update;
  if not found then raise exception 'PRIZE_NOT_FOUND'; end if;
  select * into cl from public.blink_contest_prize_claims where prize_id=p_prize_id for update;
  if not found or cl.status<>'approved' or p.payment_status not in ('pending','failed')
    then raise exception 'PAYOUT_NOT_APPROVED'; end if;
  select count(*)::integer into v_open_attempts
  from private.blink_contest_payout_transfer_attempts
  where prize_id=p_prize_id and status not in ('failed','reversed');
  if v_open_attempts > 0 then raise exception 'PREVIOUS_TRANSFER_ATTEMPT_NOT_TERMINAL'; end if;
  v_attempt:=cl.transfer_attempt+1;
  v_ref:='blink-contest-'||replace(p_prize_id::text,'-','')||'-'||v_attempt::text;
  insert into private.blink_contest_payout_transfer_attempts(
    prize_id,attempt_number,provider_reference,recipient_code,amount_kobo,status
  ) values(
    p.id,v_attempt,v_ref,cl.provider_recipient_code,p.amount_ngn::bigint*100,'submitted'
  );
  update public.blink_contest_prize_claims set status='submitted',
    transfer_attempt=v_attempt,provider_transfer_reference=v_ref,
    submitted_at=now(),updated_at=now()
  where prize_id=p_prize_id;
  update public.blink_contest_prizes set payment_status='processing',
    payment_reference=v_ref,processed_at=now()
  where id=p_prize_id;
  insert into private.blink_contest_payout_audit(prize_id,contest_id,event,provider_reference)
  values(p.id,p.contest_id,'submitted',v_ref);
  return jsonb_build_object('prize_id',p.id,'reference',v_ref,
    'amount_kobo',p.amount_ngn::bigint*100,'recipient_code',cl.provider_recipient_code);
end;
$fn$;
revoke all on function public.mark_blink_contest_payout_submitted(uuid) from public, anon, authenticated;
grant execute on function public.mark_blink_contest_payout_submitted(uuid) to service_role;

create or replace function public.mark_blink_contest_payout_processing(
  p_prize_id uuid,p_transfer_id text
)
returns boolean
language plpgsql
security definer
set search_path = ''
as $fn$
declare v_count integer; v_attempt_count integer; v_reference text;
begin
  if coalesce(current_setting('request.jwt.claim.role',true),'') <> 'service_role'
    then raise exception 'SERVICE_ROLE_REQUIRED' using errcode='42501'; end if;
  update public.blink_contest_prize_claims set status='processing',
    provider_transfer_id=left(coalesce(p_transfer_id,''),100),updated_at=now()
  where prize_id=p_prize_id and status='submitted'
  returning provider_transfer_reference into v_reference;
  get diagnostics v_count=row_count;
  if v_count=1 then
    update private.blink_contest_payout_transfer_attempts set status='processing',
      provider_transfer_id=left(coalesce(p_transfer_id,''),100),updated_at=now()
    where prize_id=p_prize_id and provider_reference=v_reference and status='submitted';
    get diagnostics v_attempt_count=row_count;
    if v_attempt_count<>1 then raise exception 'PAYOUT_ATTEMPT_LEDGER_MISMATCH'; end if;
  end if;
  insert into private.blink_contest_payout_audit(prize_id,contest_id,event,note)
  select id,contest_id,'processing','Paystack accepted transfer for processing.'
  from public.blink_contest_prizes where id=p_prize_id and v_count=1;
  update public.blink_contest_payout_messages set message_kind='payment_processing',
    title='Your prize payment is processing',
    body='BLINK Finance submitted your approved prize to Paystack. We will send another official message when the provider confirms the transfer.'
  where prize_id=p_prize_id and v_count=1;
  insert into public.notifications(user_id,actor_id,type,target_type,target_id,text,sub_text,is_read,metadata)
  select p.user_id,null,'system'::public.notification_type_enum,'contest_prize_claim',p.id,
    'BLINK Payouts: Your prize payment is processing',
    'Your approved transfer has been submitted to Paystack.',
    false,jsonb_build_object('kind','blink_contest_prize_processing','prize_id',p.id)
  from public.blink_contest_prizes p where p.id=p_prize_id and v_count=1;
  return v_count=1;
end;
$fn$;
revoke all on function public.mark_blink_contest_payout_processing(uuid,text) from public, anon, authenticated;
grant execute on function public.mark_blink_contest_payout_processing(uuid,text) to service_role;

create or replace function public.reconcile_blink_contest_payout(
  p_reference text,p_provider_status text,p_transfer_id text default null
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $fn$
declare a private.blink_contest_payout_transfer_attempts%rowtype;
  cl public.blink_contest_prize_claims%rowtype;
  p public.blink_contest_prizes%rowtype;
  v_attempt_status text;
  v_claim_status text;
  v_current boolean := false;
begin
  if coalesce(current_setting('request.jwt.claim.role',true),'') <> 'service_role'
    then raise exception 'SERVICE_ROLE_REQUIRED' using errcode='42501'; end if;
  if p_provider_status not in ('success','failed','reversed') then
    raise exception 'INVALID_PROVIDER_STATUS'; end if;
  select * into a from private.blink_contest_payout_transfer_attempts
    where provider_reference=p_reference for update;
  if not found then raise exception 'PAYOUT_REFERENCE_NOT_FOUND'; end if;
  select * into p from public.blink_contest_prizes where id=a.prize_id for update;
  if a.status='paid' and p_provider_status='success'
    then return jsonb_build_object('status','paid','already_final',true); end if;
  if a.status in ('failed','reversed') and p_provider_status in ('failed','reversed')
    then return jsonb_build_object('status',a.status,'already_final',true); end if;
  if a.status in ('failed','reversed') and p_provider_status='success'
    then raise exception 'CONFLICTING_PROVIDER_STATUS'; end if;
  if a.status='paid' and p_provider_status<>'reversed'
    then raise exception 'CONFLICTING_PROVIDER_STATUS'; end if;

  v_attempt_status:=case when p_provider_status='success' then 'paid'
    when p_provider_status='reversed' then 'reversed' else 'failed' end;
  v_claim_status:=case when p_provider_status='success' then 'paid' else 'failed' end;
  update private.blink_contest_payout_transfer_attempts set status=v_attempt_status,
    provider_transfer_id=coalesce(left(p_transfer_id,100),provider_transfer_id),
    completed_at=now(),updated_at=now()
  where id=a.id;

  select * into cl from public.blink_contest_prize_claims
    where prize_id=a.prize_id for update;
  if not found then raise exception 'PAYOUT_CLAIM_NOT_FOUND'; end if;
  v_current:=cl.provider_transfer_reference=p_reference;
  insert into private.blink_contest_payout_audit(prize_id,contest_id,event,provider_reference,note)
  values(p.id,p.contest_id,
    case when p_provider_status='reversed' then 'reversed' when v_claim_status='paid' then 'paid' else 'failed' end,
    p_reference,'Paystack transfer status independently verified for immutable attempt.');
  if not v_current then
    return jsonb_build_object('status',v_attempt_status,'prize_id',p.id,'attempt_only',true);
  end if;

  update public.blink_contest_prize_claims set status=v_claim_status,
    provider_transfer_id=coalesce(left(p_transfer_id,100),provider_transfer_id),
    paid_at=case when v_claim_status='paid' then coalesce(paid_at,now()) else paid_at end,
    failed_at=case when v_claim_status='failed' then now() else failed_at end,
    failure_code=case when v_claim_status='failed' then p_provider_status else null end,
    updated_at=now()
  where prize_id=cl.prize_id;
  update public.blink_contest_prizes set payment_status=v_claim_status,
    processed_at=now(),payment_reference=p_reference
  where id=cl.prize_id;
  update public.blink_contest_payout_messages set
    message_kind=case when v_claim_status='paid' then 'payment_paid' else 'payment_failed' end,
    title=case when p_provider_status='reversed' then 'Your prize transfer was reversed'
      when v_claim_status='paid' then 'Your prize has been paid'
      else 'Prize payment needs attention' end,
    body=case when p_provider_status='reversed' then
      'Paystack reported a reversal. BLINK Finance has been notified and will review the payout.'
      when v_claim_status='paid' then
      'Paystack has confirmed your prize transfer. Keep this message as your payment confirmation.'
      else 'Your prize transfer did not complete. BLINK Finance has been notified and will review the payout.'
    end
  where prize_id=cl.prize_id;
  insert into public.notifications(user_id,actor_id,type,target_type,target_id,text,sub_text,is_read,metadata)
  values(p.user_id,null,'system'::public.notification_type_enum,'contest_prize_claim',p.id,
    case when p_provider_status='reversed' then 'BLINK Payouts: Prize transfer reversed'
      when v_claim_status='paid' then 'BLINK Payouts: Prize payment confirmed'
      else 'BLINK Payouts: Your transfer needs review' end,
    case when p_provider_status='reversed' then 'Paystack reported a reversal; BLINK Finance will review it.'
      when v_claim_status='paid' then 'Paystack confirmed your prize transfer.'
      else 'BLINK Finance will review the failed transfer. Do not send bank details in chat.' end,
    false,jsonb_build_object('kind',case when p_provider_status='reversed' then 'blink_contest_prize_reversed'
      when v_claim_status='paid' then 'blink_contest_prize_paid'
      else 'blink_contest_prize_payment_failed' end,'prize_id',p.id,'contest_id',p.contest_id));
  return jsonb_build_object('status',v_claim_status,'prize_id',p.id);
end;
$fn$;
revoke all on function public.reconcile_blink_contest_payout(text,text,text) from public, anon, authenticated;
grant execute on function public.reconcile_blink_contest_payout(text,text,text) to service_role;

-- Results are finalized at voting close but intentionally remain hidden until results_at.
-- Notify winners only when the scheduler marks results_notified_at, not when prize rows
-- are created during early finalization.
create or replace function private.blink_contest_payout_notice_after_results()
returns trigger
language plpgsql
security definer
set search_path = ''
as $fn$
begin
  if old.results_notified_at is null
     and new.results_notified_at is not null
     and new.results_at <= now() then
    with created as (
      insert into public.blink_contest_payout_messages(
        prize_id,user_id,contest_id,sender_label,title,body,message_kind
      )
      select p.id,p.user_id,p.contest_id,'BLINK Payouts',
        '🏆 Congratulations — you won!',
        'You placed #'||p.place||' in '||coalesce(new.title,'a BLINK Contest')||
        '. Your prize is '||'₦'||to_char(p.amount_ngn,'FM999,999,999,990')||
        '. Claim it securely in BLINK Payouts. BLINK will never ask you to send bank details in an ordinary chat.',
        'winner_congratulations'
      from public.blink_contest_prizes p
      where p.contest_id=new.id
      on conflict(prize_id) do nothing
      returning prize_id,user_id,contest_id,title,body
    )
    insert into public.notifications(
      user_id,actor_id,type,target_type,target_id,text,sub_text,is_read,metadata
    )
    select
      created.user_id,null,'system'::public.notification_type_enum,
      'contest_prize_claim',created.prize_id,
      'BLINK Payouts: Congratulations, you won!',
      'Place #'||p.place||' · '||coalesce(new.title,'BLINK Contest')||
        ' · ₦'||to_char(p.amount_ngn,'FM999,999,999,990'),
      false,jsonb_build_object(
        'kind','blink_contest_winner_claim','prize_id',p.id,
        'contest_id',p.contest_id,'place',p.place,'amount_ngn',p.amount_ngn
      )
    from created
    join public.blink_contest_prizes p on p.id=created.prize_id;
  end if;
  return new;
end;
$fn$;
revoke all on function private.blink_contest_payout_notice_after_results() from public, anon, authenticated;
drop trigger if exists blink_contest_prize_notice_after_insert on public.blink_contest_prizes;
drop trigger if exists blink_contest_payout_notice_after_results on public.blink_contests;
create trigger blink_contest_payout_notice_after_results
  after update of results_notified_at on public.blink_contests
  for each row execute function private.blink_contest_payout_notice_after_results();

-- Edge Functions read the private runtime switches through this service-role-only RPC.
-- There is no client or Finance UI that can turn these switches on.
create or replace function public.get_blink_contest_payout_runtime_flags()
returns jsonb
language sql
stable
security definer
set search_path = ''
as $fn$
  select jsonb_build_object(
    'claims_enabled',coalesce((select bool_value from private.blink_economy_config
      where key='blink_contest_claims_enabled'),false),
    'payouts_enabled',coalesce((select bool_value from private.blink_economy_config
      where key='blink_contest_payouts_enabled'),false)
  )
  where coalesce(current_setting('request.jwt.claim.role',true),'')='service_role';
$fn$;
revoke all on function public.get_blink_contest_payout_runtime_flags() from public, anon, authenticated;
grant execute on function public.get_blink_contest_payout_runtime_flags() to service_role;

-- List view gets counts for richer cards without exposing contestant contact information.
create or replace function public.list_blink_contests()
returns jsonb
language sql
stable
security definer
set search_path = ''
as $fn$
  select coalesce(jsonb_agg(jsonb_build_object(
    'id',c.id,'title',c.title,'description',c.description,'rules',c.rules,
    'category',c.category,'topic_id',c.topic_id,'competition_scope',c.competition_scope,
    'season',c.season,'banner_url',c.banner_url,'university',c.university,
    'prize_first',c.prize_first,'prize_second',c.prize_second,'prize_third',c.prize_third,
    'start_at',c.registration_opens_at,'end_at',c.voting_closes_at,
    'registration_opens_at',c.registration_opens_at,'registration_closes_at',c.registration_closes_at,
    'voting_opens_at',c.voting_opens_at,'voting_closes_at',c.voting_closes_at,
    'results_at',c.results_at,'finalized_at',c.finalized_at,
    'status',case
      when c.status='completed' and now()<c.results_at then 'review'
      when c.status='completed' then 'completed'
      when c.status='cancelled' then 'cancelled'
      when c.status='paused' then 'paused'
      when now()<c.registration_opens_at then 'upcoming'
      when now()<c.registration_closes_at then 'registration'
      when now()<c.voting_opens_at then 'upcoming'
      when now()<c.voting_closes_at then 'voting'
      else 'review' end,
    'contestants',(select count(*) from public.blink_contest_entries e
      where e.contest_id=c.id and e.status in ('approved','pending')),
    'participants',(select count(*) from public.blink_contest_entries e
      where e.contest_id=c.id and e.status='approved'),
    'votes',(select count(*) from public.blink_contest_votes v
      where v.contest_id=c.id and v.review_status='valid'),
    'eligibility_label',case
      when c.competition_scope='campus' and nullif(c.university,'') is not null
        then 'Students at '||c.university
      when c.competition_scope='campus' then 'Campus competition'
      else 'Open competition' end
  ) order by c.voting_opens_at desc),'[]'::jsonb)
  from public.blink_contests c
  where c.status in ('published','paused','completed')
     or (c.status='cancelled' and c.has_been_published);
$fn$;
revoke all on function public.list_blink_contests() from public, anon;
grant execute on function public.list_blink_contests() to authenticated;

-- Manual receipt recording remains available, but only Finance can attest to an
-- externally completed transfer. A prize with a secure claim cannot be paid manually.
create or replace function public.admin_record_blink_contest_prize(
  p_prize_id uuid,p_status text,p_reference text default null,p_note text default null
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $fn$
declare v_admin uuid:=private.require_blink_contest_finance_admin();
  p public.blink_contest_prizes%rowtype;
  c public.blink_contests%rowtype;
begin
  if p_status not in ('processing','failed','paid') or
     length(coalesce(p_note,''))>400 or length(coalesce(p_reference,''))>150 then
    raise exception 'INVALID_PRIZE_STATUS'; end if;
  select * into p from public.blink_contest_prizes where id=p_prize_id for update;
  if not found then raise exception 'PRIZE_NOT_FOUND'; end if;
  select * into c from public.blink_contests where id=p.contest_id;
  if not found or c.status<>'completed' or c.finalized_at is null or c.results_at>now()
    then raise exception 'CONTEST_RESULTS_NOT_RELEASED'; end if;
  if p.payment_status='paid' then raise exception 'PAID_PRIZE_LOCKED'; end if;
  if exists(select 1 from public.blink_contest_prize_claims cl
      where cl.prize_id=p_prize_id and cl.status in
        ('verified','approved','submitted','processing','paid')) then
    raise exception 'SECURE_CLAIM_EXISTS_USE_FINANCE_QUEUE';
  end if;
  if p_status='paid' and (p_reference is null or length(trim(p_reference))<6) then
    raise exception 'RECEIPT_REFERENCE_REQUIRED'; end if;
  update public.blink_contest_prizes set payment_status=p_status,
    payment_reference=case when p_status='paid' then trim(p_reference)
       else nullif(trim(coalesce(p_reference,'')),'') end,
    payment_note=nullif(trim(coalesce(p_note,'')),''),
    processed_by=v_admin,processed_at=now()
    where id=p_prize_id returning * into p;
  if p_status='paid' then
    update public.blink_contest_payout_messages set message_kind='payment_paid',
      title='Your prize payment was recorded',
      body='BLINK Finance recorded an external payment and receipt. This was a manual transfer, not a Paystack automatic payout.'
    where prize_id=p.id;
    insert into public.notifications(user_id,actor_id,type,target_type,target_id,
      text,sub_text,is_read,metadata)
    values(p.user_id,v_admin,'system'::public.notification_type_enum,
      'contest',p.contest_id,'BLINK Contest manual prize payment recorded',
      'A Finance administrator recorded an external transfer. Keep the receipt reference.',
      false,jsonb_build_object('kind','blink_contest_manual_prize_payment',
        'contest_id',p.contest_id,'place',p.place,'prize_id',p.id));
  end if;
  insert into private.blink_contest_payout_audit(prize_id,contest_id,actor_id,event,provider_reference,note)
  values(p.id,p.contest_id,v_admin,
    case when p_status='paid' then 'paid' else 'manual_note' end,
    nullif(trim(coalesce(p_reference,'')),''),coalesce(p_note,'Manual external payment record'));
  return jsonb_build_object('id',p.id,'status',p.payment_status,
    'amount_ngn',p.amount_ngn,'payment_reference',p.payment_reference,'method','manual_external');
end;
$fn$;
revoke all on function public.admin_record_blink_contest_prize(uuid,text,text,text) from public, anon;
grant execute on function public.admin_record_blink_contest_prize(uuid,text,text,text) to authenticated;

-- A prize with an opened claim cannot be deleted by an audited winner correction.
create or replace function private.prevent_claimed_blink_contest_prize_delete()
returns trigger
language plpgsql
security definer
set search_path = ''
as $fn$
begin
  if exists(select 1 from public.blink_contest_prize_claims cl where cl.prize_id=old.id) then
    raise exception 'PRIZE_CLAIM_LOCKS_WINNER_CORRECTION';
  end if;
  return old;
end;
$fn$;
revoke all on function private.prevent_claimed_blink_contest_prize_delete() from public, anon, authenticated;
drop trigger if exists blink_contest_prize_claim_delete_guard on public.blink_contest_prizes;
create trigger blink_contest_prize_claim_delete_guard
  before delete on public.blink_contest_prizes
  for each row execute function private.prevent_claimed_blink_contest_prize_delete();



-- Keep public contest results useful while exposing no bank destination fields.
create or replace function public.get_blink_contest(p_contest_id uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $fn$
declare c public.blink_contests%rowtype; v_top jsonb; v_myrank integer;
  v_entry uuid; v_vote uuid; v_total integer; v_winners jsonb;
begin
  select * into c from public.blink_contests where id=p_contest_id
    and status in ('published','paused','completed','cancelled')
    and (status<>'cancelled' or has_been_published);
  if not found then raise exception 'CONTEST_NOT_AVAILABLE'; end if;
  with scores as (
    select e.id,e.user_id,e.statement,e.media_url,e.submitted_at,
      count(v.id) filter(where v.review_status='valid')::integer votes
    from public.blink_contest_entries e
    left join public.blink_contest_votes v on v.entry_id=e.id
    where e.contest_id=p_contest_id and e.status='approved'
    group by e.id
  ), ranking as (
    select s.*,row_number() over(order by votes desc,submitted_at asc,id asc)::integer rank
    from scores s
  )
  select coalesce((select jsonb_agg(jsonb_build_object(
      'id',r.id,'user_id',r.user_id,'username',p.username,'full_name',p.full_name,
      'avatar_url',p.avatar_url,'statement',r.statement,'media_url',r.media_url,
      'votes',r.votes,'rank',r.rank,
      'rank_delta',(select b.rank-r.rank from public.blink_contest_rank_baselines b
        where b.contest_id=p_contest_id and b.entry_id=r.id)
    ) order by r.rank) from ranking r left join public.profiles p on p.id=r.user_id
      where r.rank<=20),'[]'::jsonb),
    (select rank from ranking where user_id=auth.uid()),
    (select count(*)::integer from ranking)
  into v_top,v_myrank,v_total;

  select id into v_entry from public.blink_contest_entries
    where contest_id=p_contest_id and user_id=auth.uid();
  select entry_id into v_vote from public.blink_contest_votes
    where contest_id=p_contest_id and voter_id=auth.uid();
  if c.status='completed' and now()>=c.results_at then
    select coalesce(jsonb_agg(jsonb_build_object(
      'place',w.place,'user_id',w.user_id,'username',p.username,
      'avatar_url',p.avatar_url,'prize_amount',w.amount_ngn,
      'payment_status',w.payment_status,
      'claim_status',coalesce(cl.status,'claim_required'),
      'announced_at',w.announced_at
    ) order by w.place),'[]'::jsonb) into v_winners
    from public.blink_contest_prizes w
    left join public.profiles p on p.id=w.user_id
    left join public.blink_contest_prize_claims cl on cl.prize_id=w.id
    where w.contest_id=p_contest_id;
  else
    v_winners := '[]'::jsonb;
  end if;
  return jsonb_build_object(
    'contest',(select value from jsonb_array_elements(public.list_blink_contests()) j(value)
      where value->>'id'=p_contest_id::text limit 1),
    'leaderboard',v_top,'my_rank',v_myrank,
    'my_rank_delta',(select b.rank-v_myrank from public.blink_contest_rank_baselines b
      where b.contest_id=p_contest_id and b.entry_id=v_entry),
    'my_entry_id',v_entry,'my_vote_entry_id',v_vote,'total_ranked',v_total,
    'my_entry_status',(select status from public.blink_contest_entries where id=v_entry),
    'winners',v_winners
  );
end;
$fn$;
revoke all on function public.get_blink_contest(uuid) from public, anon;
grant execute on function public.get_blink_contest(uuid) to authenticated;


commit;
