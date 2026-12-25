-- Track each recipient device independently for group/direct message pushes.
-- A message-level lease prevents concurrent senders; this ledger prevents a
-- partial retry from resending to devices that already received the message.
create table if not exists public.message_push_device_dispatches (
  message_id uuid not null references public.messages(id) on delete cascade,
  recipient_id uuid not null references auth.users(id) on delete cascade,
  token_hash text not null check (char_length(token_hash) = 64),
  status text not null default 'sending'
    check (status in ('sending','sent','failed','invalid')),
  attempts integer not null default 1 check (attempts >= 1),
  last_error text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  primary key (message_id, recipient_id, token_hash)
);

alter table public.message_push_device_dispatches enable row level security;
revoke all on table public.message_push_device_dispatches from public, anon, authenticated;
grant all on table public.message_push_device_dispatches to service_role;

create index if not exists message_push_device_dispatches_recipient_idx
  on public.message_push_device_dispatches(recipient_id, updated_at desc);

comment on table public.message_push_device_dispatches is
  'Service-role-only idempotency ledger for per-recipient FCM devices. Successful devices are not resent when another group recipient or token needs a retry.';
