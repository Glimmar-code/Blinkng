# BLINK Spin audit — Stage 1 continuation (2026-12-14)

This supplement records the deeper review of the existing Spin implementation against the repository's own approved-workflow documents. It does not authorize a prize schedule change or a production migration.

## Governing approval gate

`docs/BLINK_ROADMAP_TODO_20261114.md` says Stage 4 is **do not implement before approval** and requires an exact 100-prize schedule, all odds and expected values, the Jumia voucher and monthly cap, lucky-hour pools, pity trigger, streak/ticket expiry, and capped ad reward to be presented for explicit owner approval before implementation.

A personal-context search did not find an explicit owner approval of that exact schedule. General approval to build BLINK or "add all" is not treated as approval of the financial prize schedule. Therefore no wheel probability, prize value, paid-spin behavior, or live production configuration is changed in this continuation.

## Further source findings

### Existing Spin RPC

Reviewed `supabase/migrations/20261206120000_blink_spin_wheel_v1.sql`:
- `spin_blink_wheel` takes an advisory transaction lock per user, locks the user's state row, debits paid spins through `private.blink_spin_move_coins`, grants coin/ticket/catalog rewards, records history, and returns the balance. These are source-code observations, not a fresh isolated integration test.
- Pity currently advances for every non-free paid-tier spin, including ticket-funded spins. The roadmap says pity is for paid spins; whether ticket-funded spins qualify is not explicitly defined in the owner-approved schedule. Hold correction until that rule is approved.
- The RPC has no client idempotency key. A network timeout after the server commits can leave the client unsure whether the spin was consumed. Add an idempotent request/receipt contract with a unique client request ID and server-side replay result before production use.
- `get_blink_spin_wheels` exposes the configured `weight` and `lucky_weight` and the client displays them. Confirm all active weights sum to 100 for every normal and lucky pool and reject invalid configurations rather than silently normalizing unexpected schedules.
- The server-side prize grant for item rewards checks the catalog entry exists and writes inventory in the same transaction. Confirm item ownership/stacking/expiry semantics for each configured item before claiming the value is realizable.
- Lucky hour is evaluated using `Africa/Lagos` local hour 00:00–00:59; the paid-tier pool uses only rows with `lucky_weight`. The configured 10-prize pools each sum to 100.
- The lucky-hour cap is counted from the previous rolling hour for rows flagged lucky-hour, rather than by a persisted Lagos-hour bucket. Verify boundary behavior and concurrency with tests.
- The spin history table is written server-side, but the inspected Android page/service has no history reader or history screen.
- The SQL file's header still says "TESTLAB ONLY" and "NOT applied to live project", while live Supabase migration history reports `blink_spin_wheel_v1` applied on 2026-12-07. Reconcile this stale source comment and document the actual deployment provenance; do not infer the live schema from the file header.

### Configured economics (source values, not a recommended schedule)

| Tier | Normal expected value | Cost | Lucky-hour expected value | Cost |
|---|---:|---:|---:|---:|
| 100 | 67.299 | 100 | 99.990 | 100 |
| 500 | 320.268 | 500 | 499.998 | 500 |
| 1,000 | 662.620 | 1,000 | 999.999 | 1,000 |

The calculations use `sum(value_coins × weight / 100)` over the configured prize rows. This assumes the configured `value_coins` correctly represents the owner's cost/value for every catalog item, ticket and bundle; that assumption has not been independently validated. Lucky-hour returns are effectively break-even, not below cost.

**Missing from the current 100 configured prize rows:** the required fixed-value Jumia voucher on the 1,000 tier and its monthly redemption cap. Do not invent voucher value, odds, inventory, funding source, redemption provider or cap.

### Android gaps confirmed by source search

- `BlinkSpinService` supports state and spin only; no history RPC client, no history UI, no idempotency request ID, and no distinct rewarded-ad claim flow.
- In `BlinkSpinPage`, Buy Coins and Earn Coins call the same `BlinkSpinBridge.onGetCoins` callback.
- `BlinkSpinEntry` limits the expanding banner to 300dp and triggers it once per Lagos date. The required roadmap also lists ticker, win cards, win-back, gifts/tickets and history; these are not fully delivered by the current entry/page source.
- The current banner shows top prizes by the `value` field, which is a display value, not necessarily a fair/verified cost value for bundled items.
- The client animates a decorative wheel for 20 seconds regardless of actual network latency, then adds a local random visual rotation. This is only presentation; the server remains authoritative. Review cancellation/retry behavior so users are not left uncertain about a committed spin.

### Platform parity

`platform-parity/changes.md` records PR #716 as an Android-only native Spin UI exception; Windows does not expose the Spin entry/page. Shared server-side reward rules exist, but the owner brief and `AGENTS.md` require equivalent Windows feature capability or a narrowly documented form-factor exception. The next implementation must inspect the desktop navigation and add a desktop-native Spin experience or a deliberate parity decision in the same PR; it must not claim current cross-platform UI parity.

### Policy/release gate

The roadmap and Play readiness docs keep paid chance-based mechanics disabled until Nigerian legal, Google Play policy, odds disclosure and age-safety review are complete. Do not enable cash-funded chance-based spins, Paystack digital coin checkout, Play Billing SKUs, vouchers or rewarded ads merely by adding UI. Provider verification, ad-network callback verification, server-side caps and an approved age/region policy are separate mandatory gates.

## Next safe work

1. Obtain explicit approval of the complete prize/economy schedule and clarify whether ticket spins advance pity, the exact ad cap/reward, ticket expiry, Jumia voucher amount/odds/monthly cap, and prize-cost basis.
2. In parallel, inspect the existing desktop navigation and shared/test structure; propose a parity implementation without changing prize economics.
3. Design and test an idempotent spin request/receipt contract in isolated local tests before any production migration.
4. Build history, distinct ad/coin actions, banner triggers, win cards and win-back only against approved, existing server contracts; no mock rewards.
5. Keep paid chance-based launch held until policy and age-safety gates pass.

**No app source, prize schedule, live database, payment setting, ad setting, production branch, or release artifact was changed by this audit.**
