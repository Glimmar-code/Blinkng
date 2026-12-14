-- Atomic reply-to support for the idempotent direct-text send path.
-- The existing 3-argument RPC remains available for older installed APKs.
create or replace function public.blink_send_direct_text_with_reply_idempotent(
  p_receiver_username text,
  p_content text,
  p_client_message_id uuid,
  p_reply_to_message_id uuid default null
)
returns table(message_id uuid, conversation_id uuid, created_at timestamptz)
language plpgsql volatile security definer
set search_path = ''
as $$
declare
  v_sender uuid := auth.uid();
  v_id uuid;
  v_conversation_id uuid;
  v_created_at timestamptz;
  v_target text := 'direct:' || lower(trim(leading '@' from btrim(coalesce(p_receiver_username,''))));
  v_body text := btrim(coalesce(p_content,''));
  v_reply_key text := coalesce(p_reply_to_message_id::text,'');
  v_hash text := md5(v_target || chr(31) || v_body || chr(31) || v_reply_key);
  v_existing record;
begin
  if v_sender is null then
    raise exception 'AUTHENTICATION_REQUIRED' using errcode='42501';
  end if;
  if p_client_message_id is null or char_length(v_body) not between 1 and 5000
     or char_length(v_target) <= 7 then
    raise exception 'INVALID_MESSAGE' using errcode='22023';
  end if;

  perform pg_catalog.pg_advisory_xact_lock(
    pg_catalog.hashtextextended(v_sender::text || '/' || p_client_message_id::text,0)
  );

  select r.* into v_existing
  from private.blink_text_message_requests r
  where r.sender_id=v_sender and r.client_message_id=p_client_message_id;

  if found then
    if v_existing.target_key <> v_target or v_existing.payload_hash <> v_hash then
      raise exception 'CLIENT_MESSAGE_ID_REUSED' using errcode='22023';
    end if;
    v_id := v_existing.message_id;
  else
    v_id := public.send_message(p_receiver_username, v_body);
    insert into private.blink_text_message_requests(
      sender_id,client_message_id,target_key,payload_hash,message_id
    ) values(v_sender,p_client_message_id,v_target,v_hash,v_id);
  end if;

  select m.conversation_id, m.created_at
    into v_conversation_id, v_created_at
  from public.messages m
  where m.id=v_id and m.sender_id=v_sender;

  if v_conversation_id is null then
    raise exception 'MESSAGE_NOT_FOUND' using errcode='P0002';
  end if;

  if p_reply_to_message_id is not null then
    if not exists (
      select 1 from public.messages reply
      where reply.id=p_reply_to_message_id
        and reply.conversation_id=v_conversation_id
        and coalesce(reply.deleted_for_everyone,false)=false
    ) then
      raise exception 'INVALID_REPLY_TARGET' using errcode='22023';
    end if;
    update public.messages
      set reply_to_message_id=p_reply_to_message_id
    where id=v_id and sender_id=v_sender
      and (reply_to_message_id is null or reply_to_message_id=p_reply_to_message_id);
    if not found then
      raise exception 'REPLY_TARGET_CONFLICT' using errcode='22023';
    end if;
  end if;

  return query select v_id, v_conversation_id, v_created_at;
end;
$$;

revoke all on function public.blink_send_direct_text_with_reply_idempotent(text,text,uuid,uuid)
  from public,anon,authenticated;
grant execute on function public.blink_send_direct_text_with_reply_idempotent(text,text,uuid,uuid)
  to authenticated;

-- Fan out one message notification to every active recipient, not an arbitrary
-- single participant. Departed members are intentionally excluded.
create or replace function public.notify_message_created()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  recipient uuid;
  actor_username text;
begin
  select p.username into actor_username
  from public.profiles p
  where p.id=new.sender_id;

  for recipient in
    select distinct cp.user_id
    from public.conversation_participants cp
    where cp.conversation_id=new.conversation_id
      and cp.user_id <> new.sender_id
      and cp.left_at is null
  loop
    insert into public.notifications(user_id,actor_id,type,text,sub_text,is_read)
    values(
      recipient,
      new.sender_id,
      'system',
      coalesce('@'||actor_username,'Someone')||' sent you a message',
      left(coalesce(new.content,''),160),
      false
    );
  end loop;

  return new;
end;
$$;
