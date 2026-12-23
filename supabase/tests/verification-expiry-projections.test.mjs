import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";

const migration = await readFile(
  new URL("../migrations/20261222220000_verification_expiry_projections.sql", import.meta.url),
  "utf8",
);

test("expiry-aware author projection exposes only public identity fields", () => {
  assert.match(migration, /get_public_profiles_with_verification_by_ids/);
  assert.match(migration, /verification_tier text/);
  assert.match(migration, /verification_expires_at timestamptz/);
  assert.match(migration, /public\.blocks/);
  assert.doesNotMatch(migration, /p\.email|p\.phone|p\.whatsapp/);
});

test("profile connection projection keeps presence privacy and block checks", () => {
  assert.match(migration, /get_profile_connections_with_verification/);
  assert.match(migration, /p\.presence_visibility = 'PUBLIC'/);
  assert.match(migration, /p\.presence_visibility = 'FOLLOWERS'/);
  assert.match(migration, /public\.blocks/);
});

test("search projection preserves private-account filtering and expiry", () => {
  assert.match(migration, /search_profiles_page_with_verification/);
  assert.match(migration, /verification_expires_at timestamptz/);
  assert.match(migration, /private_settings\.private_account/);
});

test("leaderboard expiry projection returns badge, entitlement tier and expiry", () => {
  assert.match(migration, /get_leaderboard_with_verification_expiry/);
  assert.match(migration, /ranked\.verification_badge/);
  assert.match(migration, /ranked\.verification_tier/);
  assert.match(migration, /ranked\.verification_expires_at/);
});

test("new projections revoke default access and grant only authenticated execution", () => {
  for (const signature of [
    "get_public_profiles_with_verification_by_ids(uuid[])",
    "get_profile_connections_with_verification(uuid,text,integer)",
    "search_profiles_page_with_verification(text,integer,text,uuid)",
    "get_leaderboard_with_verification_expiry()",
  ]) {
    assert.ok(migration.includes(
      "revoke all on function public." + signature + " from public, anon, authenticated"
    ));
    assert.ok(migration.includes(
      "grant execute on function public." + signature + " to authenticated"
    ));
  }
});

test("Phase 3 discovery wrapper enriches existing ranked results from redacted profiles", () => {
  assert.match(migration, /search_discovery_with_verification/);
  assert.match(migration, /security invoker/);
  assert.match(migration, /public\.search_discovery\(/);
  assert.match(migration, /public\.get_public_profiles_with_verification_by_ids/);
  assert.match(migration, /author_profile/);
  assert.match(migration, /verification_expires_at/);
  assert.match(migration, /grant execute on function public\.search_discovery_with_verification/);
});
