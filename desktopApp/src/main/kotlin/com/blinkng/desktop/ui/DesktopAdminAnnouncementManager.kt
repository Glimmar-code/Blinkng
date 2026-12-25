package com.blinkng.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.blinkng.desktop.data.DesktopRpcActions
import com.blinkng.shared.notification.BlinkAdminAnnouncementDraft
import com.blinkng.shared.notification.BlinkAnnouncementAudience
import com.blinkng.shared.notification.BlinkAnnouncementDelivery
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Windows desktop companion to Android's authenticated Announcement Manager. */
@Composable
fun DesktopAdminAnnouncementManager(
    actions: DesktopRpcActions,
    onDismiss: () -> Unit,
    onSent: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var delivery by remember { mutableStateOf(BlinkAnnouncementDelivery.BOTH) }
    var audience by remember { mutableStateOf(BlinkAnnouncementAudience.EVERYONE) }
    var scheduled by remember { mutableStateOf(false) }
    var university by remember { mutableStateOf("") }
    var selectedUser by remember { mutableStateOf<JSONObject?>(null) }
    var selectingUser by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var matches by remember { mutableStateOf(JSONArray()) }
    var searching by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var confirmEveryone by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var analyticsRows by remember { mutableStateOf(JSONArray()) }
    var analyticsLoading by remember { mutableStateOf(true) }
    var analyticsError by remember { mutableStateOf<String?>(null) }

    fun reloadAnalytics() {
        scope.launch {
            analyticsLoading = true
            runCatching { actions.adminAnnouncementDeliveryAnalytics() }
                .onSuccess { analyticsRows = it; analyticsError = null }
                .onFailure { analyticsError = it.message ?: "Couldn't load delivery analytics." }
            analyticsLoading = false
        }
    }

    LaunchedEffect(Unit) { reloadAnalytics() }

    val draft = BlinkAdminAnnouncementDraft(
        title = title,
        body = message,
        delivery = delivery,
        audience = audience,
        userId = selectedUser?.optString("id"),
        university = university,
        sendLater = scheduled,
    )

    Dialog(onCloseRequest = { if (!sending) onDismiss() }, title = "BLINK — Announcement Manager") {
        Surface {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 720.dp)
                    .verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Admin Announcement Manager", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("Server-authorized official messages. Preview before publishing.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(title, { title = it.take(120) }, modifier = Modifier.fillMaxWidth(), label = { Text("Title") }, singleLine = true)
                OutlinedTextField(message, { message = it.take(1_600) }, modifier = Modifier.fillMaxWidth(), label = { Text("Message") }, minLines = 4)
                Text("Delivery", fontWeight = FontWeight.SemiBold)
                BlinkAnnouncementDelivery.entries.forEach { mode ->
                    FilterChip(selected = delivery == mode, onClick = { delivery = mode }, enabled = mode == BlinkAnnouncementDelivery.BOTH, label = { Text(mode.label) })
                }
                Text("Audience", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BlinkAnnouncementAudience.entries.forEach { group ->
                        FilterChip(selected = audience == group, onClick = { audience = group }, label = { Text(group.label) })
                    }
                }
                if (audience == BlinkAnnouncementAudience.USER) {
                    Text(
                        "Selected user: " + (selectedUser?.optString("username")?.let { "@$it" } ?: "None"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedButton(onClick = { query = ""; selectingUser = true }) { Text("Search BLINK users") }
                }
                if (audience == BlinkAnnouncementAudience.UNIVERSITY) {
                    OutlinedTextField(
                        university, { university = it.take(120) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("University name") }, singleLine = true,
                    )
                }
                FilterChip(
                    selected = scheduled, onClick = { scheduled = !scheduled },
                    label = { Text("Schedule later (requires server activation)") },
                )
                draft.unavailableReason()?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                draft.validate()?.let {
                    Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { confirmEveryone = ""; confirm = true },
                        enabled = draft.canPublishWithExistingBackend() && !sending,
                    ) { Text("Preview & confirm") }
                    OutlinedButton(onClick = onDismiss, enabled = !sending) { Text("Close") }
                }
                Text(
                    "Official announcements are delivered in-app and to eligible phone devices. Recipient preferences and quiet hours are respected.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Recent delivery analytics", fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = ::reloadAnalytics, enabled = !analyticsLoading) {
                            Text(if (analyticsLoading) "Refreshing…" else "Refresh analytics")
                        }
                    }
                    when {
                        analyticsLoading && analyticsRows.length() == 0 -> Text(
                            "Loading announcement delivery records…",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        analyticsError != null && analyticsRows.length() == 0 -> Text(
                            "Delivery analytics unavailable: $analyticsError. Apply the analytics migration and retry.",
                            color = MaterialTheme.colorScheme.error,
                        )
                        analyticsRows.length() == 0 -> Text(
                            "No announcement history is available yet.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        else -> {
                            for (index in 0 until analyticsRows.length()) {
                                val row = analyticsRows.optJSONObject(index) ?: continue
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(row.optString("message_preview"), fontWeight = FontWeight.Medium)
                                    Text(row.optString("created_at", "Date unavailable"), style = MaterialTheme.typography.labelSmall)
                                    Text(
                                        "Recipients recorded: ${row.optLong("recipient_count")} • Linked notifications: ${row.optLong("linked_notification_count")}",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    if (row.optBoolean("notification_tracking_available", false)) {
                                        Text(
                                            "Read: ${row.optLong("read_count")} • Unread: ${row.optLong("unread_count")}",
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                        Text(
                                            "Push processing — complete: ${row.optLong("push_complete_count")} • retry needed: ${row.optLong("push_failed_count")} • pending: ${row.optLong("push_pending_count")} • untracked: ${row.optLong("push_untracked_count")}",
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    } else {
                                        Text(
                                            "Legacy record: recipient total is preserved, but per-notification read and push tracking is not linked.",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Text(
                        "“Push complete” means the server dispatcher finished processing. It is not a confirmed handset receipt. Recipient identities, device tokens and raw provider errors are not shown here.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }

    if (selectingUser) {
        fun search() {
            scope.launch {
                searching = true
                runCatching { actions.adminSearchAnnouncementUsers(query) }
                    .onSuccess { matches = it; error = null }
                    .onFailure { error = it.message ?: "Could not search users." }
                searching = false
            }
        }
        LaunchedEffect(selectingUser) { search() }
        AlertDialog(
            onDismissRequest = { selectingUser = false },
            title = { Text("Select recipient") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(query, { query = it }, label = { Text("Name or @username") }, singleLine = true)
                    OutlinedButton(onClick = ::search, enabled = !searching) {
                        Text(if (searching) "Searching…" else "Find people")
                    }
                    LazyColumn(modifier = Modifier.fillMaxWidth().height(240.dp)) {
                        items((0 until matches.length()).toList()) { index ->
                            val user = matches.optJSONObject(index) ?: return@items
                            TextButton(
                                onClick = { selectedUser = user; selectingUser = false },
                            ) { Text("@${user.optString("username")} • ${user.optString("full_name")}") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selectingUser = false }) { Text("Cancel") } },
        )
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { if (!sending) confirm = false },
            title = { Text("Confirm official announcement") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, fontWeight = FontWeight.Bold)
                    Text(message)
                    Text("Channel: ${delivery.label}")
                    Text("Audience: ${audience.label}")
                    if (audience == BlinkAnnouncementAudience.EVERYONE) {
                        OutlinedTextField(
                            confirmEveryone, { confirmEveryone = it },
                            label = { Text("Type SEND to confirm all users") }, singleLine = true,
                        )
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(
                    enabled = draft.canPublishWithExistingBackend() && !sending &&
                        (audience != BlinkAnnouncementAudience.EVERYONE || confirmEveryone == "SEND"),
                    onClick = {
                        sending = true
                        error = null
                        scope.launch {
                            runCatching {
                                actions.adminSendAnnouncement(
                                    message = draft.formattedMessage(),
                                    userId = if (audience == BlinkAnnouncementAudience.USER) selectedUser?.optString("id") else null,
                                    university = if (audience == BlinkAnnouncementAudience.UNIVERSITY) university.trim() else null,
                                )
                            }.onSuccess { delivered ->
                                sending = false
                                confirm = false
                                reloadAnalytics()
                                onSent("Official announcement delivered in-app and to eligible phones for $delivered users.")
                            }.onFailure {
                                sending = false
                                error = it.message ?: "Announcement could not be sent."
                            }
                        }
                    },
                ) { Text(if (sending) "Sending…" else "Send now") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }, enabled = !sending) { Text("Cancel") } },
        )
    }
}
