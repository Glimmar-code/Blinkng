package com.blinkng.shared

/**
 * Builds deterministic, collision-free keys for Compose lazy layouts.
 *
 * Real unique IDs keep the same key across refreshes. Missing IDs and repeated
 * IDs receive position-qualified keys so malformed or optimistic records cannot
 * crash a LazyColumn/LazyRow with duplicate keys.
 */
object BlinkLazyItemKeyPolicy {
    fun uniqueKeys(namespace: String, ids: List<String>): List<String> {
        val prefix = namespace.trim().ifBlank { "item" }
        val seen = HashSet<String>(ids.size)
        return ids.mapIndexed { index, rawId ->
            val id = rawId.trim()
            when {
                id.isBlank() -> "$prefix:blank:$index"
                seen.add(id) -> "$prefix:id:${id.length}:$id"
                else -> "$prefix:duplicate:$index:${id.length}:$id"
            }
        }
    }
}
