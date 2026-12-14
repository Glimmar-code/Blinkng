import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const migration = readFileSync(
  new URL("../migrations/20260908153000_notification_delivery_completion.sql", import.meta.url),
  "utf8",
).toLowerCase();

test("server notification preference policy maps every supported notification category", () => {
  const mappings = [
    ["message", "messages_enabled"],
    ["incoming_call", "calls_enabled"],
    ["call_update", "calls_enabled"],
    ["mention", "mentions_enabled"],
    ["comment", "comments_enabled"],
    ["reply", "comments_enabled"],
    ["follow", "follows_enabled"],
    ["market", "market_enabled"],
    ["market_order", "market_enabled"],
    ["admin", "admin_enabled"],
    ["security", "security_enabled"],
    ["coin", "coins_enabled"],
    ["story", "stories_enabled"],
    ["story_like", "stories_enabled"],
    ["reel", "reels_enabled"],
    ["vip", "vip_enabled"],
    ["boost", "boosts_enabled"],
  ];
  for (const [kind, column] of mappings) {
    assert.match(
      migration,
      new RegExp(`when '${kind}' then p\\.${column}`),
      `Missing server-side preference mapping for ${kind}`,
    );
  }
  assert.match(migration, /else p\.social_enabled/);
});

test("quiet-hours policy handles daytime, overnight, equal endpoints and critical bypass", () => {
  assert.match(migration, /p\.quiet_start_minute < p\.quiet_end_minute/);
  assert.match(migration, /v_minute >= p\.quiet_start_minute and v_minute < p\.quiet_end_minute/);
  assert.match(migration, /v_minute >= p\.quiet_start_minute or v_minute < p\.quiet_end_minute/);
  assert.match(migration, /p\.quiet_start_minute = p\.quiet_end_minute[\s\S]*v_quiet := false/);
  assert.match(
    migration,
    /in \('security', 'incoming_call', 'call_update'\)/,
    "Security and call alerts must retain their documented quiet-hour bypass",
  );
});

test("invalid timezone falls back to UTC and helper is service-role only", () => {
  assert.match(migration, /exception when others then[\s\S]*p_at at time zone 'utc'/);
  assert.match(migration, /revoke all on function public\.notification_push_allowed\(uuid, text, timestamptz\) from public, anon, authenticated/);
  assert.match(migration, /grant execute on function public\.notification_push_allowed\(uuid, text, timestamptz\) to service_role/);
});
