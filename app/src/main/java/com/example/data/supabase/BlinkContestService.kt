package com.example.data.supabase

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Authenticated RPC client; contest rules and vote counts live on the server. */
class BlinkContestService {
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS).build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private suspend fun call(method: String, body: JSONObject = JSONObject()): String =
        withContext(Dispatchers.IO) {
            val auth = SupabaseService()
            if (!auth.restoreSession()) error("Sign in to use BLINK Contest.")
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
                if (!auth.refreshSession()) error("Sign in again to continue.")
                response = http.newCall(request()).execute()
            }
            response.use {
                val raw = it.body?.string().orEmpty()
                if (!it.isSuccessful) {
                    val msg = contestResult { JSONObject(raw).optString("message") }
                        .getOrNull().orEmpty().ifBlank { "Contest request failed (" + it.code + ")." }
                    if (msg.contains("blink_contest_entry_media_required"))
                        error("A photo or video is required to apply for a contest.")
                    if (msg.contains("PRIVATE_CONTEST_MEDIA_REQUIRED"))
                        error("Choose and upload your own photo or video before applying.")
                    error(msg.replace('_', ' '))
                }
                raw
            }
        }
    private suspend fun payoutAction(action: String, payload: JSONObject = JSONObject()): JSONObject =
        withContext(Dispatchers.IO) {
            val auth = SupabaseService()
            if (!auth.restoreSession()) error("Sign in to use BLINK Payouts.")
            fun request(): Request {
                val token = SupabaseService.accessToken()?.takeIf { it.isNotBlank() }
                    ?: error("Your session has expired. Sign in again.")
                val body = JSONObject(payload.toString()).put("action", action)
                return Request.Builder()
                    .url(SupabaseConfig.url.trimEnd('/') + "/functions/v1/blink-contest-payouts")
                    .header("apikey", SupabaseConfig.anonKey)
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "application/json")
                    .post(body.toString().toRequestBody(jsonType)).build()
            }
            var response = http.newCall(request()).execute()
            if (response.code == 401) {
                response.close()
                if (!auth.refreshSession()) error("Sign in again to continue.")
                response = http.newCall(request()).execute()
            }
            response.use {
                val raw = it.body?.string().orEmpty()
                val parsed = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
                if (!it.isSuccessful) {
                    val reason = parsed.optString("error").ifBlank {
                        "BLINK Payouts request failed (" + it.code + ")."
                    }
                    error(reason.replace('_', ' ').lowercase().replaceFirstChar { ch -> ch.uppercase() })
                }
                parsed
            }
        }

    suspend fun payoutBanks(): Result<JSONArray> = contestResult {
        payoutAction("banks").optJSONArray("banks") ?: JSONArray()
    }

    suspend fun resolvePrizeAccount(
        prizeId: String, bankCode: String, bankName: String, accountNumber: String
    ): Result<JSONObject> = contestResult {
        payoutAction("resolve_account", JSONObject()
            .put("prizeId", prizeId)
            .put("bankCode", bankCode)
            .put("bankName", bankName)
            .put("accountNumber", accountNumber))
    }

    suspend fun submitPrizeClaim(
        prizeId: String, bankCode: String, bankName: String,
        accountNumber: String, confirmedAccountName: String
    ): Result<JSONObject> = contestResult {
        payoutAction("submit_claim", JSONObject()
            .put("prizeId", prizeId)
            .put("bankCode", bankCode)
            .put("bankName", bankName)
            .put("accountNumber", accountNumber)
            .put("confirmedAccountName", confirmedAccountName))
    }

    suspend fun myPrizeClaims(): Result<JSONArray> = contestResult {
        JSONArray(call("get_my_blink_contest_prize_claims", JSONObject().put("p_limit", 100)))
    }

    suspend fun myPayoutMessages(): Result<JSONArray> = contestResult {
        JSONArray(call("get_my_blink_contest_payout_messages", JSONObject().put("p_limit", 100)))
    }

    suspend fun markPayoutMessageRead(messageId: String): Result<Boolean> = contestResult {
        call("mark_blink_contest_payout_message_read", JSONObject().put("p_message_id", messageId))
            .trim().trim('"').equals("true", ignoreCase = true)
    }

    suspend fun adminPayouts(status: String? = null): Result<JSONArray> = contestResult {
        JSONArray(call("admin_list_blink_contest_payouts", JSONObject()
            .put("p_status", status ?: JSONObject.NULL).put("p_limit", 200)))
    }

    suspend fun adminApprovePayout(prizeId: String, reason: String): Result<JSONObject> = contestResult {
        payoutAction("approve", JSONObject().put("prizeId", prizeId).put("reason", reason.trim()))
    }

    suspend fun adminExecutePayout(prizeId: String): Result<JSONObject> = contestResult {
        payoutAction("execute", JSONObject().put("prizeId", prizeId))
    }

    suspend fun adminReconcilePayout(prizeId: String): Result<JSONObject> = contestResult {
        payoutAction("reconcile", JSONObject().put("prizeId", prizeId))
    }

    /** Reveal pending entry media only after the Edge Function verifies the admin JWT. */
    suspend fun adminMediaPreview(mediaUrl: String): Result<String> = contestResult {
        if (!mediaUrl.contains("/functions/v1/blink-contest-private-media/")) {
            mediaUrl
        } else withContext(Dispatchers.IO) {
            val session = SupabaseService()
            if (!session.restoreSession()) error("Sign in to view private contest media.")
            val token = SupabaseService.accessToken()?.takeIf { it.isNotBlank() }
                ?: error("Sign in to view private contest media.")
            val url = mediaUrl + if ('?' in mediaUrl) "&format=json" else "?format=json"
            http.newCall(Request.Builder().url(url)
                .header("apikey", SupabaseConfig.anonKey)
                .header("Authorization", "Bearer " + token).get().build()).execute().use { response ->
                if (!response.isSuccessful) error("Private contest media is not available to this account.")
                JSONObject(response.body?.string().orEmpty()).getString("url")
            }
        }
    }

    suspend fun contests(): Result<JSONArray> = contestResult { JSONArray(call("list_blink_contests")) }
    suspend fun topicDirectory(): Result<JSONArray> = contestResult {
        JSONArray(call("list_blink_contest_topics"))
    }
    suspend fun topicDetail(topicId: String): Result<JSONObject> = contestResult {
        JSONObject(call("get_blink_contest_topic", JSONObject().put("p_topic_id", topicId)))
    }
    suspend fun participantProfile(userId: String): Result<JSONObject> = contestResult {
        JSONObject(call("get_blink_contest_participant_profile", JSONObject().put("p_user_id", userId)))
    }
    suspend fun followTopic(topicId: String): Result<JSONObject> = contestResult {
        JSONObject(call("follow_blink_contest_topic", JSONObject().put("p_topic_id", topicId)))
    }
    suspend fun unfollowTopic(topicId: String): Result<JSONObject> = contestResult {
        JSONObject(call("unfollow_blink_contest_topic", JSONObject().put("p_topic_id", topicId)))
    }
    suspend fun adminSaveTopic(data: JSONObject, id: String? = null): Result<JSONObject> = contestResult {
        JSONObject(call("admin_save_blink_contest_topic", JSONObject()
            .put("p_id", id ?: JSONObject.NULL).put("p_data", data)))
    }
    suspend fun adminSetTopicActive(topicId: String, active: Boolean): Result<JSONObject> = contestResult {
        JSONObject(call("admin_set_blink_contest_topic_active", JSONObject()
            .put("p_topic_id", topicId).put("p_active", active)))
    }
    suspend fun detail(id: String): Result<JSONObject> = contestResult {
        JSONObject(call("get_blink_contest", JSONObject().put("p_contest_id", id)))
    }
    /** Bounded server-side search over approved contestants, including ranks below #20. */
    suspend fun searchCandidates(
        contestId: String, query: String, offset: Int, limit: Int = 20
    ): Result<JSONObject> = contestResult {
        JSONObject(call("search_blink_contest_candidates", JSONObject()
            .put("p_contest_id", contestId)
            .put("p_query", query.trim().take(60))
            .put("p_limit", limit.coerceIn(1, 30))
            .put("p_offset", offset.coerceIn(0, 10000))))
    }

    suspend fun candidate(contestId: String, entryId: String): Result<JSONObject> = contestResult {
        JSONObject(call("get_blink_contest_candidate", JSONObject()
            .put("p_contest_id", contestId).put("p_entry_id", entryId)))
    }
    suspend fun myAppeal(entryId: String): Result<JSONObject?> = contestResult {
        val value = call("my_blink_contest_entry_appeal",
            JSONObject().put("p_entry_id", entryId))
        if (value.trim() == "null") null else JSONObject(value)
    }
    suspend fun submitAppeal(entryId: String, reason: String): Result<JSONObject> = contestResult {
        JSONObject(call("submit_blink_contest_entry_appeal", JSONObject()
            .put("p_entry_id", entryId).put("p_statement", reason.trim())))
    }
    suspend fun adminOrphanMedia(): Result<JSONObject> = contestResult {
        JSONObject(call("admin_list_blink_contest_orphan_media", JSONObject()
            .put("p_min_age_hours", 72).put("p_limit", 50)))
    }

    suspend fun adminAppeals(contestId: String): Result<JSONArray> = contestResult {
        JSONArray(call("admin_list_blink_contest_entry_appeals", JSONObject()
            .put("p_contest_id", contestId).put("p_limit", 100)))
    }
    suspend fun adminDecideAppeal(appealId: String, action: String, reason: String): Result<JSONObject> =
        contestResult {
            JSONObject(call("admin_decide_blink_contest_entry_appeal", JSONObject()
                .put("p_appeal_id", appealId).put("p_action", action)
                .put("p_reason", reason.trim())))
        }

    suspend fun apply(id: String, statement: String, mediaUrl: String): Result<JSONObject> = contestResult {
        JSONObject(call("apply_blink_contest", JSONObject().put("p_contest_id", id)
            .put("p_statement", statement.trim())
            .put("p_media_url", mediaUrl.trim().takeIf { it.isNotEmpty() } ?: JSONObject.NULL)))
    }
    suspend fun vote(id: String, entryId: String): Result<JSONObject> = contestResult {
        JSONObject(call("vote_blink_contest", JSONObject().put("p_contest_id", id)
            .put("p_entry_id", entryId)))
    }
    suspend fun adminContests(): Result<JSONArray> = contestResult {
        JSONArray(call("admin_list_blink_contests"))
    }
    suspend fun adminEntries(id: String): Result<JSONArray> = contestResult {
        JSONArray(call("admin_list_blink_contest_entries", JSONObject().put("p_contest_id", id)))
    }
    suspend fun adminEntryHistory(entryId: String): Result<JSONObject> = contestResult {
        JSONObject(call("admin_get_blink_contest_entry_review_history", JSONObject()
            .put("p_entry_id", entryId).put("p_limit", 30)))
    }
    suspend fun adminSave(data: JSONObject, id: String? = null): Result<JSONObject> = contestResult {
        JSONObject(call("admin_save_blink_contest", JSONObject()
            .put("p_id", id ?: JSONObject.NULL).put("p_data", data)))
    }
    suspend fun adminTransition(id: String, action: String): Result<JSONObject> = contestResult {
        JSONObject(call("admin_transition_blink_contest", JSONObject()
            .put("p_contest_id", id).put("p_action", action)))
    }
    suspend fun recordShare(contestId: String, entryId: String, channel: String): Result<JSONObject> = contestResult {
        JSONObject(call("record_blink_contest_share", JSONObject()
            .put("p_contest_id", contestId).put("p_entry_id", entryId)
            .put("p_channel", channel)))
    }
    suspend fun adminInsights(contestId: String): Result<JSONObject> = contestResult {
        JSONObject(call("admin_blink_contest_insights", JSONObject().put("p_contest_id", contestId)))
    }
    suspend fun adminVoteReview(id: String, action: String, reason: String): Result<JSONObject> = contestResult {
        JSONObject(call("admin_review_blink_contest_vote", JSONObject().put("p_vote_id", id)
            .put("p_action", action).put("p_reason", reason)))
    }
    suspend fun adminFinalize(contestId: String): Result<JSONObject> = contestResult {
        JSONObject(call("admin_finalize_blink_contest", JSONObject().put("p_contest_id", contestId)))
    }
    /** Audited winner correction; the server rejects paid prizes and validates every entry. */
    suspend fun adminOverrideWinners(
        contestId: String, winners: JSONArray, reason: String
    ): Result<JSONObject> = contestResult {
        val auditReason = reason.trim()
        require(auditReason.length in 10..500) { "Enter an audit reason between 10 and 500 characters." }
        require(winners.length() in 1..3) { "Select between one and three replacement winners." }
        JSONObject(call("admin_override_blink_contest_winners", JSONObject()
            .put("p_contest_id", contestId)
            .put("p_winners", winners)
            .put("p_reason", auditReason)))
    }
    suspend fun adminPrize(id: String, status: String, receipt: String, note: String): Result<JSONObject> = contestResult {
        JSONObject(call("admin_record_blink_contest_prize", JSONObject().put("p_prize_id", id)
            .put("p_status", status)
            .put("p_reference", if (receipt.isBlank()) JSONObject.NULL else receipt.trim())
            .put("p_note", note.trim())))
    }
    suspend fun adminReview(entryId: String, action: String, reason: String): Result<JSONObject> = contestResult {
        JSONObject(call("admin_review_blink_contest_entry", JSONObject()
            .put("p_entry_id", entryId).put("p_action", action)
            .put("p_reason", reason.trim().take(300))))
    }
}

private suspend inline fun <T> contestResult(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Result.failure(failure)
}
