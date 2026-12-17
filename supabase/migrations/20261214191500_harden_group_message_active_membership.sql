-- Group text sends must require current active membership, including retries.
-- This preserves the RPC signatures used by existing Android clients.

create or replace function public.send_group_message(
  p_conversation_id uuid, p_content text
) returns uuid
language plpgsql security invoker
set search_path = public, pg_temp
as $$
declare
  v_id uuid;
  v_uid uuid := auth.uid();
  v_body text := btrim(coalesce(p_content,''));
begin
  if v_uid is null then
    raise exception 'AUTHENTICATION_REQUIRED' using errcode='42501';
  end if;
  if p_conversation_id is null or char_length(v_body) not between 1 and 5000 then
    raise exception 'INVALID_MESSAGE' using errcode='22023';
  end if;
  if not exists (
    select 1
    from public.conversations c
    join public.conversation_participants cp on cp.conversation_id=c.id
    where c.id=p_conversation_id
      and c.is_group=true
      and cp.user_id=v_uid
      and cp.left_at is null
  ) then
    raise exception 'NOT_AN_ACTIVE_GROUP_MEMBER' using errcode='42501';
  end if;
  if (
    select count(*)
    from public.messages m
    where m.sender_id=v_uid
      and m.created_at > now() - interval '1 minute'
  ) >= 60 then
    raise exception 'MESSAGE_RATE_LIMITED' using errcode='22023';
  end if;
  insert into public.messages(conversation_id,sender_id,content,message_type)
  values(p_conversation_id,v_uid,v_body,'text')
  returning id into v_id;
  return v_id;
end;
$$;
revoke all on function public.send_group_message(uuid,text) from public,anon;
grant execute on function public.send_group_message(uuid,text) to authenticated;

create or replace function public.blink_send_group_text_idempotent(
  p_conversation_id uuid, p_content text, p_client_message_id uuid
)
returns table(message_id uuid, conversation_id uuid, created_at timestamptz)
language plpgsql volatile security definer
set search_path = ''
as $$
declare
  v_sender uuid := auth.uid();
  v_id uuid;
  v_target text := 'group:' || coalesce(p_conversation_id::text,'');
  v_body text := btrim(coalesce(p_content,''));
  v_hash text := md5(v_target || chr(31) || v_body);
  v_existing record;
begin
  if v_sender is null then
    raise exception 'AUTHENTICATION_REQUIRED' using errcode='42501';
  end if;
  if p_client_message_id is null or p_conversation_id is null
     or char_length(v_body) not between 1 and 5000 then
    raise exception 'INVALID_MESSAGE' using errcode='22023';
  end if;
  perform pg_catalog.pg_advisory_xact_lock(
    pg_catalog.hashtextextended(v_sender::text || '/' || p_client_message_id::text,0)
  );

  -- Check active membership before both first-send and idempotent replay paths.
  if not exists (
    select 1
    from public.conversations c
    join public.conversation_participants cp on cp.conversation_id=c.id
    where c.id=p_conversation_id
      and c.is_group=true
      and cp.user_id=v_sender
      and cp.left_at is null
  ) then
    raise exception 'NOT_AN_ACTIVE_GROUP_MEMBER' using errcode='42501';
  end if;

  select r.* into v_existing
  from private.blink_text_message_requests r
  where r.sender_id=v_sender and r.client_message_id=p_client_message_id;
  if found then
    if v_existing.target_key <> v_target or v_existing.payload_hash <> v_hash then
      raise exception 'CLIENT_MESSAGE_ID_REUSED' using errcode='22023';
    end if;
    v_id := v_existing.message_id;
  else
    v_id := public.send_group_message(p_conversation_id,v_body);
    insert into private.blink_text_message_requests(
      sender_id,client_message_id,target_key,payload_hash,message_id
    ) values(v_sender,p_client_message_id,v_target,v_hash,v_id);
  end if;

  return query
    select m.id,m.conversation_id,m.created_at
    from public.messages m
    where m.id=v_id
      and m.sender_id=v_sender
      and m.conversation_id=p_conversation_id
      and m.content=v_body;
  if not found then
    raise exception 'IDEMPOTENT_GROUP_MESSAGE_NOT_FOUND' using errcode='P0002';
  end if;
end;
$$;
revoke all on function public.blink_send_group_text_idempotent(uuid,text,uuid)
  from public,anon,authenticated;
grant execute on function public.blink_send_group_text_idempotent(uuid,text,uuid)
  to authenticated;

notify pgrst, 'reload schema';
