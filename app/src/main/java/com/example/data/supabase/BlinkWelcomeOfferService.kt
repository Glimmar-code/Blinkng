package com.example.data.supabase

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Server-timed new-user 3x coin offer. [reason] is null when [eligible]; otherwise e.g. PHONE_REQUIRED, WINDOW_ENDED, CAP_REACHED. */
data class WelcomeOffer(
    val eligible: Boolean,
    val reason: String?,
    val endsAtMs: Long,
    val multiplier: Int,
    val capNgn: Int,
    val remainingCapNgn: Int
)

/**
 * RPC client for the new-user 3x offer (migration blink_welcome_offer_v1, applied live).
 * The coins themselves are computed by the server inside create_blink_paystack_order; this class only
 * registers the device key and reads the offer status for the countdown screen.
 */
class BlinkWelcomeOfferService {
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS).build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private suspend fun call(method: String, body: JSONObject = JSONObject()): String =
        withContext(Dispatchers.IO) {
            val auth = SupabaseService()
            if (!auth.restoreSession()) throw SpinException("AUTH_REQUIRED", "Sign in first.")
            fun request(): Request {
                val token = SupabaseService.accessToken()?.takeIf { it.isNotBlank() }
                    ?: throw SpinException("AUTH_REQUIRED", "Your session has expired.")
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
                    throw SpinException(code, "Offer unavailable (" + it.code + ").")
                }
                raw
            }
        }

    /** Registers this phone for the offer. Returns false when another account already owns the device key. */
    suspend fun registerDevice(deviceKey: String): Result<Boolean> = try {
        Result.success(
            JSONObject(call("register_blink_welcome_device", JSONObject().put("p_device_key", deviceKey)))
                .optBoolean("registered")
        )
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }

    suspend fun offer(): Result<WelcomeOffer> = try {
        val o = JSONObject(call("get_blink_welcome_offer"))
        val endsMs = runCatching { java.time.OffsetDateTime.parse(o.optString("ends_at")).toInstant().toEpochMilli() }.getOrDefault(0L)
        Result.success(
            WelcomeOffer(
                eligible = o.optBoolean("eligible"),
                reason = if (o.isNull("reason")) null else o.optString("reason"),
                endsAtMs = endsMs,
                multiplier = o.optInt("multiplier", 3),
                capNgn = o.optInt("cap_ngn", 5000),
                remainingCapNgn = o.optInt("remaining_cap_ngn", 0)
            )
        )
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }
}
