-- Bound the lifetime of group invitations and let active group admins revoke
-- pending invitations before consent. Existing invitations receive a 7-day
-- expiry window from deployment; no memberships or historical responses change.
begin;
set local lock_timeout='5s';
set local statement_timeout='90s';

do $preflight$
begin
  if to_regclass('public.blink_group_invitations') is null
     or to_regclass('public.conversations') is null
     or to_regclass('public.conversation_participants') is null
     or to_regprocedure('public.blink_group_respond_invitation(uuid,boolean)') is null
     or to_regprocedure('public.blink_group_pending_invitations(integer)') is null
  then raise exception 'BLINK_GROUP_INVITATION_LIFECYCLE_DEPENDENCY_MISSING'; end if;
end;
$preflight$;

alter table public.blink_group_invitations
  add column if not exists expires_at timestamptz,
  add column if not exists revoked_at timestamptz;

update public.blink_group_invitations
set expires_at=coalesce(expires_at,invited_at+interval '7 days')
where expires_at is null;

alter table public.blink_group_invitations
  alter column expires_at set default (now()+interval '7 days'),
  alter column expires_at set not null;

create index if not exists blink_group_invitation_pending_expiry
  on public.blink_group_invitations(conversation_id,expires_at)
  where status='pending' and revoked_at is null;

create or replace function public.blink_group_invite(
  p_conversation_id uuid,p_user_id uuid
) returns boolean language plpgsql security definer set search_path=''
as $$
declare v_actor uuid:=auth.uid(); v_active integer; v_pending integer;
begin
  if v_actor is null then raise exception 'AUTHENTICATION_REQUIRED'; end if;
  if p_user_id is null or p_user_id=v_actor then raise exception 'INVALID_INVITEE'; end if;
  perform 1 from public.conversations c
    where c.id=p_conversation_id and c.is_group=true for update;
  if not found then raise exception 'GROUP_NOT_FOUND'; end if;
  if not exists(select 1 from public.conversation_participants cp
    where cp.conversation_id=p_conversation_id and cp.user_id=v_actor
      and cp.is_admin=true and cp.left_at is null)
  then raise exception 'GROUP_ADMIN_REQUIRED'; end if;
  if exists(select 1 from public.conversation_participants cp
    where cp.conversation_id=p_conversation_id and cp.user_id=p_user_id and cp.left_at is null)
  then return true; end if;
  if not exists(select 1 from public.profiles p
    where p.id=p_user_id and coalesce(p.onboarding_completed,false)=true
      and not exists(select 1 from public.user_settings us
        where us.user_id=p.id and coalesce(us.private_account,false)=true))
  then raise exception 'GROUP_INVITEE_NOT_ELIGIBLE'; end if;
  if exists(select 1 from public.blocks b
    join public.conversation_participants cp on cp.conversation_id=p_conversation_id and cp.left_at is null
    where (b.blocker_id=p_user_id and b.blocked_id=cp.user_id)
       or (b.blocker_id=cp.user_id and b.blocked_id=p_user_id))
  then raise exception 'GROUP_INVITATION_BLOCKED'; end if;
  select count(*)::integer into v_active from public.conversation_participants cp
    where cp.conversation_id=p_conversation_id and cp.left_at is null;
  select count(*)::integer into v_pending from public.blink_group_invitations inv
    where inv.conversation_id=p_conversation_id and inv.status='pending'
      and inv.revoked_at is null and inv.expires_at>now() and inv.invitee_id<>p_user_id;
  if v_active+v_pending>=50 then raise exception 'GROUP_MEMBER_LIMIT'; end if;
  insert into public.blink_group_invitations(
    conversation_id,invitee_id,inviter_id,status,invited_at,responded_at,expires_at,revoked_at
  ) values(p_conversation_id,p_user_id,v_actor,'pending',now(),null,now()+interval '7 days',null)
  on conflict(conversation_id,invitee_id) do update set
    inviter_id=excluded.inviter_id,status='pending',invited_at=now(),
    responded_at=null,expires_at=now()+interval '7 days',revoked_at=null;
  return true;
end;
$$;

create or replace function public.blink_group_pending_invitations(
  p_limit integer default 50
) returns table(
  conversation_id uuid,title text,inviter_id uuid,
  inviter_username text,invited_at timestamptz
) language sql stable security definer set search_path=''
as $$
  select inv.conversation_id,coalesce(c.title,'Group chat')::text,
    inv.inviter_id,coalesce(p.username,'')::text,inv.invited_at
  from public.blink_group_invitations inv
  join public.conversations c on c.id=inv.conversation_id and c.is_group=true
  left join public.profiles p on p.id=inv.inviter_id
  where (select auth.uid()) is not null
    and inv.invitee_id=(select auth.uid()) and inv.status='pending'
    and inv.revoked_at is null and inv.expires_at>now()
  order by inv.invited_at desc,inv.conversation_id desc
  limit least(greatest(coalesce(p_limit,50),1),100)
$$;

create or replace function public.blink_group_respond_invitation(
  p_conversation_id uuid,p_accept boolean
) returns boolean language plpgsql security definer set search_path=''
as $$
declare v_actor uuid:=auth.uid(); v_inviter uuid; v_expires timestamptz;
begin
  if v_actor is null then raise exception 'AUTHENTICATION_REQUIRED'; end if;
  if p_accept is null then raise exception 'INVITATION_DECISION_REQUIRED'; end if;
  perform 1 from public.conversations c
    where c.id=p_conversation_id and c.is_group=true for update;
  if not found then raise exception 'GROUP_NOT_FOUND'; end if;
  select inv.inviter_id,inv.expires_at into v_inviter,v_expires
  from public.blink_group_invitations inv
  where inv.conversation_id=p_conversation_id and inv.invitee_id=v_actor
    and inv.status='pending' and inv.revoked_at is null
  for update;
  if v_inviter is null then raise exception 'GROUP_INVITATION_NOT_PENDING'; end if;
  if v_expires<=now() then raise exception 'GROUP_INVITATION_EXPIRED'; end if;

  if p_accept then
    if not exists(select 1 from public.conversation_participants cp
      where cp.conversation_id=p_conversation_id and cp.user_id=v_inviter
        and cp.is_admin=true and cp.left_at is null)
    then raise exception 'GROUP_INVITER_NO_LONGER_ADMIN'; end if;
    if exists(select 1 from public.blocks b
      join public.conversation_participants cp on cp.conversation_id=p_conversation_id and cp.left_at is null
      where (b.blocker_id=v_actor and b.blocked_id=cp.user_id)
         or (b.blocker_id=cp.user_id and b.blocked_id=v_actor))
    then raise exception 'GROUP_INVITATION_BLOCKED'; end if;
    if (select count(*) from public.conversation_participants cp
        where cp.conversation_id=p_conversation_id and cp.left_at is null)>=50
       and not exists(select 1 from public.conversation_participants cp
         where cp.conversation_id=p_conversation_id and cp.user_id=v_actor and cp.left_at is null)
    then raise exception 'GROUP_MEMBER_LIMIT'; end if;
    insert into public.conversation_participants(conversation_id,user_id,is_admin,joined_at,left_at)
    values(p_conversation_id,v_actor,false,now(),null)
    on conflict(conversation_id,user_id) do update set
      left_at=null,
      joined_at=case when public.conversation_participants.left_at is null
        then public.conversation_participants.joined_at else now() end,
      is_admin=case when public.conversation_participants.left_at is null
        then public.conversation_participants.is_admin else false end;
  end if;

  update public.blink_group_invitations
  set status=case when p_accept then 'accepted' else 'declined' end,responded_at=now()
  where conversation_id=p_conversation_id and invitee_id=v_actor;
  return true;
end;
$$;

create or replace function public.blink_group_revoke_invitation(
  p_conversation_id uuid,p_invitee_id uuid
) returns boolean language plpgsql security definer set search_path=''
as $$
declare v_actor uuid:=auth.uid(); v_updated integer;
begin
  if v_actor is null then raise exception 'AUTHENTICATION_REQUIRED'; end if;
  if p_conversation_id is null or p_invitee_id is null then
    raise exception 'GROUP_INVITATION_TARGET_REQUIRED';
  end if;
  perform 1 from public.conversations c
    where c.id=p_conversation_id and c.is_group=true for update;
  if not found then raise exception 'GROUP_NOT_FOUND'; end if;
  if not exists(select 1 from public.conversation_participants cp
    where cp.conversation_id=p_conversation_id and cp.user_id=v_actor
      and cp.is_admin=true and cp.left_at is null)
  then raise exception 'GROUP_ADMIN_REQUIRED'; end if;
  update public.blink_group_invitations
  set revoked_at=now()
  where conversation_id=p_conversation_id and invitee_id=p_invitee_id
    and status='pending' and revoked_at is null and expires_at>now();
  get diagnostics v_updated=row_count;
  return v_updated=1;
end;
$$;

revoke all on function public.blink_group_invite(uuid,uuid) from public,anon;
grant execute on function public.blink_group_invite(uuid,uuid) to authenticated;
revoke all on function public.blink_group_pending_invitations(integer) from public,anon;
grant execute on function public.blink_group_pending_invitations(integer) to authenticated;
revoke all on function public.blink_group_respond_invitation(uuid,boolean) from public,anon;
grant execute on function public.blink_group_respond_invitation(uuid,boolean) to authenticated;
revoke all on function public.blink_group_revoke_invitation(uuid,uuid) from public,anon;
grant execute on function public.blink_group_revoke_invitation(uuid,uuid) to authenticated;

do $post$
begin
  if has_function_privilege('anon','public.blink_group_revoke_invitation(uuid,uuid)','EXECUTE')
     or not has_function_privilege('authenticated','public.blink_group_revoke_invitation(uuid,uuid)','EXECUTE')
     or has_function_privilege('anon','public.blink_group_respond_invitation(uuid,boolean)','EXECUTE')
     or not has_function_privilege('authenticated','public.blink_group_respond_invitation(uuid,boolean)','EXECUTE')
  then raise exception 'BLINK_GROUP_INVITATION_LIFECYCLE_GRANTS_INVALID'; end if;
end;
$post$;

commit;
