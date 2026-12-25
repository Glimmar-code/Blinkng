import assert from "node:assert/strict";
import fs from "node:fs";

const legacy = fs.readFileSync(
  new URL("../migrations/20261026121500_idempotent_text_and_group_message_rpc.sql", import.meta.url),
  "utf8",
);
const migration = fs.readFileSync(
  new URL("../migrations/20261225161000_group_message_reply_idempotency.sql", import.meta.url),
  "utf8",
);
const repo = fs.readFileSync(
  new URL("../../app/src/main/java/com/example/data/repository/ChatRepository.kt", import.meta.url),
  "utf8",
);
const viewModel = fs.readFileSync(
  new URL("../../app/src/main/java/com/example/viewmodel/BlinkViewModel.kt", import.meta.url),
  "utf8",
);
const worker = fs.readFileSync(
  new URL("../../app/src/main/java/com/example/data/local/BlinkTextOutboxWorker.kt", import.meta.url),
  "utf8",
);

// Keep the three-argument function for already-released clients.
assert.match(legacy, /blink_send_group_text_idempotent\(\s*p_conversation_id uuid,\s*p_content text,\s*p_client_message_id uuid/s);
assert.match(migration, /blink_send_group_text_idempotent\(\s*p_conversation_id uuid,\s*p_content text,\s*p_client_message_id uuid,\s*p_reply_to_message_id uuid\s*\)/s);

// Replies are part of the idempotency payload; null replies keep the old hash.
assert.match(migration, /when p_reply_to_message_id is null\s+then md5\(v_target \|\| chr\(31\) \|\| v_body\)/s);
assert.match(migration, /v_body \|\| chr\(31\) \|\| p_reply_to_message_id::text/s);
assert.match(migration, /parent\.conversation_id=p_conversation_id/);
assert.match(migration, /coalesce\(parent\.deleted_for_everyone,false\)=false/);
assert.match(migration, /set reply_to_message_id=p_reply_to_message_id/);
assert.match(migration, /m\.reply_to_message_id/);
assert.match(migration, /NOT_AN_ACTIVE_GROUP_MEMBER/);
assert.match(migration, /CLIENT_MESSAGE_ID_REUSED/);
assert.match(migration, /revoke all on function public\.blink_send_group_text_idempotent\(uuid,text,uuid,uuid\)/i);
assert.match(migration, /grant execute on function public\.blink_send_group_text_idempotent\(uuid,text,uuid,uuid\)\s+to authenticated/i);

assert.match(repo, /"p_reply_to_message_id", validReplyId \?: JSONObject\.NULL/);
assert.match(repo, /confirmedReplyId == validReplyId/);
assert.match(repo, /replyToMessageId = confirmedReplyId/);
assert.match(viewModel, /tempId\.removePrefix\("temp_group_"\),\s+replyToMessageId/s);
assert.match(viewModel, /groupId,\s+item\.content,\s+stableId,\s+item\.replyToMessageId/s);
assert.match(worker, /clientId,\s+item\.replyToMessageId/s);

console.log("PASS group reply is validated, persisted, idempotent and retained by Android immediate + durable sends");
