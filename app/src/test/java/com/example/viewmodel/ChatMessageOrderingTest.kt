package com.example.viewmodel

import com.example.data.models.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatMessageOrderingTest {
    @Test fun serverTimeWinsOverDeviceDisplayTime() {
        val oldServer = ChatMessage(id = "old", timestamp = "23:59", rawTimestamp = "2026-12-08T10:00:00Z")
        val newServer = ChatMessage(id = "new", timestamp = "00:01", rawTimestamp = "2026-12-08T10:01:00Z")
        assertEquals(listOf("old", "new"), listOf(newServer, oldServer).sortedWith(chatMessageComparator).map { it.id })
    }

    @Test fun sameServerTimeUsesStableMessageIdTieBreak() {
        val b = ChatMessage(id = "b", rawTimestamp = "2026-12-08T10:00:00Z")
        val a = ChatMessage(id = "a", rawTimestamp = "2026-12-08T10:00:00Z")
        assertEquals(listOf("a", "b"), listOf(b, a).sortedWith(chatMessageComparator).map { it.id })
    }
    @Test fun invalidOrMissingServerTimeUsesStableMessageIdFallback() {
        val laterId = ChatMessage(id = "z", timestamp = "00:02", rawTimestamp = "not-a-timestamp")
        val earlierId = ChatMessage(id = "a", timestamp = "00:01", rawTimestamp = "")
        assertEquals(
            listOf("a", "z"),
            listOf(laterId, earlierId).sortedWith(chatMessageComparator).map { it.id }
        )
    }

}
