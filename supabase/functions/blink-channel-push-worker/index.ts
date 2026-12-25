import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "npm:@supabase/supabase-js@2.57.4";

const reply = (body: unknown, status = 200) => new Response(
  JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json", "Cache-Control": "no-store" },
  }
);

/**
 * Server-to-server only. A random secret lives ONLY inside PostgreSQL
 * and is passed by the private pg_cron function over HTTPS (pg_net).
 * No Android/Windows/website user ever receives this token.
 *
 * The database RPC rejects unknown tokens and is service-role only.
 * The existing activity dispatcher revalidates every channel recipient,
 * honours notification preferences, and deduplicates FCM deliveries.
 */
Deno.serve(async (request: Request) => {
  if (request.method !== "POST") return reply({ error: "POST required" }, 405);
  const token = request.headers.get("x-blink-channel-worker") ?? "";
  if (!/^[0-9a-f]{64}$/.test(token)) return reply({ error: "Unauthorized" }, 401);

  const url = Deno.env.get("SUPABASE_URL") ?? "";
  const serviceRole = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!url || !serviceRole) return reply({ error: "Service unavailable" }, 503);
  const admin = createClient(url, serviceRole, {
    auth: { autoRefreshToken: false, persistSession: false },
  });
  const { data: authorized, error: verifyError } = await admin.rpc(
    "blink_verify_channel_worker", { p_token: token },
  );
  if (verifyError || authorized !== true) {
    return reply({ error: "Unauthorized" }, 401);
  }

  // Drain durable message Rank Point rewards outside the message-send
  // transaction. This prevents concurrent profile-point writes from delaying
  // the sender's message acknowledgement.
  const { data: rankRewardsProcessed, error: rankRewardsError } = await admin.rpc(
    "process_message_rank_reward_outbox", { p_limit: 25 },
  );
  if (rankRewardsError) {
    console.error("message_rank_reward_outbox_failed", rankRewardsError.message);
  }

  const [channelBacklog, activityBacklog, messageBacklog] = await Promise.all([
    admin.rpc("blink_claim_channel_push_notifications", { p_limit: 40 }),
    admin.rpc("blink_claim_failed_activity_push_notifications", { p_limit: 40 }),
    admin.rpc("blink_list_due_message_push_retries", { p_limit: 25 }),
  ]);
  if (channelBacklog.error || activityBacklog.error || messageBacklog.error ||
      !Array.isArray(channelBacklog.data) || !Array.isArray(activityBacklog.data) ||
      !Array.isArray(messageBacklog.data)) {
    return reply({
      error: "Unable to query notification delivery backlog",
      rank_rewards_processed: Number(rankRewardsProcessed ?? 0),
    }, 503);
  }
  const pending = [...channelBacklog.data, ...activityBacklog.data];
  const stats = {
    checked: 0,
    delivered: 0,
    settled: 0,
    failed: rankRewardsError ? 1 : 0,
  };
  // Keep short worker invocations, bounded load and existing idempotency.
  for (const item of pending as Array<{ notification_id: string }>) {
    stats.checked++;
    const id = String(item?.notification_id ?? "");
    if (!/^[a-f0-9-]{36}$/i.test(id)) {
      stats.failed++;
      continue;
    }
    try {
      const response = await fetch(`${url}/functions/v1/send-activity-notification`, {
        method: "POST",
        headers: {
          apikey: serviceRole,
          Authorization: `Bearer ${serviceRole}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({ notification_id: id }),
        signal: AbortSignal.timeout(15000),
      });
      const output = await response.json() as Record<string, unknown>;
      const skip = String(output.skipped ?? "");
      const delivered = Number(output.delivered ?? 0) > 0;
      const fullySettled = output.ok === true && Number(output.failed ?? 0) === 0;
      const terminal = [
        "channel_access_or_preferences_revoked",
        "recipient_preferences",
        "self_or_missing_recipient",
        "already_sent",
        "recipient_has_no_push_token",
      ].includes(skip);
      if (terminal) {
        const { error: stateError } = await admin.from("notification_push_dispatches")
          .upsert({
            notification_id: id,
            status: "sent",
            attempts: 1,
            last_error: null,
            updated_at: new Date().toISOString(),
          }, { onConflict: "notification_id" });
        if (stateError) stats.failed++;
        else stats.settled++;
      } else if (fullySettled && delivered) {
        stats.delivered++;
      } else if (fullySettled) {
        stats.settled++;
      } else {
        stats.failed++;
      }
    } catch {
      stats.failed++;
    }
  }
  // Failed direct/group message push deliveries use the original message row
  // and the same internal edge dispatcher. Its sender is read from the database;
  // this worker never supplies an actor ID. The message and per-device ledgers
  // provide CAS/idempotency if two minute ticks overlap.
  const messageStats = { checked: 0, retried: 0, settled: 0, failed: 0 };
  for (const item of messageBacklog.data as Array<{ message_id: string }>) {
    messageStats.checked++;
    const messageId = String(item?.message_id ?? "");
    if (!/^[a-f0-9-]{36}$/i.test(messageId)) {
      messageStats.failed++;
      continue;
    }
    try {
      const response = await fetch(`${url}/functions/v1/send-push-notification`, {
        method: "POST",
        headers: {
          apikey: serviceRole,
          Authorization: `Bearer ${serviceRole}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({ message_id: messageId }),
        signal: AbortSignal.timeout(20_000),
      });
      const output = await response.json() as Record<string, unknown>;
      const skipped = String(output.skipped ?? "");
      if (output.ok === true && Number(output.failed ?? 0) === 0) {
        if (Number(output.delivered ?? 0) > 0) messageStats.retried++;
        else messageStats.settled++;
      } else if ([
        "already_sent",
        "already_sending",
        "concurrent_dispatch",
        "no_active_recipients",
        "attempt_limit",
      ].includes(skipped)) {
        // Another invocation owns the CAS, the message has already settled,
        // there is no active audience, or the bounded retry budget is exhausted.
        messageStats.settled++;
      } else {
        messageStats.failed++;
      }
    } catch {
      // The dispatch ledger remains "sending"; the scheduler reclaims it after
      // the three-minute lease expires. Never invent a sent acknowledgement.
      messageStats.failed++;
    }
  }

  // The same minute worker drains Contest launch email outbox rows through
  // the existing Brevo worker. Service-role auth is server-only; clients never hold it.
  let email: Record<string, unknown> = { skipped: "not_attempted" };
  try {
    const response = await fetch(`${url}/functions/v1/send-essential-email`, {
      method: "POST",
      headers: {
        apikey: serviceRole,
        Authorization: `Bearer ${serviceRole}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ kind_filter: "contest_launch" }),
      signal: AbortSignal.timeout(20000),
    });
    email = await response.json() as Record<string, unknown>;
    if (!response.ok) stats.failed++;
  } catch {
    stats.failed++;
    email = { error: "email_worker_unavailable" };
  }
  // A retry is eligible only when the existing dispatch ledger allows it.
  const totalFailures = stats.failed + messageStats.failed;
  return reply({
    ...stats,
    message_push: messageStats,
    rank_rewards_processed: Number(rankRewardsProcessed ?? 0),
    email,
  }, totalFailures && !stats.delivered && !stats.settled && !messageStats.retried && !messageStats.settled ? 503 : 200);
});
