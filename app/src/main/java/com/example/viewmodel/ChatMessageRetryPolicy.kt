package com.example.viewmodel

import com.blinkng.shared.BlinkGroupRoute
import java.util.UUID

/**
 * Manual text retries are safe only for locally-created messages whose UUID
 * is reused as the server idempotency key. Group routes have their own
 * temp_group_ prefix but use the same sender-owned UUID contract.
 */
internal object ChatMessageRetryPolicy {
    fun isSafeTextRetry(partnerUsername: String, localMessageId: String): Boolean {
        val route = partnerUsername.trim().removePrefix("@")
        if (route.isBlank()) return false

        val hasGroupPrefix = route.startsWith("group_")
        val isGroup = BlinkGroupRoute.conversationId(route) != null
        if (hasGroupPrefix && !isGroup) return false

        val requiredPrefix = if (isGroup) "temp_group_" else "temp_"
        if (!localMessageId.startsWith(requiredPrefix)) return false

        val clientId = localMessageId.removePrefix(requiredPrefix)
        return runCatching { UUID.fromString(clientId).toString().equals(clientId, ignoreCase = true) }
            .getOrDefault(false)
    }
}
