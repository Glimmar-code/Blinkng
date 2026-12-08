package com.example.viewmodel

import com.example.data.models.ChatMessage
import java.time.Instant
import java.time.OffsetDateTime

/** Orders messages by the server-created timestamp, never by a device display clock. */
internal fun chatMessageInstant(raw: String): Instant? = runCatching { Instant.parse(raw) }.getOrNull()
    ?: runCatching { OffsetDateTime.parse(raw).toInstant() }.getOrNull()

internal val chatMessageComparator: Comparator<ChatMessage> = Comparator { a, b ->
    val at = chatMessageInstant(a.rawTimestamp)
    val bt = chatMessageInstant(b.rawTimestamp)
    when {
        at != null && bt != null -> at.compareTo(bt).takeIf { it != 0 } ?: a.id.compareTo(b.id)
        at != null -> -1
        bt != null -> 1
        else -> a.id.compareTo(b.id)
    }
}
