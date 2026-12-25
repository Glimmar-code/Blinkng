-- Enforce active conversation membership inside the SECURITY DEFINER
-- unread/receipt RPCs. RLS policies do not protect callers once these functions
-- execute with their owner's privileges.
--
-- Keep the legacy one-argument unread RPC and the current keyset-paginated
-- overload so older Android/Windows clients remain compatible.

begin;

create or replace function public.get_my_unread_message_notifications(
  p_limit integer default 200
)
returns table (
  message_id uuid,
  conversation_id uuid,
  sender_id uuid,
  sender_username text,
  sender_name text,
  sender_avatar text,
  content text,
  created_at timestamptz
)
language sql
stable
security definer
set search_path = ''
as $function$
  select
    m.id,
    m.conversation_id,
    m.sender_id,
    coalesce(p.username, ''),
    coalesce(nullif(btrim(p.full_name), ''), nullif(btrim(p.username), ''), 'Blink user'),
    coalesce(p.avatar_url, ''),
    m.content,
    m.created_at
  from public.messages m
  join public.conversation_participants cp
    on cp.conversation_id = m.conversation_id
   and cp.user_id = (select auth.uid())
   and cp.left_at is null
  left join public.profiles p
    on p.id = m.sender_id
  where (select auth.uid()) is not null
    and m.sender_id <> (select auth.uid())
    and coalesce(m.is_read, false) = false
    and m.read_at is null
    and coalesce(m.deleted_for_everyone, false) = false
    and m.created_at > coalesce(cp.last_read_at, '-infinity'::timestamptz)
    and not exists (
      select 1
      from public.conversation_user_state cus
      where cus.conversation_id = m.conversation_id
        and cus.user_id = (select auth.uid())
        and cus.is_muted
        and (cus.muted_until is null or cus.muted_until > now())
    )
  order by m.created_at asc, m.id asc
  limit least(greatest(coalesce(p_limit, 200), 1), 200);
$function$;

create or replace function public.get_my_unread_message_notifications(
  p_after_created_at timestamptz default null,
  p_after_message_id uuid default null,
  p_limit integer default 200
)
returns table (
  message_id uuid,
  conversation_id uuid,
  sender_id uuid,
  sender_username text,
  sender_name text,
  sender_avatar text,
  content text,
  created_at timestamptz
)
language sql
stable
security definer
set search_path = ''
as $function$
  select
    m.id,
    m.conversation_id,
    m.sender_id,
    coalesce(p.username, ''),
    coalesce(nullif(btrim(p.full_name), ''), nullif(btrim(p.username), ''), 'Blink user'),
    coalesce(p.avatar_url, ''),
    m.content,
    m.created_at
  from public.messages m
  join public.conversation_participants cp
    on cp.conversation_id = m.conversation_id
   and cp.user_id = (select auth.uid())
   and cp.left_at is null
  left join public.profiles p
    on p.id = m.sender_id
  where (select auth.uid()) is not null
    and m.sender_id <> (select auth.uid())
    and coalesce(m.is_read, false) = false
    and m.read_at is null
    and coalesce(m.deleted_for_everyone, false) = false
    and m.created_at > coalesce(cp.last_read_at, '-infinity'::timestamptz)
    and not exists (
      select 1
      from public.conversation_user_state cus
      where cus.conversation_id = m.conversation_id
        and cus.user_id = (select auth.uid())
        and cus.is_muted
        and (cus.muted_until is null or cus.muted_until > now())
    )
    and (
      (p_after_created_at is null and p_after_message_id is null)
      or (
        p_after_created_at is not null
        and p_after_message_id is not null
        and (m.created_at, m.id) > (p_after_created_at, p_after_message_id)
      )
    )
  order by m.created_at asc, m.id asc
  limit least(greatest(coalesce(p_limit, 200), 1), 200);
$function$;

create or replace function public.ack_message_delivered(p_message_id uuid)
returns boolean
language plpgsql
security definer
set search_path = ''
as $function$
declare
  v_me uuid := (select auth.uid());
  v_updated boolean := false;
begin
  if v_me is null then
    raise exception 'AUTHENTICATION_REQUIRED';
  end if;

  update public.messages m
  set delivered_at = coalesce(m.delivered_at, now())
  where m.id = p_message_id
    and m.sender_id <> v_me
    and m.delivered_at is null
    and coalesce(m.deleted_for_everyone, false) = false
    and exists (
      select 1
      from public.conversation_participants cp
      where cp.conversation_id = m.conversation_id
        and cp.user_id = v_me
        and cp.left_at is null
    );

  v_updated := found;

  -- Keep acknowledgement idempotent, but only for a currently active recipient.
  if not v_updated then
    select exists (
      select 1
      from public.messages m
      join public.conversation_participants cp
        on cp.conversation_id = m.conversation_id
       and cp.user_id = v_me
       and cp.left_at is null
      where m.id = p_message_id
        and m.sender_id <> v_me
        and m.delivered_at is not null
        and coalesce(m.deleted_for_everyone, false) = false
    ) into v_updated;
  end if;

  return v_updated;
end;
$function$;

create or replace function public.mark_conversation_read(p_partner_username text)
returns integer
language plpgsql
security definer
set search_path = ''
as $function$
declare
  v_me uuid := (select auth.uid());
  v_partner uuid;
  v_changed integer := 0;
  v_identifier text := lower(trim(leading '@' from coalesce(p_partner_username, '')));
begin
  if v_me is null then
    raise exception 'AUTHENTICATION_REQUIRED';
  end if;
  if v_identifier = '' then
    raise exception 'RECIPIENT_REQUIRED';
  end if;

  select p.id
    into v_partner
  from public.profiles p
  where lower(btrim(p.username)) = v_identifier
     or lower(btrim(coalesce(p.handle, ''))) = v_identifier
  order by case when lower(btrim(p.username)) = v_identifier then 0 else 1 end
  limit 1;

  if v_partner is null then
    raise exception 'RECIPIENT_NOT_FOUND';
  end if;

  -- A read receipt is valid only while BOTH sides remain active participants
  -- in the same direct conversation. Group messages use their own read state.
  update public.messages m
  set is_read = true,
      delivered_at = coalesce(m.delivered_at, now()),
      read_at = coalesce(m.read_at, now())
  where m.sender_id = v_partner
    and coalesce(m.deleted_for_everyone, false) = false
    and (
      coalesce(m.is_read, false) = false
      or m.delivered_at is null
      or m.read_at is null
    )
    and exists (
      select 1
      from public.conversations c
      join public.conversation_participants mine
        on mine.conversation_id = c.id
       and mine.user_id = v_me
       and mine.left_at is null
      join public.conversation_participants theirs
        on theirs.conversation_id = c.id
       and theirs.user_id = v_partner
       and theirs.left_at is null
      where c.id = m.conversation_id
        and coalesce(c.is_group, false) = false
    );

  get diagnostics v_changed = row_count;

  update public.conversation_participants mine
  set last_read_at = now()
  where mine.user_id = v_me
    and mine.left_at is null
    and exists (
      select 1
      from public.conversations c
      join public.conversation_participants theirs
        on theirs.conversation_id = c.id
       and theirs.user_id = v_partner
       and theirs.left_at is null
      where c.id = mine.conversation_id
        and coalesce(c.is_group, false) = false
    );

  -- Clear the matching message notification only when the direct conversation
  -- still exists and both participants are active.
  if exists (
    select 1
    from public.conversations c
    join public.conversation_participants mine
      on mine.conversation_id = c.id
     and mine.user_id = v_me
     and mine.left_at is null
    join public.conversation_participants theirs
      on theirs.conversation_id = c.id
     and theirs.user_id = v_partner
     and theirs.left_at is null
    where coalesce(c.is_group, false) = false
  ) then
    update public.notifications n
    set is_read = true
    where n.user_id = v_me
      and n.actor_id = v_partner
      and coalesce(n.is_read, false) = false
      and lower(coalesce(n.text, '')) like '% sent you a message%';
  end if;

  return v_changed;
end;
$function$;

-- Remove default PUBLIC execution and explicitly grant only authenticated use.
revoke all on function public.get_my_unread_message_notifications(integer)
  from public, anon;
revoke all on function public.get_my_unread_message_notifications(timestamptz, uuid, integer)
  from public, anon;
revoke all on function public.ack_message_delivered(uuid)
  from public, anon;
revoke all on function public.mark_conversation_read(text)
  from public, anon;

grant execute on function public.get_my_unread_message_notifications(integer)
  to authenticated;
grant execute on function public.get_my_unread_message_notifications(timestamptz, uuid, integer)
  to authenticated;
grant execute on function public.ack_message_delivered(uuid)
  to authenticated;
grant execute on function public.mark_conversation_read(text)
  to authenticated;

commit;
