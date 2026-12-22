package com.blinkng.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BlinkLazyItemKeyPolicyTest {
    @Test
    fun blankAndDuplicateIdsAlwaysProduceUniqueKeys() {
        val keys = BlinkLazyItemKeyPolicy.uniqueKeys(
            "chat-message",
            listOf("", "", "message-1", "message-1", "  ", "message-2")
        )
        assertEquals(6, keys.size)
        assertEquals(6, keys.toSet().size)
    }

    @Test
    fun uniqueIdsKeepStableNamespacedKeysAcrossRefreshes() {
        val first = BlinkLazyItemKeyPolicy.uniqueKeys(
            "inbox",
            listOf("  conversation-a  ", "conversation-b")
        )
        val refreshed = BlinkLazyItemKeyPolicy.uniqueKeys(
            "inbox",
            listOf("conversation-a", "conversation-b")
        )
        assertEquals(first, refreshed)
        assertTrue(first.all { it.startsWith("inbox:id:") })
    }

    @Test
    fun duplicateKeysCannotCollideWithARealIdThatLooksLikeASuffix() {
        val keys = BlinkLazyItemKeyPolicy.uniqueKeys(
            "chat",
            listOf("same", "same", "duplicate:1:4:same")
        )
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun blankNamespaceFallsBackToAnItemNamespace() {
        val keys = BlinkLazyItemKeyPolicy.uniqueKeys("  ", listOf("", "a"))
        assertEquals(2, keys.toSet().size)
        assertTrue(keys.all { it.startsWith("item:") })
    }
}
