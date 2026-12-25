import assert from "node:assert/strict";
import fs from "node:fs";

const edge = fs.readFileSync(
  new URL("../functions/send-push-notification/index.ts", import.meta.url),
  "utf8",
);
const migration = fs.readFileSync(
  new URL("../migrations/20261225192000_group_message_push_recipient_fanout.sql", import.meta.url),
  "utf8",
);
const fcm = fs.readFileSync(
  new URL("../../app/src/main/java/com/example/notification/BlinkFirebaseMessagingService.kt", import.meta.url),
  "utf8",
);
const model = fs.readFileSync(
  new URL("../../app/src/main/java/com/example/notification/BlinkInAppNotificationCenter.kt", import.meta.url),
  "utf8",
);
const instant = fs.readFileSync(
  new URL("../../app/src/main/java/com/example/notification/InstantChatNotification.kt", import.meta.url),
  "utf8",
);
const helper = fs.readFileSync(
  new URL("../../app/src/main/java/com/example/notification/BlinkNotificationHelper.kt", import.meta.url),
  "utf8",
);
const main = fs.readFileSync(
  new URL("../../app/src/main/java/com/example/MainActivity.kt", import.meta.url),
  "utf8",
);
const receiver = fs.readFileSync(
  new URL("../../app/src/main/java/com/example/notification/NotificationReplyReceiver.kt", import.meta.url),
  "utf8",
);
const worker = fs.readFileSync(
  new URL("../../app/src/main/java/com/example/notification/NotificationReplyWorker.kt", import.meta.url),
  "utf8",
);
const routePolicy = fs.readFileSync(
  new URL("../../app/src/main/java/com/example/notification/ChatNotificationRoutePolicy.kt", import.meta.url),
  "utf8",
);
const routeTests = fs.readFileSync(
  new URL("../../app/src/test/java/com/example/notification/ChatNotificationRoutePolicyTest.kt", import.meta.url),
  "utf8",
);

// Every current active participant except the sender receives an independently gated dispatch.
assert.match(edge, /from\("conversation_participants"\)[\s\S]*?\.eq\("conversation_id", message\.conversation_id\)[\s\S]*?\.neq\("user_id", senderId\)[\s\S]*?\.is\("left_at", null\)[\s\S]*?\.order\("user_id"/);
const activeParticipantQuery = edge.slice(
  edge.indexOf('admin.from("conversation_participants")'),
  edge.indexOf("]);", edge.indexOf('admin.from("conversation_participants")')),
);
assert.ok(activeParticipantQuery.length > 0, "Active participant query is required");
assert.doesNotMatch(activeParticipantQuery, /\.limit\(1\)|\.maybeSingle\(\)/);
assert.match(edge, /for \(const recipientId of recipientIds\)/);
assert.match(edge, /conversation_user_state/);
assert.match(edge, /notification_push_allowed/);
assert.match(edge, /user_chat_privacy/);
assert.match(edge, /message_push_device_dispatches/);
assert.match(edge, /claimDeviceDispatch/);
assert.match(edge, /finishDeviceDispatch/);
assert.match(edge, /deviceClaim\.reason !== "sent" && deviceClaim\.reason !== "invalid"/);
assert.match(edge, /failedDevices\+\+/);
assert.match(edge, /conversation_title:\s*String\(conversation\.title/);
assert.match(edge, /is_group:\s*String\(conversation\.is_group === true\)/);
assert.match(edge, /recipient_id:\s*recipientId/);

// The device idempotency ledger is not accessible from client roles.
assert.match(migration, /primary key \(message_id, recipient_id, token_hash\)/i);
assert.match(migration, /alter table public\.message_push_device_dispatches enable row level security/i);
assert.match(migration, /revoke all on table public\.message_push_device_dispatches from public, anon, authenticated/i);
assert.match(migration, /grant all on table public\.message_push_device_dispatches to service_role/i);

// The exact group route is carried across FCM, foreground banner and system notification.
assert.match(fcm, /data\["is_group"\]/);
assert.match(fcm, /data\["conversation_title"\]/);
assert.match(fcm, /conversationId = conversationId/);
assert.match(fcm, /isGroupConversation = isGroupConversation/);
assert.match(fcm, /conversationTitle = conversationTitle/);
assert.match(model, /val conversationId: String = ""/);
assert.match(model, /val isGroupConversation: Boolean = false/);
assert.match(instant, /\.setGroupConversation\(isGroupConversation\)/);
assert.match(instant, /EXTRA_IS_GROUP_CONVERSATION/);
assert.match(instant, /EXTRA_CONVERSATION_TITLE/);
assert.match(instant, /EXTRA_CHAT_CONVERSATION_ID/);
assert.match(instant, /EXTRA_CHAT_IS_GROUP/);
assert.match(helper, /EXTRA_CHAT_CONVERSATION_ID/);
assert.match(helper, /EXTRA_CHAT_IS_GROUP/);
assert.match(helper, /blink:\/\/chat/);

// Notification taps open an authorized active group, not the sender's direct chat.
assert.match(routePolicy, /ChatNotificationRoute\.Group/);
assert.match(routePolicy, /UUID\.fromString\(conversationId\.trim\(\)\)/);
assert.match(main, /ChatNotificationRoutePolicy\.resolve/);
assert.match(main, /viewModel\.openGroupConversation\(route\.conversationId\)/);
assert.match(main, /event\.conversationId/);
assert.match(routeTests, /groupNotificationUsesConversationIdNotSenderUsername/);
assert.match(routeTests, /invalidGroupConversationIdIsRejected/);

// Quick replies must target the same group and retain one idempotency UUID across retries.
assert.match(receiver, /EXTRA_CONVERSATION_ID/);
assert.match(receiver, /EXTRA_IS_GROUP_CONVERSATION/);
assert.match(receiver, /KEY_IS_GROUP_CONVERSATION to isGroupConversation/);
assert.match(worker, /BlinkGroupRoute\.conversationId\(receiverUsername\)/);
assert.match(worker, /repository\.sendGroupMessage/);
assert.match(worker, /clientMessageId = clientMessageId/);
assert.match(worker, /KEY_IS_GROUP_CONVERSATION/);

console.log("PASS group message fan-out, per-device idempotency, group notification routing and notification quick replies");
