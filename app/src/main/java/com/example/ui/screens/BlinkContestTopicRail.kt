package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

/**
 * Compact topic browser for the Contest home screen.
 *
 * Replaces the old nested 340dp vertical list (one tall card per topic, each
 * repeating "0 contests, 0 participants, 0 following, 0 votes, Prizes ₦0").
 * Topics are one swipeable row of chips; the full topic history is one tap away
 * on the topic page, which keeps the competitions list in view.
 */
@Composable
internal fun BlinkContestTopicRail(
    topics: List<JSONObject>,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpenTopic: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val filtered = remember(topics, query) {
        val needle = query.trim()
        if (needle.isEmpty()) topics
        else topics.filter {
            it.optString("name").contains(needle, ignoreCase = true) ||
                it.optString("category").contains(needle, ignoreCase = true)
        }
    }
    Column(modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = query,
            onValueChange = { onQueryChange(it.take(60)) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            singleLine = true,
            placeholder = { Text("Search contest topics") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) }
        )
        if (filtered.isEmpty()) {
            if (topics.isNotEmpty()) {
                Text(
                    "No topics match your search.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp)
                )
            }
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val safeTopics = filtered.filter { it.optString("id").trim().isNotEmpty() }
                    .distinctBy { it.optString("id").trim() }
                items(safeTopics, key = { "topic-rail:${it.optString("id").trim()}" }) { topic ->
                    val contests = topic.optInt("contests_total")
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable { onOpenTopic(topic.optString("id")) }
                            .padding(horizontal = 14.dp, vertical = 9.dp)
                    ) {
                        Text(
                            topic.optString("name"),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        // Only show activity when there is some; a row of zeros is noise.
                        val caption = if (contests > 0) {
                            topic.optString("category") + " · " + contests +
                                if (contests == 1) " contest" else " contests"
                        } else topic.optString("category")
                        if (caption.isNotBlank()) {
                            Text(
                                caption,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
