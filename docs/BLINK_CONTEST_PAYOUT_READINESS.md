# BLINK Contest prize payout readiness

## Current implementation

The contest backend finalizes winners on the server, stores prize allocations in
`public.blink_contest_prizes`, and sends in-app result notifications. The current
`admin_record_blink_contest_prize` RPC is **manual bookkeeping only**. It records
an external receipt/reference and an admin note; it does not initiate or verify a
bank transfer. The admin UI therefore must continue to say that a status is
recorded, not transferred.

## Required release-gated implementation

Do not collect bank account details from every applicant. Only a confirmed winner
should be invited to claim a prize, using an authenticated claim flow linked to
the finalized contest/prize record. A winner notification or official BLINK
Payouts DM should contain the contest, place, prize amount and a secure claim
action—not a full account number.

Before collecting or storing bank data, configure and test a Nigerian payout
provider and its account-resolution capability in the production merchant
account. Store a provider recipient/beneficiary token where possible rather than
retaining raw account numbers. If raw account data must be retained temporarily,
encrypt it with a managed server-side key, restrict access to the finance/service
role, mask it in all UI, and never put it in chat text, push payloads, public RPCs,
or logs.

## Required controls

- Only the user attached to a finalized prize can claim it.
- Validate account name through the provider's account-resolution API and obtain
  explicit winner confirmation before approval.
- Allow edits and re-verification until payout enters processing; afterward use
  a controlled correction flow.
- Use a stable idempotency key for each provider transfer and verify signed
  provider webhooks before marking a prize paid.
- Reconcile transfer references and amounts against provider records.
- Keep immutable audit events for claim, account verification, approval,
  processing, provider result, retries and corrections.
- Restrict finance actions to an authorized role; consider dual approval for
  larger prize values.
- Notify winners of claim required, verified, processing, paid and failed states.
- Treat manual external payout as a clearly labelled fallback until automation
  is configured and tested.

## Current release gate

Automatic payouts and the secure winner bank-claim flow must remain disabled until
the provider account, API credentials, account-resolution API, transfer API,
signed webhook secret, sandbox results and finance-role permissions have been
validated. No UI may imply that a transfer has occurred merely because an admin
changed a database status.
