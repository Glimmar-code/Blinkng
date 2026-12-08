package com.example.data.supabase

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** One prize on a wheel. [chance] and [luckyChance] are percentages (0-100) decided and published by the server. */
data class SpinPrize(
    val id: String,
    val label: String,
    val kind: String,
    val value: Int,
    val chance: Double,
    val luckyChance: Double?
)

data class SpinWheel(val tier: String, val cost: Int, val prizes: List<SpinPrize>)

data class SpinState(
    val lagosDate: String,
    val luckyActive: Boolean,
    val luckyEndsAt: String,
    val freeAvailable: Boolean,
    val nextFreeAt: String,
    val streakDays: Int,
    val tickets: Map<String, Int>,
    val pity: Map<String, Int>,
    val wheels: List<SpinWheel>
)

data class SpinResult(
    val label: String,
    val kind: String,
    val value: Int,
    val coins: Int,
    val balance: Long,
    val luckyHour: Boolean,
    val pityApplied: Boolean,
    val source: String,
    val streakReward: Boolean
)

class SpinException(val code: String, message: String) : Exception(message)

/**
 * Authenticated RPC client for the BLINK spin wheel. Every result is decided on the server
 * (public.spin_blink_wheel); this class only displays what the server returns.
 * Requires migration 20261206120000_blink_spin_wheel_v1.sql (Testlab only until verified).
 */
class BlinkSpinService {
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS).build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private suspend fun call(method: String, body: JSONObject = JSONObject()): String =
        withContext(Dispatchers.IO) {
            val auth = SupabaseService()
            if (!auth.restoreSession()) throw SpinException("AUTH_REQUIRED", "Sign in to use Spin.")
            fun request(): Request {
                val token = SupabaseService.accessToken()?.takeIf { it.isNotBlank() }
                    ?: throw SpinException("AUTH_REQUIRED", "Your session has expired. Sign in again.")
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
                if (!auth.refreshSession()) throw SpinException("AUTH_REQUIRED", "Sign in again to continue.")
                response = http.newCall(request()).execute()
            }
            response.use {
                val raw = it.body?.string().orEmpty()
                if (!it.isSuccessful) {
                    val code = runCatching { JSONObject(raw).optString("message") }.getOrNull().orEmpty()
                    throw SpinException(code, friendly(code, it.code))
                }
                raw
            }
        }

    suspend fun state(): Result<SpinState> = spinResult { parseState(JSONObject(call("get_blink_spin_wheels"))) }

    suspend fun spin(tier: String, useTicket: Boolean): Result<SpinResult> = spinResult {
        parseResult(
            JSONObject(
                call("spin_blink_wheel", JSONObject().put("p_tier", tier).put("p_use_ticket", useTicket))
            )
        )
    }

    private fun friendly(code: String, http: Int): String = when {
        code.contains("FREE_SPIN_USED") -> "You already used today's free spin. Come back tomorrow."
        code.contains("INSUFFICIENT_COINS") -> "You do not have enough coins for this spin."
        code.contains("NO_TICKET") -> "You have no spin tickets for this wheel."
        code.contains("LUCKY_HOUR_LIMIT") -> "Lucky hour limit reached (5 paid spins per hour). Try again later."
        code.contains("AUTH_REQUIRED") -> "Sign in to use Spin."
        code.contains("INVALID_TIER") -> "This wheel is not available."
        code.contains("NO_PRIZES_CONFIGURED") -> "This wheel is not ready yet. Please try again later."
        else -> "Spin is not available right now (" + http + "). Please try again."
    }

    private fun parseState(o: JSONObject): SpinState {
        val lucky = o.optJSONObject("lucky_hour")
        val tickets = mutableMapOf<String, Int>()
        o.optJSONObject("tickets")?.let { t -> t.keys().forEach { k -> tickets[k] = t.optInt(k) } }
        val pity = mutableMapOf<String, Int>()
        o.optJSONObject("pity")?.let { t -> t.keys().forEach { k -> pity[k] = t.optInt(k) } }
        val wheels = mutableListOf<SpinWheel>()
        val arr = o.optJSONArray("wheels")
        if (arr != null) for (i in 0 until arr.length()) {
            val w = arr.getJSONObject(i)
            val prizes = mutableListOf<SpinPrize>()
            val pa = w.optJSONArray("prizes")
            if (pa != null) for (j in 0 until pa.length()) {
                val p = pa.getJSONObject(j)
                prizes += SpinPrize(
                    id = p.optString("id"),
                    label = p.optString("label"),
                    kind = p.optString("kind"),
                    value = p.optInt("value"),
                    chance = p.optDouble("chance"),
                    luckyChance = if (p.isNull("lucky_chance")) null else p.optDouble("lucky_chance")
                )
            }
            wheels += SpinWheel(w.optString("tier"), w.optInt("cost"), prizes)
        }
        return SpinState(
            lagosDate = o.optString("lagos_date"),
            luckyActive = lucky?.optBoolean("active") ?: false,
            luckyEndsAt = lucky?.optString("ends_at").orEmpty(),
            freeAvailable = o.optBoolean("free_available"),
            nextFreeAt = o.optString("next_free_at"),
            streakDays = o.optInt("streak_days"),
            tickets = tickets,
            pity = pity,
            wheels = wheels
        )
    }

    private fun parseResult(o: JSONObject): SpinResult {
        val p = o.getJSONObject("prize")
        return SpinResult(
            label = p.optString("label"),
            kind = p.optString("kind"),
            value = p.optInt("value"),
            coins = if (p.isNull("coins")) 0 else p.optInt("coins"),
            balance = o.optLong("balance"),
            luckyHour = o.optBoolean("lucky_hour"),
            pityApplied = o.optBoolean("pity_applied"),
            source = o.optString("source"),
            streakReward = o.optBoolean("streak_reward")
        )
    }
}

private suspend inline fun <T> spinResult(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Result.failure(failure)
}
