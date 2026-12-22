import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const repoFile = path => readFileSync(new URL(`../../${path}`, import.meta.url), 'utf8');

test('seller registration uses one atomic RPC instead of broad profile writes', () => {
  const vm = repoFile('app/src/main/java/com/example/viewmodel/BlinkViewModel.kt');
  const service = repoFile('app/src/main/java/com/example/data/supabase/SupabaseService.kt');
  const begin = vm.indexOf('fun activateSellerAccount(');
  const end = vm.indexOf('fun dismissSellerCongratulations()', begin);
  assert.ok(begin >= 0 && end > begin);
  assert.match(vm.slice(begin, end), /saveMarketSellerApplication\(draft, submit\)/);
  assert.match(vm, /sellerApplicationDraftFromJson/);
  assert.match(repoFile('app/src/main/java/com/example/ui/screens/BecomeSellerScreen.kt'), /initialDraft/);
  assert.doesNotMatch(vm.slice(begin, end), /profileRepository\.updateProfile|registerVerifiedMarketSeller|completeMarketSellerProfile/);
  assert.match(service, /rpc\/save_market_seller_application/);
  assert.match(service, /parseSupabaseError\(raw,/);
});

test('seller lifecycle preserves distinct admin approval and retry-safe storage', () => {
  const sql = repoFile('supabase/migrations/20261223010000_market_seller_application_onboarding.sql');
  assert.match(sql, /FOR UPDATE/);
  assert.match(sql, /ON CONFLICT\(user_id\) DO UPDATE/);
  assert.match(sql, /private\.market_seller_approvals/);
  assert.match(sql, /market_seller_has_approval/);
  assert.match(sql, /market_seller_application_status_sync/);
  assert.match(sql, /admin_mark_market_seller_application_under_review/);
  assert.match(sql, /admin_review_market_seller_appeal/);
  assert.match(sql, /application_status IN\s*\('draft','submitted','under_review','approved','rejected'\)/);
});

test('university requests and seller contact preferences are access controlled', () => {
  const sql = repoFile('supabase/migrations/20261223010000_market_seller_application_onboarding.sql');
  assert.match(sql, /show_phone boolean NOT NULL DEFAULT false/);
  assert.match(sql, /show_whatsapp boolean NOT NULL DEFAULT false/);
  assert.match(sql, /PHONE_VISIBILITY_REQUIRES_NUMBER/);
  assert.match(sql, /WHATSAPP_VISIBILITY_REQUIRES_NUMBER/);
  assert.match(sql, /REVOKE ALL ON public\.market_university_requests FROM PUBLIC,anon,authenticated/);
  assert.match(sql, /get_market_public_storefront/);
});

test('seller wizard uses shared catalogue, aliases, ownership filters and six categories', () => {
  const screen = repoFile('app/src/main/java/com/example/ui/screens/BecomeSellerScreen.kt');
  const marketData = repoFile('app/src/main/java/com/example/data/models/MarketData.kt');
  assert.match(screen, /BlinkUniversitySearch\.searchRecords/);
  assert.match(screen, /Ownership\.FEDERAL/);
  assert.match(screen, /Ownership\.STATE/);
  assert.match(screen, /Ownership\.PRIVATE/);
  assert.match(screen, /Store identity.*Location.*Products.*Fulfilment/s);
  assert.match(screen, /categories\.size < 6/);
  assert.match(screen, /onRequestUniversity/);
  assert.match(marketData, /BlinkNigerianUniversities\.all/);
});

test('Android builds retain the contest material opt-in and valid poll timestamp expression', () => {
  const service = repoFile('app/src/main/java/com/example/data/supabase/SupabaseService.kt');
  const contest = repoFile('app/src/main/java/com/example/ui/screens/BlinkContestScreen.kt');
  assert.match(service, /java\.time\.Instant\.ofEpochMilli/);
  assert.doesNotMatch(service, /java\.time\.java\.time/);
  assert.match(contest, /@OptIn\(ExperimentalMaterial3Api::class\)\s*@Composable\s*fun BlinkContestScreen/);
});
