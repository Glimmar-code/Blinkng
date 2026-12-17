-- Harden the existing privacy-checked, idempotent direct-message RPC.
-- Keep its deployed signature and return shape so older callers remain compatible.
create or replace function public.send_message_v3(
  p_receiver_username text,
  p_content text,
  p_client_message_id uuid,
  p_reply_to_message_id uuid default null
)
returns table(
  message_id uuid,
  conversation_id uuid,
  created_at timestamptz,
  sequence_no bigint
)
language plpgsql
security invoker
set search_path = 'public', 'pg_temp'
as $$
declare
  v_me uuid := auth.uid();
  v_message_id uuid;
  v_conversation_id uuid;
  v_created_at timestamptz;
  v_existing record;
  v_body text := btrim(coalesce(p_content,''));
  v_receiver text := lower(trim(leading '@' from btrim(coalesce(p_receiver_username,''))));
begin
  if v_me is null then
    raise exception 'AUTHENTICATION_REQUIRED' using errcode='42501';
  end if;
  if p_client_message_id is null or char_length(v_body) not between 1 and 5000
     or v_receiver = '' then
    raise exception 'INVALID_MESSAGE' using errcode='22023';
  end if;

  perform pg_catalog.pg_advisory_xact_lock(
    pg_catalog.hashtextextended(v_me::text || ':' || p_client_message_id::text, 0)
  );

  select m.id, m.conversation_id, m.created_at, m.content, m.reply_to_message_id
    into v_existing
  from public.messages m
  where m.sender_id = v_me
    and m.client_message_id = p_client_message_id
  limit 1;

  if v_existing.id is not null then
    if v_existing.content <> v_body then
      raise exception 'CLIENT_MESSAGE_ID_REUSED' using errcode='22023';
    end if;

    if not exists (
      select 1
      from public.conversation_participants cp
      join public.profiles partner on partner.id = cp.user_id
      where cp.conversation_id = v_existing.conversation_id
        and cp.user_id <> v_me
        and cp.left_at is null
        and lower(trim(leading '@' from btrim(coalesce(partner.username,'')))) = v_receiver
    ) then
      raise exception 'CLIENT_MESSAGE_ID_REUSED' using errcode='22023';
    end if;

    if v_existing.reply_to_message_id is distinct from p_reply_to_message_id then
      raise exception 'CLIENT_MESSAGE_ID_REUSED' using errcode='22023';
    end if;

    if p_reply_to_message_id is not null and not exists (
      select 1
      from public.messages parent
      where parent.id = p_reply_to_message_id
        and parent.conversation_id = v_existing.conversation_id
        and coalesce(parent.deleted_for_everyone, false) = false
    ) then
      raise exception 'INVALID_REPLY_TARGET' using errcode='22023';
    end if;

    return query
      select m.id, m.conversation_id, m.created_at, m.sequence_no
      from public.messages m
      where m.id = v_existing.id;
    return;
  end if;

  select r.message_id, r.conversation_id, r.created_at
    into v_message_id, v_conversation_id, v_created_at
  from public.send_message_v2(p_receiver_username, v_body) r;

  if v_message_id is null or v_conversation_id is null then
    raise exception 'MESSAGE_SEND_DID_NOT_RETURN_IDENTITY';
  end if;

  if p_reply_to_message_id is not null and not exists (
    select 1
    from public.messages parent
    where parent.id = p_reply_to_message_id
      and parent.conversation_id = v_conversation_id
      and coalesce(parent.deleted_for_everyone, false) = false
  ) then
    raise exception 'INVALID_REPLY_TARGET' using errcode='22023';
  end if;

  update public.messages m
     set client_message_id = p_client_message_id,
         reply_to_message_id = p_reply_to_message_id
   where m.id = v_message_id
     and m.sender_id = v_me;

  return query
    select m.id, m.conversation_id, m.created_at, m.sequence_no
    from public.messages m
    where m.id = v_message_id;
end;
$$;

revoke all on function public.send_message_v3(text, text, uuid, uuid) from public, anon;
grant execute on function public.send_message_v3(text, text, uuid, uuid) to authenticated;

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
