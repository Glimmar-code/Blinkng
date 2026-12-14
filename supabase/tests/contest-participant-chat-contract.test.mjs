import test from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";

const sql = await readFile(new URL("../migrations/20261214120000_blink_contest_participant_chat.sql", import.meta.url), "utf8");

test("participant chat uses isolated entry-scoped tables with no client table grants", () => {
  for (const table of ["blink_contest_messages","blink_contest_thread_pins","blink_contest_message_reports","blink_contest_message_moderation_audit"]) {
    assert.match(sql, new RegExp("create table public\\."+table));
    assert.match(sql, new RegExp("alter table public\\."+table+" enable row level security"));
    assert.match(sql, new RegExp("revoke all on table public\\."+table+" from public,anon,authenticated"));
  }
});

test("message send enforces approved entry, open contest, blocks, bounds, idempotency and rate limit", () => {
  assert.match(sql, /e\.status='approved'/);
  assert.match(sql, /v_contest_status<>'published' or now\(\)>=v_closes/);
  assert.match(sql, /length\(v_content\) not between 1 and 1000/);
  assert.match(sql, /USER_BLOCKED/);
  assert.match(sql, /unique \(entry_id,author_id,request_id\)/);
  assert.match(sql, /MESSAGE_RATE_LIMITED/);
});

test("thread reads paginate and exclude hidden messages and blocked relationships", () => {
  assert.match(sql, /p_before_created_at/);
  assert.match(sql, /least\(greatest\(coalesce\(p_limit,30\),1\),50\)/);
  assert.match(sql, /m\.moderation_status='visible'/);
  assert.match(sql, /b\.blocker_id=v_uid and b\.blocked_id=m\.author_id/);
});

test("only entry owner may pin a visible message belonging to the same entry", () => {
  assert.match(sql, /THREAD_OWNER_ONLY/);
  assert.doesNotMatch(sql, /THREAD_OWNER_CANNOT_MESSAGE_SELF/);
  assert.match(sql, /m\.id=p_message_id and m\.entry_id=p_entry_id and m\.moderation_status='visible'/);
  assert.match(sql, /foreign key \(entry_id,message_id\)/);
});

test("reports are deduplicated and moderation is admin-gated and audited", () => {
  assert.match(sql, /unique\(message_id,reporter_id\)/);
  assert.match(sql, /CANNOT_REPORT_OWN_MESSAGE/);
  assert.match(sql, /private\.require_blink_admin\(\)/);
  assert.match(sql, /insert into public\.blink_contest_message_moderation_audit/);
  assert.match(sql, /reviewed_by=v_actor/);
});

test("all exposed RPCs are revoked then explicitly granted only to authenticated", () => {
  const exposed = ["get_blink_contest_thread","send_blink_contest_message","set_blink_contest_thread_pin","report_blink_contest_message","admin_list_blink_contest_message_reports","admin_set_blink_contest_message_moderation"];
  for (const name of exposed) {
    assert.match(sql, new RegExp("revoke all on function public\\."+name));
    assert.match(sql, new RegExp("grant execute on function public\\."+name+"[\\s\\S]*?to authenticated"));
  }
});
