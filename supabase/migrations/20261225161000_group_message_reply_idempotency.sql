-- Preserve group-chat reply context through the idempotent delivery path.
-- Keep the 3-argument RPC intact for previously released clients.
create or replace function public.blink_send_group_text_idempotent(
  p_conversation_id uuid,
  p_content text,
  p_client_message_id uuid,
  p_reply_to_message_id uuid
)
returns table(
  message_id uuid,
  conversation_id uuid,
  created_at timestamptz,
  reply_to_message_id uuid
)
language plpgsql
volatile
security definer
set search_path = ''
as $$
declare
  v_sender uuid := auth.uid();
  v_id uuid;
  v_target text := 'group:' || coalesce(p_conversation_id::text,'');
  v_body text := btrim(coalesce(p_content,''));
  -- Keep the exact historical hash for null replies, so a queued send made
  -- by an older app can safely be replayed through this overload.
  v_hash text := case
    when p_reply_to_message_id is null
      then md5(v_target || chr(31) || v_body)
    else md5(v_target || chr(31) || v_body || chr(31) || p_reply_to_message_id::text)
  end;
  v_existing record;
begin
  if v_sender is null then
    raise exception 'AUTHENTICATION_REQUIRED' using errcode='42501';
  end if;
  if p_client_message_id is null or p_conversation_id is null
     or char_length(v_body) not between 1 and 5000 then
    raise exception 'INVALID_MESSAGE' using errcode='22023';
  end if;

  -- Current membership is required even for an idempotent replay.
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

  perform pg_catalog.pg_advisory_xact_lock(
    pg_catalog.hashtextextended(v_sender::text || '/' || p_client_message_id::text,0)
  );

  select r.* into v_existing
  from private.blink_text_message_requests r
  where r.sender_id=v_sender
    and r.client_message_id=p_client_message_id;

  if found then
    if v_existing.target_key <> v_target or v_existing.payload_hash <> v_hash then
      raise exception 'CLIENT_MESSAGE_ID_REUSED' using errcode='22023';
    end if;
    v_id := v_existing.message_id;
  else
    if p_reply_to_message_id is not null and not exists (
      select 1
      from public.messages parent
      where parent.id=p_reply_to_message_id
        and parent.conversation_id=p_conversation_id
        and coalesce(parent.deleted_for_everyone,false)=false
    ) then
      raise exception 'INVALID_REPLY_TARGET' using errcode='22023';
    end if;

    v_id := public.send_group_message(p_conversation_id,v_body);
    if p_reply_to_message_id is not null then
      update public.messages m
         set reply_to_message_id=p_reply_to_message_id
       where m.id=v_id
         and m.sender_id=v_sender
         and m.conversation_id=p_conversation_id;
    end if;

    insert into private.blink_text_message_requests(
      sender_id,client_message_id,target_key,payload_hash,message_id
    ) values(v_sender,p_client_message_id,v_target,v_hash,v_id);
  end if;

  return query
    select m.id,m.conversation_id,m.created_at,m.reply_to_message_id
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

revoke all on function public.blink_send_group_text_idempotent(uuid,text,uuid,uuid)
  from public,anon,authenticated;
grant execute on function public.blink_send_group_text_idempotent(uuid,text,uuid,uuid)
  to authenticated;

notify pgrst, 'reload schema';
