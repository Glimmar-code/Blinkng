package com.example.notification

import java.util.UUID

/** Validates the destination carried by a message push before opening any chat. */
internal sealed interface ChatNotificationRoute {
    data class Direct(val partnerUsername: String) : ChatNotificationRoute
    data class Group(val conversationId: String) : ChatNotificationRoute
}

internal object ChatNotificationRoutePolicy {
    fun resolve(
        conversationId: String,
        isGroupConversation: Boolean,
        senderUsername: String
    ): ChatNotificationRoute? {
        if (isGroupConversation) {
            val canonicalId = runCatching {
                UUID.fromString(conversationId.trim()).toString()
            }.getOrNull() ?: return null
            return ChatNotificationRoute.Group(canonicalId)
        }

        val partner = senderUsername.trim().removePrefix("@")
        if (partner.isBlank() || partner.equals("null", ignoreCase = true)) return null
        return ChatNotificationRoute.Direct(partner)
    }
}
