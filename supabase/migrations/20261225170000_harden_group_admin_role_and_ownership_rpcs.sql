-- Close the NULL-role authorization bypass in group role changes and make
-- ownership transfer atomic against concurrent changes to the group owner.
begin;
set local lock_timeout='5s';
set local statement_timeout='90s';

do $preflight$
begin
  if to_regclass('public.conversations') is null
     or to_regclass('public.conversation_participants') is null
     or to_regclass('public.conversation_events') is null
     or not exists (
       select 1 from information_schema.columns
       where table_schema='public' and table_name='conversations'
         and column_name='is_group'
     )
     or not exists (
       select 1 from information_schema.columns
       where table_schema='public' and table_name='conversation_participants'
         and column_name in ('role','is_admin','left_at')
       group by table_name
       having count(distinct column_name)=3
     )
  then
    raise exception 'BLINK_GROUP_ADMIN_RPC_DEPENDENCY_MISSING';
  end if;
end;
$preflight$;

create or replace function public.set_group_member_role(
  p_conversation_id uuid,
  p_target_user_id uuid,
  p_role text
)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_me uuid := auth.uid();
  v_creator uuid;
  v_my_role text;
  v_target_role text;
begin
  if v_me is null then
    raise exception 'AUTHENTICATION_REQUIRED';
  end if;
  if p_role is null or p_role not in ('admin','member') then
    raise exception 'INVALID_ROLE';
  end if;

  -- Serialize role changes and ownership transfers for this group.
  select c.created_by into v_creator
  from public.conversations c
  where c.id=p_conversation_id and c.is_group=true
  for update;
  if not found then
    raise exception 'GROUP_NOT_FOUND';
  end if;

  select cp.role into v_my_role
  from public.conversation_participants cp
  where cp.conversation_id=p_conversation_id
    and cp.user_id=v_me
    and cp.left_at is null
  for update;

  -- A missing membership row yields NULL. Explicitly reject it instead of
  -- allowing SQL's three-valued IF semantics to skip the old NOT IN check.
  if v_my_role is null or v_my_role not in ('owner','admin') then
    raise exception 'GROUP_ADMIN_REQUIRED';
  end if;
  if v_my_role='owner' and v_creator is distinct from v_me then
    raise exception 'GROUP_OWNER_REQUIRED';
  end if;

  select cp.role into v_target_role
  from public.conversation_participants cp
  where cp.conversation_id=p_conversation_id
    and cp.user_id=p_target_user_id
    and cp.left_at is null
  for update;

  if v_target_role is null then
    raise exception 'MEMBER_NOT_FOUND';
  end if;
  if v_target_role='owner' then
    raise exception 'OWNER_ROLE_CANNOT_BE_CHANGED';
  end if;
  if v_my_role='admin' and v_target_role='admin' then
    raise exception 'OWNER_REQUIRED';
  end if;

  update public.conversation_participants
  set role=p_role,is_admin=(p_role='admin')
  where conversation_id=p_conversation_id
    and user_id=p_target_user_id
    and left_at is null;

  insert into public.conversation_events(
    conversation_id,actor_id,target_user_id,event_type,metadata
  ) values (
    p_conversation_id,v_me,p_target_user_id,'member_role_changed',
    pg_catalog.jsonb_build_object('role',p_role)
  );
  return true;
end;
$$;

create or replace function public.transfer_group_ownership(
  p_conversation_id uuid,
  p_new_owner_id uuid
)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_me uuid := auth.uid();
  v_owner uuid;
  v_owner_role text;
  v_new_owner_role text;
  v_updated integer;
begin
  if v_me is null then
    raise exception 'AUTHENTICATION_REQUIRED';
  end if;

  -- Lock and re-read the canonical creator row before checking privileges.
  select c.created_by into v_owner
  from public.conversations c
  where c.id=p_conversation_id and c.is_group=true
  for update;
  if not found then
    raise exception 'GROUP_NOT_FOUND';
  end if;
  if v_owner is distinct from v_me then
    raise exception 'GROUP_OWNER_REQUIRED';
  end if;
  if p_new_owner_id is null or p_new_owner_id=v_me then
    raise exception 'INVALID_NEW_GROUP_OWNER';
  end if;

  select cp.role into v_owner_role
  from public.conversation_participants cp
  where cp.conversation_id=p_conversation_id
    and cp.user_id=v_me
    and cp.left_at is null
  for update;
  if v_owner_role is distinct from 'owner' then
    raise exception 'GROUP_OWNER_REQUIRED';
  end if;

  select cp.role into v_new_owner_role
  from public.conversation_participants cp
  where cp.conversation_id=p_conversation_id
    and cp.user_id=p_new_owner_id
    and cp.left_at is null
  for update;
  if v_new_owner_role is null then
    raise exception 'NEW_OWNER_MUST_BE_MEMBER';
  end if;
  if v_new_owner_role='owner' then
    raise exception 'GROUP_OWNER_STATE_INVALID';
  end if;

  -- Keep the previous owner as an admin; exactly one participant becomes owner.
  update public.conversation_participants
  set role='admin',is_admin=true
  where conversation_id=p_conversation_id
    and user_id=v_me
    and left_at is null;

  update public.conversation_participants
  set role='owner',is_admin=true
  where conversation_id=p_conversation_id
    and user_id=p_new_owner_id
    and left_at is null;

  update public.conversations
  set created_by=p_new_owner_id
  where id=p_conversation_id
    and is_group=true
    and created_by=v_me;
  get diagnostics v_updated = row_count;
  if v_updated<>1 then
    raise exception 'GROUP_OWNER_CHANGED';
  end if;

  insert into public.conversation_events(
    conversation_id,actor_id,target_user_id,event_type
  ) values (
    p_conversation_id,v_me,p_new_owner_id,'ownership_transferred'
  );
  return true;
end;
$$;

revoke all on function public.set_group_member_role(uuid,uuid,text)
  from public,anon,authenticated;
grant execute on function public.set_group_member_role(uuid,uuid,text)
  to authenticated;
revoke all on function public.transfer_group_ownership(uuid,uuid)
  from public,anon,authenticated;
grant execute on function public.transfer_group_ownership(uuid,uuid)
  to authenticated;

do $post$
begin
  if has_function_privilege('anon','public.set_group_member_role(uuid,uuid,text)','EXECUTE')
     or has_function_privilege('anon','public.transfer_group_ownership(uuid,uuid)','EXECUTE')
     or not has_function_privilege('authenticated','public.set_group_member_role(uuid,uuid,text)','EXECUTE')
     or not has_function_privilege('authenticated','public.transfer_group_ownership(uuid,uuid)','EXECUTE')
  then
    raise exception 'BLINK_GROUP_ADMIN_RPC_GRANTS_INVALID';
  end if;
end;
$post$;

commit;
