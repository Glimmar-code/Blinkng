import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "npm:@supabase/supabase-js@2.57.4";
import { verifiedNotificationActor, pushPreferenceDecision } from "../_shared/push-gates.mjs";
import { chatPushPreview } from "../_shared/chat-preview.mjs";

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), {
  status,
  headers: { "Content-Type": "application/json", "Connection": "keep-alive" },
});

let firebaseTokenCache: { token: string; projectId: string; expiresAt: number } | null = null;


function base64Url(input: string): string {
  return btoa(input).replaceAll("+", "-").replaceAll("/", "_").replaceAll("=", "");
}

async function firebaseAccessToken(
  serviceAccountJson: string,
): Promise<{ token?: string; projectId?: string; error?: string }> {
  const nowMs = Date.now();
  if (firebaseTokenCache && firebaseTokenCache.expiresAt > nowMs + 60_000) {
    return { token: firebaseTokenCache.token, projectId: firebaseTokenCache.projectId };
  }

  try {
    const sa = JSON.parse(serviceAccountJson);
    if (!sa.client_email || !sa.private_key || !sa.project_id) {
      return { error: "Invalid Firebase service account" };
    }

    const now = Math.floor(nowMs / 1000);
    const header = base64Url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
    const claim = base64Url(JSON.stringify({
      iss: sa.client_email,
      scope: "https://www.googleapis.com/auth/firebase.messaging",
      aud: "https://oauth2.googleapis.com/token",
      iat: now,
      exp: now + 3600,
    }));

    const pem = String(sa.private_key)
      .replace("-----BEGIN PRIVATE KEY-----", "")
      .replace("-----END PRIVATE KEY-----", "")
      .replace(/\s/g, "");
    const keyBytes = Uint8Array.from(atob(pem), (c) => c.charCodeAt(0));
    const key = await crypto.subtle.importKey(
      "pkcs8",
      keyBytes,
      { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
      false,
      ["sign"],
    );
    const input = new TextEncoder().encode(`${header}.${claim}`);
    const signature = new Uint8Array(
      await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, input),
    );
    const signed = `${header}.${claim}.${base64Url(String.fromCharCode(...signature))}`;

    const response = await fetch("https://oauth2.googleapis.com/token", {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({
        grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
        assertion: signed,
      }),
    });
    if (!response.ok) return { error: `Firebase OAuth failed (${response.status})` };

    const body = await response.json();
    const accessToken = String(body.access_token ?? "");
    if (!accessToken) return { error: "Firebase OAuth returned no access token" };
    const expiresInSeconds = Number(body.expires_in ?? 3600);
    firebaseTokenCache = {
      token: accessToken,
      projectId: String(sa.project_id),
      expiresAt: nowMs + Math.max(300, expiresInSeconds - 120) * 1000,
    };
    return { token: accessToken, projectId: String(sa.project_id) };
  } catch (error) {
    return { error: error instanceof Error ? error.message : "Firebase auth failed" };
  }
}

function isUnregisteredFcmToken(status: number, responseText: string): boolean {
  const text = responseText.toUpperCase();
  return status === 404 || text.includes("UNREGISTERED") || text.includes("REGISTRATION-TOKEN-NOT-REGISTERED");
}

type DispatchClaim = { proceed: boolean; tracked: boolean; attempts: number; reason?: string; retryable?: boolean };

async function claimDispatch(
  admin: ReturnType<typeof createClient>,
  messageId: string,
): Promise<DispatchClaim> {
  const { data: existing, error: readError } = await admin
    .from("message_push_dispatches")
    .select("status,attempts,updated_at")
    .eq("message_id", messageId)
    .maybeSingle();

  if (readError) return { proceed: false, tracked: false, attempts: 0, reason: "dispatch_ledger_unavailable", retryable: true };

  if (existing) {
    if (existing.status === "sent") {
      return { proceed: false, tracked: true, attempts: Number(existing.attempts ?? 1), reason: "already_sent" };
    }

    const ageMs = Date.now() - Date.parse(String(existing.updated_at ?? ""));
    if (existing.status === "sending" && Number.isFinite(ageMs) && ageMs < 120_000) {
      return { proceed: false, tracked: true, attempts: Number(existing.attempts ?? 1), reason: "already_sending" };
    }

    const previousAttempts = Number(existing.attempts ?? 0);
    if (previousAttempts >= 8) {
      return { proceed: false, tracked: true, attempts: previousAttempts, reason: "attempt_limit" };
    }
    const attempts = previousAttempts + 1;
    // Compare-and-swap the previous claim version. Another caller may have
    // claimed this exact failed/expired message after our first read.
    const { data: claimed, error } = await admin
      .from("message_push_dispatches")
      .update({ status: "sending", attempts, last_error: null, updated_at: new Date().toISOString() })
      .eq("message_id", messageId)
      .eq("status", existing.status)
      .eq("updated_at", existing.updated_at)
      .select("message_id")
      .maybeSingle();
    if (error) return { proceed: false, tracked: false, attempts, reason: "dispatch_ledger_unavailable", retryable: true };
    return claimed
      ? { proceed: true, tracked: true, attempts }
      : { proceed: false, tracked: true, attempts, reason: "concurrent_dispatch" };
  }

  const { error: insertError } = await admin
    .from("message_push_dispatches")
    .insert({ message_id: messageId, status: "sending", attempts: 1, updated_at: new Date().toISOString() });

  if (!insertError) return { proceed: true, tracked: true, attempts: 1 };
  if (String(insertError.code ?? "") === "23505") {
    return { proceed: false, tracked: true, attempts: 1, reason: "concurrent_dispatch" };
  }
  return { proceed: false, tracked: false, attempts: 1, reason: "dispatch_ledger_unavailable", retryable: true };
}

async function finishDispatch(
  admin: ReturnType<typeof createClient>,
  messageId: string,
  tracked: boolean,
  ok: boolean,
  errorText = "",
) {
  if (!tracked) return;
  await admin
    .from("message_push_dispatches")
    .update({
      status: ok ? "sent" : "failed",
      last_error: errorText ? errorText.slice(0, 600) : null,
      updated_at: new Date().toISOString(),
    })
    .eq("message_id", messageId);
}

type DeviceDispatchClaim = {
  proceed: boolean;
  attempts: number;
  reason?: string;
  retryable?: boolean;
};

async function hashFcmToken(token: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(token));
  return Array.from(new Uint8Array(digest))
    .map(value => value.toString(16).padStart(2, "0"))
    .join("");
}

async function claimDeviceDispatch(
  admin: ReturnType<typeof createClient>,
  messageId: string,
  recipientId: string,
  tokenHash: string,
): Promise<DeviceDispatchClaim> {
  const { data: existing, error: readError } = await admin
    .from("message_push_device_dispatches")
    .select("status,attempts,updated_at")
    .eq("message_id", messageId)
    .eq("recipient_id", recipientId)
    .eq("token_hash", tokenHash)
    .maybeSingle();

  if (readError) return { proceed: false, attempts: 0, reason: "device_ledger_unavailable", retryable: true };
  if (existing?.status === "sent" || existing?.status === "invalid") {
    return { proceed: false, attempts: Number(existing.attempts ?? 1), reason: existing.status };
  }

  const ageMs = existing ? Date.now() - Date.parse(String(existing.updated_at ?? "")) : Number.POSITIVE_INFINITY;
  if (existing?.status === "sending" && Number.isFinite(ageMs) && ageMs < 120_000) {
    return { proceed: false, attempts: Number(existing.attempts ?? 1), reason: "already_sending" };
  }

  const attempts = Number(existing?.attempts ?? 0) + 1;
  if (attempts > 8) {
    return { proceed: false, attempts: attempts - 1, reason: "device_attempt_limit" };
  }

  const next = {
    status: "sending",
    attempts,
    last_error: null,
    updated_at: new Date().toISOString(),
  };
  if (existing) {
    const { data: claimed, error } = await admin
      .from("message_push_device_dispatches")
      .update(next)
      .eq("message_id", messageId)
      .eq("recipient_id", recipientId)
      .eq("token_hash", tokenHash)
      .eq("status", existing.status)
      .eq("updated_at", existing.updated_at)
      .select("message_id")
      .maybeSingle();
    if (error) return { proceed: false, attempts, reason: "device_ledger_unavailable", retryable: true };
    return claimed
      ? { proceed: true, attempts }
      : { proceed: false, attempts, reason: "concurrent_device_dispatch" };
  }

  const { error } = await admin.from("message_push_device_dispatches").insert({
    message_id: messageId,
    recipient_id: recipientId,
    token_hash: tokenHash,
    ...next,
  });
  if (error?.code === "23505") {
    return { proceed: false, attempts, reason: "concurrent_device_dispatch" };
  }
  return error
    ? { proceed: false, attempts, reason: "device_ledger_unavailable", retryable: true }
    : { proceed: true, attempts };
}

async function finishDeviceDispatch(
  admin: ReturnType<typeof createClient>,
  messageId: string,
  recipientId: string,
  tokenHash: string,
  status: "sent" | "failed" | "invalid",
  detail = "",
): Promise<boolean> {
  const { error } = await admin
    .from("message_push_device_dispatches")
    .update({
      status,
      last_error: detail ? detail.slice(0, 600) : null,
      updated_at: new Date().toISOString(),
    })
    .eq("message_id", messageId)
    .eq("recipient_id", recipientId)
    .eq("token_hash", tokenHash);
  return !error;
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "POST required" }, 405);

  const auth = req.headers.get("Authorization") ?? "";

  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  const serviceRole = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!supabaseUrl || !serviceRole) {
    return json({ error: "Supabase server configuration missing" }, 503);
  }
  // Only the server-side minute worker can use the service-role JWT. It never
  // accepts a sender ID from the payload; the message's persisted sender is
  // resolved below. Ordinary app callers must still pass verified Auth JWTs.
  const isInternalRetry = auth === `Bearer ${serviceRole}`;
  const authenticatedSenderId = isInternalRetry
    ? null
    : await verifiedNotificationActor(auth, token => createClient(
      supabaseUrl,
      serviceRole,
      { auth: { persistSession: false, autoRefreshToken: false } },
    ).auth.getUser(token));
  if (!isInternalRetry && !authenticatedSenderId) {
    return json({ error: "Unauthorized" }, 401);
  }

  let messageId = "";
  try {
    const payload = await req.json();
    messageId = String(payload?.message_id ?? "").trim();
  } catch {
    return json({ error: "Invalid JSON" }, 400);
  }
  if (!messageId) return json({ error: "message_id is required" }, 400);

  const admin = createClient(supabaseUrl, serviceRole, {
    auth: { persistSession: false, autoRefreshToken: false },
  });

  const { data: message, error: messageError } = await admin
    .from("messages")
    .select("id,conversation_id,sender_id,content,deleted_for_everyone")
    .eq("id", messageId)
    .maybeSingle();
  if (messageError) return json({ error: "Unable to load message" }, 500);
  if (!message) return json({ error: "Message not found" }, 404);
  const senderId = String(message.sender_id ?? "");
  if (!senderId) return json({ error: "Message sender is unavailable" }, 503);
  if (!isInternalRetry && message.sender_id !== authenticatedSenderId) {
    return json({ error: "Forbidden" }, 403);
  }
  // A delayed retry must never revive content that was deleted for everyone
  // after its original push failed.
  if (message.deleted_for_everyone === true) {
    const deletedClaim = await claimDispatch(admin, messageId);
    if (deletedClaim.proceed) {
      await finishDispatch(admin, messageId, deletedClaim.tracked, true, "message_deleted");
    }
    return json({ ok: true, skipped: "message_deleted" });
  }

  const [{ data: conversation, error: conversationError }, { data: participantRows, error: participantError }] =
    await Promise.all([
      admin.from("conversations")
        .select("id,is_group,title")
        .eq("id", message.conversation_id)
        .maybeSingle(),
      admin.from("conversation_participants")
        .select("user_id")
        .eq("conversation_id", message.conversation_id)
        .neq("user_id", senderId)
        .is("left_at", null)
        .order("user_id", { ascending: true }),
    ]);
  if (conversationError || !conversation) {
    return json({ error: "Unable to resolve conversation" }, 503);
  }
  if (participantError) return json({ error: "Unable to resolve active recipients" }, 503);

  const recipientIds = [...new Set((participantRows ?? [])
    .map(row => String(row.user_id ?? "").trim())
    .filter(id => id && id !== senderId))];
  if (recipientIds.length === 0) {
    const emptyAudienceClaim = await claimDispatch(admin, messageId);
    if (emptyAudienceClaim.proceed) {
      await finishDispatch(admin, messageId, emptyAudienceClaim.tracked, true, "no_active_recipients");
    }
    return json({ ok: true, skipped: "no_active_recipients" });
  }

  const { data: sender, error: senderError } = await admin
    .from("profiles")
    .select("username,full_name,avatar_url")
    .eq("id", senderId)
    .maybeSingle();
  if (senderError) return json({ error: "Unable to resolve message sender" }, 503);

  const firebaseJson = Deno.env.get("FIREBASE_SERVICE_ACCOUNT_JSON");
  if (!firebaseJson) return json({ error: "Firebase server credential is not configured" }, 503);

  const claim = await claimDispatch(admin, messageId);
  if (!claim.proceed) {
    if (claim.retryable) return json({ error: claim.reason ?? "dispatch_ledger_unavailable", retryable: true }, 503);
    return json({ ok: true, skipped: claim.reason ?? "duplicate", attempts: claim.attempts });
  }

  const firebase = await firebaseAccessToken(firebaseJson);
  if (!firebase.token || !firebase.projectId) {
    await finishDispatch(admin, messageId, claim.tracked, false, firebase.error ?? "Firebase authentication failed");
    return json({ error: firebase.error ?? "Firebase authentication failed", retryable: true }, 502);
  }

  const senderUsername = String(sender?.username ?? "");
  const senderName = String(sender?.full_name ?? (senderUsername || "Blink user"));
  const senderAvatar = String(sender?.avatar_url ?? "");
  let deliveredDevices = 0;
  let failedDevices = 0;
  let skippedRecipients = 0;
  let attemptedDevices = 0;
  const failureDetails: string[] = [];

  // Process every current, active participant independently. A muted member or
  // a broken device token must never stop delivery to the remaining group.
  for (const recipientId of recipientIds) {
    const { data: recipientState, error: recipientStateError } = await admin
      .from("conversation_user_state")
      .select("is_muted,muted_until")
      .eq("conversation_id", message.conversation_id)
      .eq("user_id", recipientId)
      .maybeSingle();
    if (recipientStateError) {
      failedDevices++;
      failureDetails.push("conversation_preferences_unavailable");
      continue;
    }
    if (recipientState?.is_muted === true) {
      const mutedUntil = String(recipientState.muted_until ?? "").trim();
      const timedMuteActive = !mutedUntil || Date.parse(mutedUntil) > Date.now();
      if (timedMuteActive) {
        skippedRecipients++;
        continue;
      }
    }

    const { data: allowed, error: allowedError } = await admin.rpc("notification_push_allowed", {
      p_user_id: recipientId,
      p_type: "message",
    });
    const preference = pushPreferenceDecision(allowed, allowedError);
    if (preference === "retry") {
      failedDevices++;
      failureDetails.push("notification_preferences_unavailable");
      continue;
    }
    if (preference === "skip") {
      skippedRecipients++;
      continue;
    }

    const [{ data: chatPrivacy, error: chatPrivacyError }, { data: tokenRows, error: tokenRowsError },
      { data: legacyRecipient, error: legacyRecipientError }] = await Promise.all([
      admin.from("user_chat_privacy")
        .select("notification_preview")
        .eq("user_id", recipientId)
        .maybeSingle(),
      admin.from("fcm_tokens")
        .select("token")
        .eq("user_id", recipientId)
        .eq("is_active", true)
        .order("updated_at", { ascending: false })
        .limit(20),
      admin.from("profiles")
        .select("fcm_token")
        .eq("id", recipientId)
        .maybeSingle(),
    ]);
    if (chatPrivacyError) {
      failedDevices++;
      failureDetails.push("chat_preview_preferences_unavailable");
      continue;
    }
    if (tokenRowsError || legacyRecipientError) {
      failedDevices++;
      failureDetails.push("recipient_tokens_unavailable");
      continue;
    }

    const tokens = new Set<string>();
    for (const row of tokenRows ?? []) {
      const token = String(row?.token ?? "").trim();
      if (token) tokens.add(token);
    }
    const legacyToken = String(legacyRecipient?.fcm_token ?? "").trim();
    if (legacyToken) tokens.add(legacyToken);
    if (tokens.size === 0) {
      skippedRecipients++;
      continue;
    }

    const preview = chatPushPreview(
      String(chatPrivacy?.notification_preview ?? "hidden"),
      senderName,
      message.content,
      senderAvatar,
      senderUsername,
      senderId,
    );
    const data = {
      type: "message",
      title: preview.title,
      body: preview.body,
      recipient_id: recipientId,
      sender_id: preview.senderId,
      sender_username: preview.senderUsername,
      sender_name: preview.senderName,
      sender_avatar: preview.senderAvatar,
      conversation_id: String(message.conversation_id),
      conversation_title: String(conversation.title ?? ""),
      is_group: String(conversation.is_group === true),
      message_id: String(message.id),
    };

    for (const token of tokens) {
      attemptedDevices++;
      const tokenHash = await hashFcmToken(token);
      const deviceClaim = await claimDeviceDispatch(admin, messageId, recipientId, tokenHash);
      if (!deviceClaim.proceed) {
        // Only successful/invalid tokens are terminal. A live claim, contention
        // or retry ceiling must keep the message-level ledger open for recovery.
        if (deviceClaim.reason !== "sent" && deviceClaim.reason !== "invalid") {
          failedDevices++;
          failureDetails.push(deviceClaim.reason ?? "device_dispatch_unavailable");
        }
        continue;
      }

      try {
        const response = await fetch(
          `https://fcm.googleapis.com/v1/projects/${firebase.projectId}/messages:send`,
          {
            method: "POST",
            headers: {
              Authorization: `Bearer ${firebase.token}`,
              "Content-Type": "application/json",
            },
            body: JSON.stringify({
              message: {
                token,
                data,
                android: {
                  priority: "HIGH",
                  ttl: "86400s",
                },
              },
            }),
          },
        );
        const responseText = await response.text();
        const invalidToken = !response.ok && isUnregisteredFcmToken(response.status, responseText);
        if (invalidToken) {
          await admin.from("fcm_tokens")
            .update({ is_active: false, updated_at: new Date().toISOString() })
            .eq("token", token);
          await admin.from("profiles")
            .update({ fcm_token: null })
            .eq("id", recipientId)
            .eq("fcm_token", token);
        }

        const deviceStatus = response.ok ? "sent" : (invalidToken ? "invalid" : "failed");
        const ledgerSaved = await finishDeviceDispatch(
          admin, messageId, recipientId, tokenHash, deviceStatus,
          response.ok ? "" : responseText.slice(0, 600),
        );
        if (!ledgerSaved) {
          failedDevices++;
          failureDetails.push("device_ledger_update_failed");
        }
        if (response.ok) {
          deliveredDevices++;
        } else if (!invalidToken) {
          failedDevices++;
          failureDetails.push(`fcm_${response.status}:${responseText.slice(0, 200)}`);
        }
      } catch (error) {
        const detail = error instanceof Error ? error.message : "FCM request failed";
        const ledgerSaved = await finishDeviceDispatch(
          admin, messageId, recipientId, tokenHash, "failed", detail,
        );
        failedDevices++;
        failureDetails.push(ledgerSaved ? detail.slice(0, 200) : "device_ledger_update_failed");
      }
    }
  }

  const dispatchComplete = failedDevices === 0;
  const failureText = [...new Set(failureDetails)].slice(0, 12).join(" | ");
  await finishDispatch(admin, messageId, claim.tracked, dispatchComplete, failureText);

  return json({
    ok: dispatchComplete,
    recipients: recipientIds.length,
    delivered: deliveredDevices,
    failed: failedDevices,
    skipped: skippedRecipients,
    devices: attemptedDevices,
    attempts: claim.attempts,
    retryable: !dispatchComplete,
    failures: failureDetails.slice(0, 8),
  }, dispatchComplete ? 200 : 503);
});