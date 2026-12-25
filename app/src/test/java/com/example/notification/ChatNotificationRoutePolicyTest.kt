package com.example.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatNotificationRoutePolicyTest {
    private val groupId = "d72d5e0a-a65a-4a8f-a3a2-a246b89232de"

    @Test
    fun groupNotificationUsesConversationIdNotSenderUsername() {
        assertEquals(
            ChatNotificationRoute.Group(groupId),
            ChatNotificationRoutePolicy.resolve(
                conversationId = groupId,
                isGroupConversation = true,
                senderUsername = "alice"
            )
        )
    }

    @Test
    fun directNotificationUsesSenderUsername() {
        assertEquals(
            ChatNotificationRoute.Direct("alice"),
            ChatNotificationRoutePolicy.resolve(
                conversationId = "a-different-uuid",
                isGroupConversation = false,
                senderUsername = "@alice"
            )
        )
    }

    @Test
    fun invalidGroupConversationIdIsRejected() {
        assertNull(
            ChatNotificationRoutePolicy.resolve(
                conversationId = "not-a-uuid",
                isGroupConversation = true,
                senderUsername = "alice"
            )
        )
    }

    @Test
    fun blankDirectSenderIsRejected() {
        assertNull(
            ChatNotificationRoutePolicy.resolve(
                conversationId = "",
                isGroupConversation = false,
                senderUsername = "  "
            )
        )
    }
}
