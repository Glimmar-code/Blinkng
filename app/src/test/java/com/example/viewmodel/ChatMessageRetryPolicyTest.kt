package com.example.viewmodel

import com.blinkng.shared.BlinkGroupRoute
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ChatMessageRetryPolicyTest {
    private val groupId = "6ca80b2f-09ba-4f1b-a783-9b708be11e2c"
    private val clientId = UUID.fromString("dc648f1b-9a8e-4b47-a3c2-3d583a1b7fe1").toString()

    @Test
    fun allowsSafeRetryForGroupTextWithOriginalClientId() {
        assertTrue(
            ChatMessageRetryPolicy.isSafeTextRetry(
                BlinkGroupRoute.key(groupId),
                "temp_group_$clientId"
            )
        )
    }

    @Test
    fun allowsSafeRetryForDirectTextWithOriginalClientId() {
        assertTrue(ChatMessageRetryPolicy.isSafeTextRetry("alice", "temp_$clientId"))
    }

    @Test
    fun rejectsGroupMessageUsingDirectMessageIdPrefix() {
        assertFalse(
            ChatMessageRetryPolicy.isSafeTextRetry(
                BlinkGroupRoute.key(groupId),
                "temp_$clientId"
            )
        )
    }

    @Test
    fun rejectsDirectMessageUsingGroupIdPrefix() {
        assertFalse(
            ChatMessageRetryPolicy.isSafeTextRetry("alice", "temp_group_$clientId")
        )
    }

    @Test
    fun rejectsServerIdsAndMalformedLocalIds() {
        assertFalse(ChatMessageRetryPolicy.isSafeTextRetry("alice", clientId))
        assertFalse(ChatMessageRetryPolicy.isSafeTextRetry("alice", "temp_not-a-uuid"))
        assertFalse(
            ChatMessageRetryPolicy.isSafeTextRetry(
                BlinkGroupRoute.key(groupId),
                "temp_group_not-a-uuid"
            )
        )
    }

    @Test
    fun rejectsMalformedSyntheticGroupRoutes() {
        assertFalse(
            ChatMessageRetryPolicy.isSafeTextRetry(
                "group_not-a-uuid",
                "temp_$clientId"
            )
        )
    }

    @Test
    fun rejectsBlankRecipientRoute() {
        assertFalse(ChatMessageRetryPolicy.isSafeTextRetry(" ", "temp_$clientId"))
    }
}
