-- Market chat-first Phase 1: contact options + contact-intent tracking.
-- STAGED ONLY: not applied to production. Additive and non-destructive.
-- Rollback steps live in docs/integration/market-contact-intent-rollback.md.

alter table public.market_items
  add column if not exists contact_options text[] not null default array['blink_chat','whatsapp']::text[];

alter table public.market_items
  drop constraint if exists market_items_contact_options_valid;
alter table public.market_items
  add constraint market_items_contact_options_valid
  check (contact_options <@ array['blink_chat','whatsapp','phone']::text[] and cardinality(contact_options) >= 1);

create table if not exists public.market_contact_events (
  id uuid primary key default gen_random_uuid(),
  item_id uuid not null references public.market_items(id) on delete cascade,
  seller_id uuid not null,
  buyer_id uuid not null,
  channel text not null check (channel in ('blink_chat','whatsapp','phone')),
  event_day date not null default (now() at time zone 'utc')::date,
  created_at timestamptz not null default now(),
  -- one counted contact per buyer, listing, channel and day: stops self-inflation by repeat taps
  unique (item_id, buyer_id, channel, event_day)
);

create index if not exists market_contact_events_item_idx
  on public.market_contact_events (item_id, created_at desc);
create index if not exists market_contact_events_seller_idx
  on public.market_contact_events (seller_id, created_at desc);

alter table public.market_contact_events enable row level security;

-- Sellers may read events on their own listings; nobody writes directly (RPC only).
drop policy if exists market_contact_events_seller_read on public.market_contact_events;
create policy market_contact_events_seller_read on public.market_contact_events
  for select to authenticated using (seller_id = (select auth.uid()));

-- Explicit Data API privileges (least privilege): anon none, authenticated read-only
-- (further limited by RLS), service_role full access for trusted backend jobs.
revoke all on public.market_contact_events from anon;
revoke all on public.market_contact_events from authenticated;
grant select on public.market_contact_events to authenticated;
grant select, insert, update, delete on public.market_contact_events to service_role;

create or replace function public.record_market_contact(p_item_id uuid, p_channel text)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_seller uuid;
  v_inserted int;
begin
  if v_uid is null then
    raise exception 'authentication required' using errcode = '28000';
  end if;
  if p_channel not in ('blink_chat','whatsapp','phone') then
    raise exception 'invalid channel' using errcode = '22023';
  end if;

  select seller_id into v_seller
  from public.market_items
  where id = p_item_id and status = 'active' and coalesce(is_sold,false) = false;

  if v_seller is null then
    return false;            -- unknown / inactive listing: ignore silently
  end if;
  if v_seller = v_uid then
    return false;            -- sellers cannot inflate their own numbers
  end if;

  insert into public.market_contact_events (item_id, seller_id, buyer_id, channel)
  values (p_item_id, v_seller, v_uid, p_channel)
  on conflict (item_id, buyer_id, channel, event_day) do nothing;
  get diagnostics v_inserted = row_count;
  return v_inserted > 0;
end;
$$;

revoke all on function public.record_market_contact(uuid, text) from public, anon;
grant execute on function public.record_market_contact(uuid, text) to authenticated;

-- Owner-only summary for seller insights, e.g. "12 chats, 3 WhatsApp clicks".
create or replace function public.market_contact_summary(p_item_id uuid, p_days int default 30)
returns table (channel text, contacts bigint, unique_buyers bigint)
language sql
stable
security definer
set search_path = public
as $$
  select e.channel, count(*)::bigint, count(distinct e.buyer_id)::bigint
  from public.market_contact_events e
  where e.item_id = p_item_id
    and e.seller_id = auth.uid()
    and e.created_at >= now() - make_interval(days => greatest(1, least(p_days, 365)))
  group by e.channel;
$$;

revoke all on function public.market_contact_summary(uuid, int) from public, anon;
grant execute on function public.market_contact_summary(uuid, int) to authenticated;
