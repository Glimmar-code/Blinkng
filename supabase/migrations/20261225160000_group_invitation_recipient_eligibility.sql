-- Enforce the same recipient privacy and onboarding policy for direct admin
-- invites as for invite-only group creation. Existing members are unaffected.
-- Dependency: group invitation consent migration (blink_group_invitations and
-- public.blink_group_invite(uuid,uuid)) must be applied first.
begin;
set local lock_timeout='5s';
set local statement_timeout='90s';

do $preflight$
begin
  if to_regclass('public.blink_group_invitations') is null
     or to_regclass('public.user_settings') is null
     or to_regprocedure('public.blink_group_invite(uuid,uuid)') is null
     or not exists (
       select 1 from information_schema.columns
       where table_schema='public' and table_name='profiles'
         and column_name='onboarding_completed'
     )
     or not exists (
       select 1 from information_schema.columns
       where table_schema='public' and table_name='user_settings'
         and column_name='private_account'
     )
  then
    raise exception 'BLINK_GROUP_INVITEE_ELIGIBILITY_DEPENDENCY_MISSING';
  end if;
end;
$preflight$;

create or replace function public.blink_group_invite(
  p_conversation_id uuid,
  p_user_id uuid
) returns boolean
language plpgsql
security definer
set search_path=''
as $$
declare
  v_actor uuid := auth.uid();
  v_active integer;
  v_pending integer;
begin
  if v_actor is null then raise exception 'AUTHENTICATION_REQUIRED'; end if;
  if p_user_id is null or p_user_id=v_actor then
    raise exception 'INVALID_INVITEE';
  end if;

  -- Serialize invitation and acceptance capacity checks for this group.
  perform 1
  from public.conversations c
  where c.id=p_conversation_id and c.is_group=true
  for update;
  if not found then raise exception 'GROUP_NOT_FOUND'; end if;

  if not exists (
    select 1
    from public.conversation_participants cp
    where cp.conversation_id=p_conversation_id
      and cp.user_id=v_actor
      and cp.is_admin=true
      and cp.left_at is null
  ) then
    raise exception 'GROUP_ADMIN_REQUIRED';
  end if;

  -- An already-active member does not need another invitation.
  if exists (
    select 1
    from public.conversation_participants cp
    where cp.conversation_id=p_conversation_id
      and cp.user_id=p_user_id
      and cp.left_at is null
  ) then
    return true;
  end if;

  if not exists (
    select 1 from public.profiles p where p.id=p_user_id
  ) then
    raise exception 'USER_NOT_FOUND';
  end if;

  -- Keep direct invitations consistent with blink_create_invite_only_group:
  -- private accounts and incomplete profiles cannot be invited by group admins.
  if not exists (
    select 1
    from public.profiles p
    where p.id=p_user_id
      and coalesce(p.onboarding_completed,false)=true
      and not exists (
        select 1 from public.user_settings us
        where us.user_id=p.id and coalesce(us.private_account,false)=true
      )
  ) then
    raise exception 'GROUP_INVITEE_NOT_ELIGIBLE';
  end if;

  if exists (
    select 1
    from public.blocks b
    join public.conversation_participants cp
      on cp.conversation_id=p_conversation_id and cp.left_at is null
    where (b.blocker_id=p_user_id and b.blocked_id=cp.user_id)
       or (b.blocker_id=cp.user_id and b.blocked_id=p_user_id)
  ) then
    raise exception 'GROUP_INVITATION_BLOCKED';
  end if;

  select count(*)::integer into v_active
  from public.conversation_participants cp
  where cp.conversation_id=p_conversation_id and cp.left_at is null;

  select count(*)::integer into v_pending
  from public.blink_group_invitations inv
  where inv.conversation_id=p_conversation_id
    and inv.status='pending'
    and inv.invitee_id<>p_user_id;

  if v_active+v_pending>=50 then
    raise exception 'GROUP_MEMBER_LIMIT';
  end if;

  insert into public.blink_group_invitations(
    conversation_id,invitee_id,inviter_id,status,invited_at,responded_at
  ) values(
    p_conversation_id,p_user_id,v_actor,'pending',now(),null
  )
  on conflict(conversation_id,invitee_id) do update set
    inviter_id=excluded.inviter_id,
    status='pending',
    invited_at=now(),
    responded_at=null;

  return true;
end;
$$;

revoke all on function public.blink_group_invite(uuid,uuid) from public,anon;
grant execute on function public.blink_group_invite(uuid,uuid) to authenticated;

do $post$
begin
  if has_function_privilege('anon','public.blink_group_invite(uuid,uuid)','EXECUTE')
     or not has_function_privilege('authenticated','public.blink_group_invite(uuid,uuid)','EXECUTE')
  then
    raise exception 'BLINK_GROUP_INVITEE_ELIGIBILITY_GRANTS_INVALID';
  end if;
end;
$post$;

commit;
