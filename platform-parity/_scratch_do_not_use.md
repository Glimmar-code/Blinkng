## 2026-12-05 — Market chat-first Phase 1 (slice 1): animated contact buttons, Android only

PARITY-EXCEPTION: market-contact-buttons-phase1 — scoped to Android for this slice at the
owner's explicit instruction ("you're working on only apk now"). No Windows/desktop
equivalent is implemented yet. Reason: Phase 1 of the Market roadmap is being delivered
incrementally on Android first; the desktop Marketplace screen has no per-listing contact
UI today (only offers and Paystack checkout), so adding Windows parity would be new desktop
surface, not a like-for-like port, and was deferred by the owner's own direction.

- **Android:** `ProductDetailScreen` now shows animated "Chat on Blink" / "Chat on
  WhatsApp" buttons (press-spring + confirm morph, respects reduce-motion) in place of
  the old single DM/WhatsApp controls. The WhatsApp intent now includes the listing
  title, price and a share link. New `MarketContactActions.kt` holds
  `MarketContactPolicy` (Nigerian WhatsApp number normalization, message templating,
  visible-channel rules) and the `MarketContactButtons` composable. New optional
  `contactChannels` / `onContactIntent` parameters default to existing behavior so
  current callers are unaffected.
- **Backend (staged, not applied to production):**
  `supabase/migrations/20261205090000_market_contact_intent.sql` adds
  `market_items.contact_options`, a `market_contact_events` table (RLS: sellers read
  only their own events; explicit anon/authenticated/service_role grants), and two
  SECURITY DEFINER RPCs — `record_market_contact` (ignores self-contact and inactive
  listings, de-duplicated per buyer/listing/channel/day) and `market_contact_summary`
  (owner-only counts for seller insights).
- **Not done yet:** `onContactIntent` is not wired to the new RPC; sellers cannot yet
  choose which contact channels show; the migration has not been applied anywhere,
  including Testlab/staging. Windows/desktop contact UI, if and when requested, should
  reuse `MarketContactPolicy` by moving it to `shared/` rather than duplicating it.
- **Release hold:** Do not merge to `main` until CI is green on the latest commit and the
  migration has been validated (local Supabase rebuild or equivalent), and do not apply
  the migration to the production Supabase project without separate, explicit approval.

