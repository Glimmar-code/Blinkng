-- Retire contest winner bank-account claims and Paystack transfers.
-- Historical payout/claim rows are retained for audit; new claims and transfers are disabled.
begin;

insert into private.blink_economy_config(key, bool_value, updated_at)
values
  ('blink_contest_claims_enabled', false, now()),
  ('blink_contest_payouts_enabled', false, now())
on conflict (key) do update
  set bool_value = false, updated_at = now();

drop trigger if exists blink_contest_payout_notice_after_results on public.blink_contests;

revoke all on function public.get_blink_contest_prize_claim_context(uuid)
  from public, anon, authenticated;
revoke all on function public.get_my_blink_contest_prize_claims(integer)
  from public, anon, authenticated;
revoke all on function public.get_my_blink_contest_payout_messages(integer)
  from public, anon, authenticated;
revoke all on function public.mark_blink_contest_payout_message_read(uuid)
  from public, anon, authenticated;
revoke all on function public.record_blink_contest_prize_claim(uuid, uuid, text, text, text, text, text)
  from public, anon, authenticated, service_role;
revoke all on function public.admin_list_blink_contest_payouts(text, integer)
  from public, anon, authenticated;
revoke all on function public.admin_approve_blink_contest_payout(uuid, text)
  from public, anon, authenticated;
revoke all on function public.get_blink_contest_payout_transfer_request(uuid)
  from public, anon, authenticated;
revoke all on function public.mark_blink_contest_payout_submitted(uuid)
  from public, anon, authenticated, service_role;
revoke all on function public.mark_blink_contest_payout_processing(uuid, text)
  from public, anon, authenticated, service_role;
revoke all on function public.reconcile_blink_contest_payout(text, text, text)
  from public, anon, authenticated, service_role;
revoke all on function public.get_blink_contest_payout_attempt(text)
  from public, anon, authenticated, service_role;
revoke all on function public.get_blink_contest_payout_runtime_flags()
  from public, anon, authenticated, service_role;

commit;
