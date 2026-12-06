package com.example.data.repository

import com.blinkng.shared.broadcast.Broadcast
import com.blinkng.shared.broadcast.BlinkBroadcastRepositoryAdapter
import com.blinkng.shared.broadcast.BroadcastAudienceFilter
import com.blinkng.shared.broadcast.BroadcastAudienceKind
import com.blinkng.shared.broadcast.BroadcastChannel
import com.blinkng.shared.broadcast.BroadcastClaimState
import com.blinkng.shared.broadcast.BroadcastInboxItem
import com.blinkng.shared.broadcast.BroadcastNotificationPrefs
import com.blinkng.shared.broadcast.BroadcastRewardTier
import com.blinkng.shared.broadcast.BroadcastRules
import com.blinkng.shared.broadcast.BroadcastStatus
import com.blinkng.shared.broadcast.BroadcastType
import com.blinkng.shared.broadcast.CampaignGoalType
import com.blinkng.shared.broadcast.PromotionRewardType
import com.example.data.supabase.SupabaseConfig
import com.example.data.supabase.SupabaseService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit

/**
 * Real Supabase-backed implementation. The user-facing broadcast/notification
 * RPCs (get_active_broadcasts, get_broadcast_inbox, dismiss_broadcast,
 * get/update_broadcast_prefs, track_broadcast_impression/click,
 * register_broadcast_device_token) are live in production; this replaces the
 * explicit "not connected" placeholder for exactly those paths.
 *
 * Admin broadcast authoring/analytics and campaign/promo participation RPCs
 * are a separate, not-yet-wired surface and intentionally still fall through
 * to the adapter's "unavailable" default rather than being guessed at here.
 */
class SupabaseBroadcastRepository : BlinkBroadcastRepositoryAdapter() {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private suspend fun call(method: String, body: JSONObject = JSONObject()): String =
        withContext(Dispatchers.IO) {
            val session = SupabaseService()
            if (!session.restoreSession()) error("Sign in to use BLINK.")
            fun request(): Request {
                val token = SupabaseService.accessToken()?.takeIf { it.isNotBlank() }
                    ?: error("Your session has expired. Sign in again.")
                return Request.Builder()
                    .url(SupabaseConfig.url.trimEnd('/') + "/rest/v1/rpc/" + method)
                    .header("apikey", SupabaseConfig.anonKey)
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "application/json")
                    .post(body.toString().toRequestBody(jsonType)).build()
            }
            var response = http.newCall(request()).execute()
            if (response.code == 401) {
                response.close()
                if (!session.refreshSession()) error("Sign in again to continue.")
                response = http.newCall(request()).execute()
            }
            response.use {
                val raw = it.body?.string().orEmpty()
                if (!it.isSuccessful) {
                    val msg = runCatching { JSONObject(raw).optString("message") }
                        .getOrNull().orEmpty().ifBlank { "Request failed (" + it.code + ")." }
                    error(msg.replace('_', ' '))
                }
                raw
            }
        }

    override suspend fun getActiveBroadcasts(): List<Broadcast> {
        val raw = call("get_active_broadcasts", JSONObject().put("p_surface", "in_app"))
        val rows = JSONArray(raw.ifBlank { "[]" })
        return (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            val b = row.optJSONObject("broadcast") ?: return@mapNotNull null
            parseBroadcast(
                b,
                campaignRule = row.optJSONObject("campaign_rule"),
                promoRule = row.optJSONObject("promo_rule"),
                dismissed = row.optBoolean("dismissed", false),
                read = row.optBoolean("read", false),
                claimState = row.optJSONObject("claim_state"),
            )
        }
    }

    override fun observeBroadcasts(): Flow<List<Broadcast>> = flow {
        emit(getActiveBroadcasts())
    }

    override suspend fun dismiss(id: String) {
        call("dismiss_broadcast", JSONObject().put("p_broadcast_id", id))
    }

    override suspend fun trackImpression(id: String) {
        call("track_broadcast_impression", JSONObject().put("p_broadcast_id", id).put("p_surface", "feed"))
    }

    override suspend fun trackClick(id: String) {
        call("track_broadcast_click", JSONObject().put("p_broadcast_id", id).put("p_surface", "feed"))
    }

    override suspend fun registerDeviceToken(token: String) {
        call(
            "register_broadcast_device_token",
            JSONObject().put("p_token", token).put("p_platform", "android"),
        )
    }

    override suspend fun getInbox(): List<BroadcastInboxItem> {
        val raw = call(
            "get_broadcast_inbox",
            JSONObject().put("p_tab", "all").put("p_cursor", JSONObject.NULL).put("p_limit", 20),
        )
        val rows = JSONArray(raw.ifBlank { "[]" })
        return (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            val read = row.optBoolean("is_read", false)
            val broadcast = parseBroadcast(row, read = read)
            val receivedAt = parseInstant(row.optString("created_at")) ?: Instant.now()
            BroadcastInboxItem(broadcast = broadcast, receivedAt = receivedAt, read = read)
        }
    }

    override suspend fun getPrefs(): BroadcastNotificationPrefs {
        val raw = call("get_broadcast_prefs")
        val obj = raw.trim().takeIf { it.isNotBlank() && it != "null" }?.let { JSONObject(it) }
            ?: return BroadcastNotificationPrefs()
        return BroadcastNotificationPrefs(
            pushEnabled = obj.optBoolean("push_enabled", true),
            announcements = obj.optBoolean("announcements", true),
            campaigns = obj.optBoolean("campaigns", true),
            offers = obj.optBoolean("offers", true),
            emailEnabled = obj.optBoolean("email", false),
            quietHoursEnabled = !obj.isNull("quiet_start") && !obj.isNull("quiet_end"),
            quietHoursStart = obj.optString("quiet_start", "22:00:00").take(5),
            quietHoursEnd = obj.optString("quiet_end", "08:00:00").take(5),
        )
    }

    override suspend fun updatePrefs(prefs: BroadcastNotificationPrefs) {
        val patch = JSONObject()
            .put("push_enabled", prefs.pushEnabled)
            .put("announcements", prefs.announcements)
            .put("campaigns", prefs.campaigns)
            .put("offers", prefs.offers)
            .put("email", prefs.emailEnabled)
        if (prefs.quietHoursEnabled) {
            patch.put("quiet_start", prefs.quietHoursStart).put("quiet_end", prefs.quietHoursEnd)
        }
        call("update_broadcast_prefs", JSONObject().put("p_patch", patch))
    }

    private fun parseBroadcast(
        b: JSONObject,
        campaignRule: JSONObject? = null,
        promoRule: JSONObject? = null,
        dismissed: Boolean = false,
        read: Boolean = false,
        claimState: JSONObject? = null,
    ): Broadcast {
        val type = when (b.optString("type").uppercase()) {
            "CAMPAIGN" -> BroadcastType.CAMPAIGN
            "PROMO" -> BroadcastType.PROMO
            else -> BroadcastType.ANNOUNCEMENT
        }
        val status = when (b.optString("status").lowercase()) {
            "draft" -> BroadcastStatus.DRAFT
            "scheduled" -> BroadcastStatus.SCHEDULED
            "ended", "paused" -> BroadcastStatus.ENDED
            else -> BroadcastStatus.LIVE
        }
        val now = Instant.now()
        val startsAt = parseInstant(b.optString("starts_at")) ?: now
        val endsAt = parseInstant(b.optString("ends_at")) ?: now.plusSeconds(86_400)

        val rules = when {
            campaignRule != null -> BroadcastRules(
                goalType = when (campaignRule.optString("goal_type").uppercase()) {
                    "PURCHASES" -> CampaignGoalType.PURCHASES
                    "ORDERS" -> CampaignGoalType.ORDERS
                    "VOTES" -> CampaignGoalType.VOTES
                    else -> CampaignGoalType.INVITES
                },
                target = campaignRule.optInt("target", 0).takeIf { it > 0 },
                rewardTiers = campaignRule.optJSONArray("tiers")?.let { tiers ->
                    (0 until tiers.length()).mapNotNull { i ->
                        val tier = tiers.optJSONObject(i) ?: return@mapNotNull null
                        BroadcastRewardTier(
                            threshold = tier.optInt("threshold", 0),
                            reward = tier.optString("reward"),
                        )
                    }
                } ?: emptyList(),
            )
            promoRule != null -> BroadcastRules(
                rewardType = when (promoRule.optString("reward_type").uppercase()) {
                    "FREE_SPIN" -> PromotionRewardType.FREE_SPIN
                    "FEE_DISCOUNT" -> PromotionRewardType.FEE_DISCOUNT
                    "BOOST" -> PromotionRewardType.BOOST
                    else -> PromotionRewardType.COINS
                },
                rewardAmount = promoRule.optDouble("reward_amount", 0.0).toInt().takeIf { it > 0 },
                perUserLimit = promoRule.optInt("per_user_limit", 0).takeIf { it > 0 },
                totalBudget = promoRule.optDouble("total_budget_cap", 0.0).toInt().takeIf { it > 0 },
                minimumPurchase = promoRule.optDouble("min_purchase", 0.0).toInt().takeIf { it > 0 },
                placement = promoRule.optJSONArray("placement")?.let { arr ->
                    (0 until arr.length()).mapNotNull { arr.optString(it, "").takeIf(String::isNotBlank) }.toSet()
                } ?: emptySet(),
            )
            else -> BroadcastRules()
        }

        val claims = claimState?.optInt("claims", 0) ?: 0
        val claimStatus = when (claimState?.optString("last_status")?.lowercase()) {
            "claimed" -> BroadcastClaimState.CLAIMED
            "limit_reached" -> BroadcastClaimState.LIMIT_REACHED
            "sold_out" -> BroadcastClaimState.SOLD_OUT
            "expired" -> BroadcastClaimState.EXPIRED
            else -> if (claims > 0) BroadcastClaimState.CLAIMED else BroadcastClaimState.AVAILABLE
        }

        val channels = b.optJSONObject("channels")?.let { ch ->
            buildSet {
                if (ch.optBoolean("in_app", true)) add(BroadcastChannel.IN_APP)
                if (ch.optBoolean("push", false)) add(BroadcastChannel.PUSH)
                if (ch.optBoolean("email", false)) add(BroadcastChannel.EMAIL)
                if (ch.optBoolean("website", false)) add(BroadcastChannel.WEBSITE)
            }
        }?.takeIf { it.isNotEmpty() } ?: setOf(BroadcastChannel.IN_APP)

        return Broadcast(
            id = b.optString("id"),
            type = type,
            title = b.optString("title"),
            body = b.optString("body"),
            imageUrl = b.optString("image_url").takeIf { it.isNotBlank() },
            ctaLabel = b.optString("cta_label", ""),
            deepLink = b.optString("deep_link", ""),
            priority = b.optInt("priority", 0),
            startsAt = startsAt,
            endsAt = endsAt,
            dismissible = if (b.has("dismissible")) b.optBoolean("dismissible", true) else true,
            isBlocking = b.optBoolean("is_blocking", false),
            rewardText = promoRule?.optString("reward_text", "") ?: "",
            claimState = claimStatus,
            status = status,
            audience = BroadcastAudienceFilter(kind = BroadcastAudienceKind.EVERYONE),
            channels = channels,
            rules = rules,
            isRead = read,
            isDismissed = dismissed,
            isPreview = false,
            placement = rules.placement,
        )
    }

    private fun parseInstant(raw: String?): Instant? {
        val value = raw?.trim().orEmpty()
        if (value.isBlank() || value.equals("null", ignoreCase = true)) return null
        return runCatching { Instant.parse(value) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(value).toInstant() }.getOrNull()
    }
}
