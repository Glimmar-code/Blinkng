-- Per-device idempotency for activity push delivery.
-- Store a one-way token fingerprint, never the raw FCM registration token.
create table if not exists public.notification_push_device_dispatches (
  notification_id uuid not null references public.notifications(id) on delete cascade,
  token_hash text not null check (token_hash ~ '^[0-9a-f]{64}$'),
  status text not null default 'sending'
    check (status in ('sending', 'sent', 'failed', 'invalid')),
  attempts integer not null default 1 check (attempts > 0),
  last_error text,
  updated_at timestamptz not null default now(),
  primary key (notification_id, token_hash)
);

alter table public.notification_push_device_dispatches enable row level security;
revoke all on table public.notification_push_device_dispatches from public, anon, authenticated;
grant all on table public.notification_push_device_dispatches to service_role;

create index if not exists idx_notification_device_dispatch_retry
  on public.notification_push_device_dispatches(status, updated_at)
  where status in ('failed', 'sending');
