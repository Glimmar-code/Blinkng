package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import com.example.data.supabase.BlinkContestMediaUpload
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Calendar
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.supabase.BlinkContestService
import com.blinkng.shared.BlinkContestDraftValidator
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.graphics.Brush
import coil.request.ImageRequest

/**
 * LazyColumn keys must be nonblank and unique across every item section in this screen.
 * API payloads can contain missing/blank IDs; include the section and row index as a
 * collision-safe fallback instead of passing the empty string to Compose.
 */
private fun contestLazyItemKey(section: String, index: Int, row: JSONObject): String {
    val id = row.optString("id").trim().ifBlank { "missing" }
    return "$section:$id:$index"
}

/**
 * Dashboard entry is capability-gated. Every mutation is independently checked
 * by private.require_blink_admin() in Supabase, never by a device-side role flag.
 */
@Composable
fun BlinkContestAdminScreen(onBack: () -> Unit) {
    val api = remember { BlinkContestService() }
    val mediaUpload = remember { BlinkContestMediaUpload() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var contests by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var entries by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var appeals by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var cleanupPreview by remember { mutableStateOf<JSONObject?>(null) }
    var cleanupAuditBusy by remember { mutableStateOf(false) }
    var appealReviewReason by remember { mutableStateOf("") }
    var appealReviewError by remember { mutableStateOf<String?>(null) }
    var insights by remember { mutableStateOf<JSONObject?>(null) }
    var voteReviewNote by remember { mutableStateOf("") }
    var paymentReference by remember { mutableStateOf("") }
    var paymentNote by remember { mutableStateOf("") }
    var payoutRows by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var payoutFinanceAccess by remember { mutableStateOf(false) }
    var payoutReason by remember { mutableStateOf("") }
    var selectedContest by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }
    val snackbarHostState = remember { SnackbarHostState() }
    var contestsLoading by remember { mutableStateOf(true) }
    var entriesLoading by remember { mutableStateOf(false) }
    var entriesError by remember { mutableStateOf<String?>(null) }
    var insightsError by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var pendingEntryDecision by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingEntryReason by remember { mutableStateOf("") }
    var pendingEntryError by remember { mutableStateOf<String?>(null) }
    var reviewHistoryEntry by remember { mutableStateOf<String?>(null) }
    var reviewHistoryName by remember { mutableStateOf("") }
    var reviewHistoryRows by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var reviewHistoryTotal by remember { mutableIntStateOf(0) }
    var reviewHistoryBusy by remember { mutableStateOf(false) }
    var reviewHistoryError by remember { mutableStateOf<String?>(null) }
    var previewEntryMedia by remember { mutableStateOf<String?>(null) }
    var pendingContestDecision by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingContestError by remember { mutableStateOf<String?>(null) }
    var winnerOverrideOpen by remember { mutableStateOf(false) }
    var winnerOverrideReason by remember { mutableStateOf("") }
    val winnerOverrideEntries = remember { mutableStateListOf<String>() }
    var winnerOverrideError by remember { mutableStateOf<String?>(null) }

    var topicRows by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var topicsLoading by remember { mutableStateOf(false) }
    var topicLoadError by remember { mutableStateOf<String?>(null) }
    var topicId by remember { mutableStateOf("") }
    var topicMenu by remember { mutableStateOf(false) }
    var competitionScope by remember { mutableStateOf("campus") }
    var season by remember { mutableStateOf("") }
    var newTopicName by remember { mutableStateOf("") }
    var newTopicCategory by remember { mutableStateOf("") }
    var newTopicDescription by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var rules by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("General") }
    var university by remember { mutableStateOf("") }
    var cover by remember { mutableStateOf("") }
    var coverChoice by remember { mutableStateOf<Uri?>(null) }
    val coverPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { coverChoice = it }
    var contestStart by remember { mutableStateOf("") }
    var contestEnd by remember { mutableStateOf("") }
    var resultsDate by remember { mutableStateOf("") }
    var prizeOne by remember { mutableStateOf("0") }
    var prizeTwo by remember { mutableStateOf("0") }
    var prizeThree by remember { mutableStateOf("0") }
    var autoApprove by remember { mutableStateOf(false) }
    var maxEntries by remember { mutableStateOf("") }
    var editingContestId by remember { mutableStateOf<String?>(null) }
    var applicantFilter by remember { mutableStateOf("All") }
    val listState = rememberLazyListState()
    val resetDraft: () -> Unit = {
        editingContestId = null
        title = ""; description = ""; rules = ""; category = "General"
        topicId = ""; competitionScope = "campus"; season = ""
        university = ""; cover = ""; coverChoice = null
        contestStart = ""; contestEnd = ""; resultsDate = ""
        prizeOne = "0"; prizeTwo = "0"; prizeThree = "0"
        maxEntries = ""; autoApprove = false
    }
    val draftError = BlinkContestDraftValidator.error(
        title, listOf(contestStart, contestEnd, resultsDate),
        listOf(prizeOne, prizeTwo, prizeThree), maxEntries, cover, coverChoice != null
    )

    LaunchedEffect(message) {
        if (message.isNotBlank()) snackbarHostState.showSnackbar(message)
    }
    LaunchedEffect(revision) {
        topicsLoading = true
        topicLoadError = null
        api.topicDirectory()
            .onSuccess { topicRows = it.contestObjects() }
            .onFailure { topicLoadError = it.message ?: "Contest topics could not be loaded." }
        topicsLoading = false
        contestsLoading = true
        api.adminContests().onSuccess { contests = it.contestObjects() }
            .onFailure { message = it.message ?: "Cannot load contests." }
        contestsLoading = false
    }
    LaunchedEffect(selectedContest) {
        // Entries/metrics from a previously selected contest must not appear in
        // the new contest's moderation queue, even during the first loading frame.
        entries = emptyList()
        appeals = emptyList()
        insights = null
        reviewHistoryEntry = null
        previewEntryMedia = null
        applicantFilter = "All"
        appealReviewReason = ""
        appealReviewError = null
        voteReviewNote = ""
        paymentReference = ""
        paymentNote = ""
    }
    LaunchedEffect(reviewHistoryEntry, revision) {
        reviewHistoryRows = emptyList()
        reviewHistoryTotal = 0
        reviewHistoryError = null
        val entryId = reviewHistoryEntry
        if (entryId != null) {
            reviewHistoryBusy = true
            api.adminEntryHistory(entryId)
                .onSuccess { record ->
                    reviewHistoryRows = record.optJSONArray("history")?.contestObjects().orEmpty()
                    reviewHistoryTotal = record.optInt("total")
                }
                .onFailure { reviewHistoryError = it.message ?: "Unable to load moderation history." }
            reviewHistoryBusy = false
        }
    }
    LaunchedEffect(selectedContest, revision) {
        val id = selectedContest
        if (id == null) {
            entries = emptyList()
            appeals = emptyList()
            insights = null
            entriesError = null
            insightsError = null
            payoutRows = emptyList()
            payoutFinanceAccess = false
        } else {
            // Never show another contest's finance queue while the new one loads.
            payoutRows = emptyList()
            payoutFinanceAccess = false
            // Keep successful data on refresh, but never display another contest's.
            entriesLoading = true
            entriesError = null
            insightsError = null
            api.adminAppeals(id)
                .onSuccess { appeals = it.contestObjects(); appealReviewError = null }
                .onFailure { appealReviewError = it.message ?: "Cannot load appeals." }
            api.adminEntries(id).onSuccess { entries = it.contestObjects() }
                .onFailure { entriesError = it.message ?: "Cannot load applications." }
            entriesLoading = false
            api.adminInsights(id).onSuccess { insights = it }
                .onFailure { insightsError = it.message ?: "Cannot load contest insights." }
            api.adminPayouts().onSuccess {
                payoutRows = it.contestObjects()
                payoutFinanceAccess = true
            }.onFailure {
                payoutRows = emptyList()
                payoutFinanceAccess = false
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.fillMaxWidth().contestEntrance().clip(RoundedCornerShape(20.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF0B1626), Color(0xFF123A68))))) {
                    Row(Modifier.padding(start = 18.dp, end = 8.dp, top = 14.dp, bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Contest manager", color = Color.White,
                                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text("Create, moderate and finalize contests",
                                color = Color(0xFFBDDFFF), fontSize = 12.sp)
                        }
                        TextButton(onClick = onBack) { Text("Close", color = Color.White) }
                    }
                }
                Text("Applications and voting are always free. Dates use ISO format with a time zone (e.g. 2026-11-01T09:00:00+01:00).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (message.isNotBlank()) BlinkContestBanner(
                    message,
                    isError = message.contains("fail", true) || message.contains("cannot", true) ||
                        message.contains("unable", true),
                    actionLabel = "Dismiss", modifier = Modifier.fillMaxWidth()
                ) { message = "" }
                BlinkContestSectionTitle(
                    if (editingContestId == null) "Create contest draft" else "Edit contest draft")
                if (editingContestId != null) {
                    TextButton(enabled = !busy, onClick = resetDraft) { Text("Cancel editing") }
                }
            }
        }
        item { OutlinedTextField(title, { title = it.take(100) }, label = { Text("Contest title") }, modifier = Modifier.fillMaxWidth()) }
        item { OutlinedTextField(description, { description = it.take(2000) }, label = { Text("Description") }, modifier = Modifier.fillMaxWidth(), minLines = 2) }
        item { OutlinedTextField(rules, { rules = it.take(4000) }, label = { Text("Competition rules") }, modifier = Modifier.fillMaxWidth(), minLines = 2) }
        item { OutlinedTextField(category, { category = it.take(60) }, label = { Text("Category") }, modifier = Modifier.fillMaxWidth()) }
        item {
            Text("Contest topic", style = MaterialTheme.typography.titleMedium)
            Box {
                OutlinedButton(onClick = { topicMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(topicRows.firstOrNull { it.optString("id") == topicId }?.optString("name")
                        ?: "Select a required contest topic")
                }
                DropdownMenu(expanded = topicMenu, onDismissRequest = { topicMenu = false }) {
                    topicRows.forEach { topic ->
                        DropdownMenuItem(text = { Text(topic.optString("name")) }, onClick = {
                            topicId = topic.optString("id")
                            category = topic.optString("category")
                            topicMenu = false
                        })
                    }
                }
            }
            Text("Choose a public topic before saving a contest. To create a new topic, add it to the library below; it will be selected automatically.",
                style = MaterialTheme.typography.bodySmall)
            if (topicsLoading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            topicLoadError?.let { error ->
                Text("Topics unavailable: $error",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                TextButton(enabled = !topicsLoading, onClick = { revision++ }) {
                    Text("Retry loading topics")
                }
            }
            if (!topicsLoading && topicLoadError == null && topicRows.isEmpty()) {
                Text("No contest topics are available yet. Add a topic to the library first.",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(newTopicName, { newTopicName = it.take(100) },
                label = { Text("Create custom topic name") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(newTopicCategory, { newTopicCategory = it.take(60) },
                label = { Text("Topic category") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(newTopicDescription, { newTopicDescription = it.take(500) },
                label = { Text("Topic description") }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(enabled = !busy && newTopicName.trim().length >= 3 &&
                newTopicCategory.trim().length >= 2, onClick = {
                busy = true
                scope.launch {
                    api.adminSaveTopic(JSONObject().put("name", newTopicName.trim())
                        .put("category", newTopicCategory.trim())
                        .put("description", newTopicDescription.trim()))
                        .onSuccess {
                            topicId = it.optString("id")
                            category = it.optString("category")
                            newTopicName = ""; newTopicCategory = ""; newTopicDescription = ""
                            revision++
                            message = "Contest topic added to the public directory."
                        }.onFailure { message = it.message ?: "Unable to add topic." }
                    busy = false
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("Add topic to library") }
        }
        item {
            Text("Competition coverage", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = competitionScope == "campus", onClick = { competitionScope = "campus" },
                    label = { Text("Campus") })
                FilterChip(selected = competitionScope == "nationwide", onClick = {
                    competitionScope = "nationwide"; university = ""
                }, label = { Text("Nationwide") })
            }
            if (competitionScope == "campus") {
                OutlinedTextField(university, { university = it.take(120) },
                    label = { Text("University (required for campus contests)") },
                    modifier = Modifier.fillMaxWidth())
            } else {
                Text("Open to eligible BLINK users across all universities.",
                    style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(season, { season = it.take(80) },
                label = { Text("Season (optional, e.g. BLINK Season 1)") },
                modifier = Modifier.fillMaxWidth())
        }
        item {
            if (topicId.isBlank() && !topicsLoading && topicLoadError == null) {
                Text("A contest topic is required. Select an existing topic or add your custom topic to the library above.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        item {
            Text("Contest cover", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = {
                coverPicker.launch(PickVisualMediaRequest(
                    ActivityResultContracts.PickVisualMedia.ImageOnly))
            }) { Text(if (coverChoice == null) "Choose cover image" else "Change cover image") }
            coverChoice?.let { uri ->
                AsyncImage(model = uri, contentDescription = "Selected contest cover",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(150.dp))
                TextButton(onClick = { coverChoice = null }) { Text("Remove") }
            }
            OutlinedTextField(cover, { cover = it },
                label = { Text("Or existing HTTPS banner URL") },
                modifier = Modifier.fillMaxWidth(), enabled = coverChoice == null)
        }
        item { BlinkContestDateTimeField("Contest start", contestStart, { contestStart = it }) }
        item { BlinkContestDateTimeField("Contest end", contestEnd, { contestEnd = it }) }
        item { BlinkContestDateTimeField("Results announcement", resultsDate, { resultsDate = it }) }
        item {
            OutlinedTextField(maxEntries, { maxEntries = it.take(6) },
                label = { Text("Maximum participants (optional)") },
                modifier = Modifier.fillMaxWidth(), singleLine = true)
            Text("Leave blank for unlimited entries; minimum 2, maximum 100,000.",
                style = MaterialTheme.typography.bodySmall)
        }
        item {
            Text("Prizes in naira", style = MaterialTheme.typography.titleMedium)
            // Three inline edit fields were too narrow on 320dp devices and
            // during font scaling, especially for five-figure prize amounts.
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = prizeOne, onValueChange = { prizeOne = it.take(10) },
                    label = { Text("First place (₦)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = prizeTwo, onValueChange = { prizeTwo = it.take(10) },
                    label = { Text("Second place (₦)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = prizeThree, onValueChange = { prizeThree = it.take(10) },
                    label = { Text("Third place (₦)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = autoApprove, onCheckedChange = { autoApprove = it })
                Text("Automatically approve valid applications")
            }
            if (autoApprove) {
                Text("Auto-approved applications become visible without human moderation. Enable only when submissions are reviewed through other safeguards.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("All applications and votes remain free.")
            }
            if (draftError != null) {
                Text(draftError, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
            Button(enabled = !busy && draftError == null && topicId.isNotBlank() &&
                !topicsLoading && topicLoadError == null,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(14.dp), onClick = {
                busy = true
                message = ""
                val data = JSONObject()
                    .put("title", title.trim())
                    .put("description", description.trim())
                    .put("rules", rules.trim())
                    .put("category", category.trim().ifBlank { "General" })
                    .put("topic_id", if (topicId.isBlank()) JSONObject.NULL else topicId)
                    .put("competition_scope", competitionScope)
                    .put("season", season.trim())
                    .put("university", university.trim())
                    .put("banner_url", cover.trim())
                    .put("start_at", contestStart.trim())
                    .put("end_at", contestEnd.trim())
                    .put("results_at", resultsDate.trim())
                    .put("prize_first", prizeOne.toIntOrNull() ?: -1)
                    .put("prize_second", prizeTwo.toIntOrNull() ?: -1)
                    .put("prize_third", prizeThree.toIntOrNull() ?: -1)
                    .put("max_entries", maxEntries.toIntOrNull() ?: JSONObject.NULL)
                    .put("auto_approve", autoApprove)
                scope.launch {
                    runCatching {
                        val resolvedCover = coverChoice?.let {
                            mediaUpload.upload(context, it).getOrThrow()
                        } ?: cover
                        data.put("banner_url", resolvedCover.trim())
                        api.adminSave(data, editingContestId).getOrThrow()
                    }.onSuccess {
                        message = if (editingContestId == null) "Contest draft created."
                            else "Contest draft updated."
                        resetDraft()
                        revision++
                    }.onFailure { message = it.message ?: "Unable to save draft." }
                    busy = false
                }
            }) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp,
                        color = LocalContentColor.current)
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (editingContestId == null) "Save contest draft" else "Save draft changes")
            }
        }
        item {
            HorizontalDivider()
            Text("Manage contests", style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(vertical = 10.dp))
            if (contestsLoading && contests.isEmpty()) CircularProgressIndicator()
            if (!contestsLoading && contests.isEmpty()) Text("No contests available. Create a draft above.")
            TextButton(enabled = !contestsLoading, onClick = { revision++ }) { Text("Refresh manager") }
        }
        itemsIndexed(contests, key = { index, row -> contestLazyItemKey("contest", index, row) }) { index, contest ->
            ElevatedCard(Modifier.fillMaxWidth().contestEntrance(index).animateContentSize(),
                shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(contest.optString("title"), fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f))
                        BlinkContestStatusChip(
                            contest.optString("status").replaceFirstChar { it.uppercase() },
                            contest.optString("status"),
                            live = contest.optString("status") in listOf("voting", "registration"))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = {
                            entries = emptyList()
                            appeals = emptyList()
                            insights = null
                            selectedContest = contest.optString("id")
                        }) { Text("Entries") }
                        if (contest.optString("status") == "draft") {
                            TextButton(enabled = !busy, onClick = {
                                editingContestId = contest.optString("id")
                                title = contest.optString("title")
                                description = contest.optString("description")
                                rules = contest.optString("rules")
                                category = contest.optString("category")
                                topicId = contest.optString("topic_id").takeUnless { it == "null" }.orEmpty()
                                competitionScope = contest.optString("competition_scope").ifBlank { "campus" }
                                season = contest.optString("season").takeUnless { it == "null" }.orEmpty()
                                university = contest.optString("university").takeUnless { it == "null" }.orEmpty()
                                cover = contest.optString("banner_url").takeUnless { it == "null" }.orEmpty()
                                coverChoice = null
                                contestStart = contest.optString("start_at")
                                    .takeIf { it.isNotBlank() && it != "null" }
                                    ?: contest.optString("voting_opens_at")
                                contestEnd = contest.optString("end_at")
                                    .takeIf { it.isNotBlank() && it != "null" }
                                    ?: contest.optString("voting_closes_at")
                                resultsDate = contest.optString("results_at")
                                prizeOne = contest.optInt("prize_first").toString()
                                prizeTwo = contest.optInt("prize_second").toString()
                                prizeThree = contest.optInt("prize_third").toString()
                                maxEntries = if (contest.isNull("max_entries")) ""
                                    else contest.optInt("max_entries").toString()
                                autoApprove = contest.optBoolean("auto_approve")
                                scope.launch { listState.animateScrollToItem(0) }
                            }) { Text("Edit") }
                        }
                        val action = when (contest.optString("status")) {
                            "draft" -> "publish"
                            "published" -> "pause"
                            "paused" -> "resume"
                            else -> ""
                        }
                        if (action.isNotBlank()) TextButton(enabled = !busy, onClick = {
                            busy = true
                            scope.launch {
                                api.adminTransition(contest.optString("id"), action)
                                    .onSuccess { message = "Contest updated."; revision++ }
                                    .onFailure { message = it.message ?: "Action failed." }
                                busy = false
                            }
                        }) { Text(action.replaceFirstChar { it.uppercase() }) }
                    }
                    // Separate critical actions from the regular actions so a narrow
                    // Android screen never has four buttons competing in one row.
                    if (contest.optString("status") in listOf("published", "paused")) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(enabled = !busy, onClick = {
                                pendingContestError = null
                                pendingContestDecision = contest.optString("id") to "finalize"
                            }) { Text("Finalize") }
                            TextButton(enabled = !busy, onClick = {
                                pendingContestError = null
                                pendingContestDecision = contest.optString("id") to "cancel"
                            }) { Text("Cancel") }
                        }
                    }
                }
            }
        }
        item {
            HorizontalDivider()
            Text("Private media maintenance", style = MaterialTheme.typography.titleLarge)
            Text("Safe audit only. Shows uploads at least 72 hours old that have no application reference. This screen does not delete files.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled = !cleanupAuditBusy, onClick = {
                cleanupAuditBusy = true
                scope.launch {
                    api.adminOrphanMedia()
                        .onSuccess { cleanupPreview = it }
                        .onFailure { message = it.message ?: "Cannot inspect private uploads." }
                    cleanupAuditBusy = false
                }
            }) { Text(if (cleanupAuditBusy) "Checking…" else "Inspect unreferenced media") }
            cleanupPreview?.let { report ->
                val candidates = report.optJSONArray("objects")?.contestObjects().orEmpty()
                Text(candidates.size.toString() + " candidate upload(s) in first 50 examined")
                candidates.forEach { candidate ->
                    Text(candidate.optString("path") + " · " +
                        candidate.optString("created_at").take(10),
                        style = MaterialTheme.typography.bodySmall)
                }
                Text("Deletion remains disabled until storage-safe cleanup is staged and verified.",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        if (selectedContest != null) item {
            HorizontalDivider()
            val activeContest = contests.firstOrNull { it.optString("id") == selectedContest }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Managing: " + (activeContest?.optString("title") ?: "Selected contest"),
                    modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold)
                TextButton(onClick = {
                    selectedContest = null
                    entries = emptyList()
                    appeals = emptyList()
                    insights = null
                }) { Text("Close entries") }
            }
            Text("Contestant appeals", style = MaterialTheme.typography.titleLarge)
            Text("A single appeal is allowed for a rejected or disqualified entry. Accepting reinstates the applicant through audited moderation; denying preserves the decision.",
                style = MaterialTheme.typography.bodySmall)
            appealReviewError?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { revision++ }) { Text("Retry appeals") }
            }
            if (appeals.isEmpty() && appealReviewError == null && !entriesLoading) {
                Text("No pending appeals.", style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(
                value = appealReviewReason,
                onValueChange = { appealReviewReason = it.take(300) },
                label = { Text("Reason for appeal decision (8–300 characters)") },
                minLines = 2, modifier = Modifier.fillMaxWidth()
            )
        }
        itemsIndexed(appeals, key = { index, row -> contestLazyItemKey("appeal", index, row) }) { index, appeal ->
            ElevatedCard(Modifier.fillMaxWidth().contestEntrance(index).animateContentSize(),
                shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("@" + appeal.optString("username") + " · Pending appeal",
                        fontWeight = FontWeight.SemiBold)
                    Text(appeal.optString("statement"))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("accept", "deny").forEach { action ->
                            TextButton(
                                enabled = !busy && appealReviewReason.trim().length in 8..300,
                                onClick = {
                                    busy = true
                                    scope.launch {
                                        api.adminDecideAppeal(appeal.optString("id"), action,
                                            appealReviewReason)
                                            .onSuccess {
                                                message = "Appeal " + it.optString("status") +
                                                    "; contestant notified."
                                                appealReviewReason = ""
                                                revision++
                                            }.onFailure {
                                                message = it.message ?: "Appeal review failed."
                                            }
                                        busy = false
                                    }
                                }
                            ) { Text(action.replaceFirstChar { it.uppercase() }) }
                        }
                    }
                }
            }
        }
        if (selectedContest != null) item {
            HorizontalDivider()
            Text("Contest applications", style = MaterialTheme.typography.titleLarge)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(listOf("All", "Pending", "Approved", "Rejected", "Disqualified")) { status ->
                    FilterChip(selected = applicantFilter == status,
                        onClick = { applicantFilter = status },
                        label = { Text(status) })
                }
            }
            val visibleCount = entries.count {
                applicantFilter == "All" || it.optString("status")
                    .equals(applicantFilter, ignoreCase = true)
            }
            Text("$visibleCount matching applications",
                style = MaterialTheme.typography.bodySmall)
            if (entriesLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
            entriesError?.let { failure ->
                Text(failure, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { revision++ }) { Text("Retry applications") }
            }
        }
        if (selectedContest != null) item {
            val stats = insights
            Text("Share and voting analytics",style=MaterialTheme.typography.titleLarge)
            insightsError?.let { failure ->
                Text(failure, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { revision++ }) { Text("Retry analytics") }
            }
            if (stats == null) {
                if (insightsError == null) Text("Loading contest metrics…")
            } else {
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BlinkContestStatTile("Recorded shares", stats.optInt("shares"), Modifier.weight(1f))
                    BlinkContestStatTile("Unique sharers", stats.optInt("unique_sharers"), Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BlinkContestStatTile("Counted votes", stats.optInt("counted_votes"),
                        Modifier.weight(1f), contestStatusColor("approved"))
                    BlinkContestStatTile("Under review", stats.optInt("review_votes"),
                        Modifier.weight(1f), contestStatusColor("pending"))
                    BlinkContestStatTile("Invalidated", stats.optInt("rejected_votes"),
                        Modifier.weight(1f), contestStatusColor("rejected"))
                }
                val total = stats.optInt("total_votes").coerceAtLeast(1)
                val validShare = contestAnimatedFloat(stats.optInt("counted_votes").toFloat() / total)
                LinearProgressIndicator(
                    progress = { validShare },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = Color(0xFF1685FF)
                )
                Text("Valid votes out of all received votes",
                    style = MaterialTheme.typography.bodySmall)
                val channels = stats.optJSONObject("share_by_channel")
                if (channels != null) {
                    val names = channels.keys().asSequence().toList().sorted()
                    names.forEach { name ->
                        Text(name.replaceFirstChar { it.uppercase() } + ": " +
                            channels.optInt(name) + " recorded shares",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text("Sharing records user-initiated actions only, not website views.",
                    style=MaterialTheme.typography.bodySmall)
            }
        }
        if (selectedContest != null) item {
            val queue = insights?.optJSONArray("review_queue")?.contestObjects().orEmpty()
            Text("Vote integrity review",style=MaterialTheme.typography.titleLarge)
            if (queue.isEmpty()) Text("No suspicious votes are pending.")
            OutlinedTextField(value=voteReviewNote, onValueChange={voteReviewNote=it.take(300)},
                label={Text("Review reason (at least 8 characters)")},
                modifier=Modifier.fillMaxWidth())
        }
        itemsIndexed(insights?.optJSONArray("review_queue")?.contestObjects().orEmpty(),
            key = { index, row -> contestLazyItemKey("vote", index, row) }) { index, vote ->
            ElevatedCard(Modifier.fillMaxWidth().contestEntrance(index).animateContentSize(),
                shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Vote: " + vote.optString("id").take(8) + " · " +
                        vote.optString("reason"),style=MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        listOf("approve","invalidate").forEach { action ->
                            TextButton(enabled=!busy && voteReviewNote.trim().length>=8,
                                onClick={
                                    busy=true
                                    scope.launch {
                                        api.adminVoteReview(vote.optString("id"),action,voteReviewNote)
                                            .onSuccess { message="Vote reviewed.";revision++ }
                                            .onFailure { message=it.message ?: "Vote review failed." }
                                        busy=false
                                    }
                                }) { Text(action.replaceFirstChar { it.uppercase() }) }
                        }
                    }
                }
            }
        }
        if (selectedContest != null) item {
            Text("BLINK Payouts · Finance queue", style = MaterialTheme.typography.titleLarge)
            if (!payoutFinanceAccess) {
                Text("This queue requires the separate contest_payouts Finance permission.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
            } else {
                val contestPrizes = insights?.optJSONArray("prizes")?.contestObjects().orEmpty()
                val claimPrizeIds = payoutRows.map { it.optString("prize_id") }.toSet()
                val contestClaims = payoutRows.filter { it.optString("contest_id") == selectedContest }
                val pendingClaims = contestPrizes.count {
                    it.optString("payment_status") !in listOf("paid","processing") &&
                        it.optString("id") !in claimPrizeIds
                }
                Text(
                    "Pending claims: $pendingClaims · Verified: ${contestClaims.count { it.optString("claim_status") in listOf("verified","approved") }} · " +
                        "Processing: ${contestClaims.count { it.optString("claim_status") in listOf("submitted","processing") }} · " +
                        "Failed: ${contestClaims.count { it.optString("claim_status") == "failed" }} · " +
                        "Paid: ${contestClaims.count { it.optString("claim_status") == "paid" }}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text("Verified beneficiary details are masked. Approve only after checking the winner and claim.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = payoutReason,
                    onValueChange = { payoutReason = it.take(300) },
                    label = { Text("Finance approval reason (8–300 characters)") },
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Automatic transfers are disabled by default until Paystack test-mode and finance acceptance checks pass.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        itemsIndexed(
            payoutRows.filter { it.optString("contest_id") == selectedContest },
            key = { index, row -> contestLazyItemKey("payout", index, row) }
        ) { index, payout ->
            ElevatedCard(Modifier.fillMaxWidth().contestEntrance(index), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Place #${payout.optInt("place")} · @${payout.optString("username")}",
                        fontWeight = FontWeight.Bold)
                    Text("Prize: ${contestNaira(payout.optLong("amount_ngn"))}")
                    Text(payout.optString("account_name") + " · " +
                        payout.optString("bank_name") + " · " + payout.optString("masked_account"))
                    Text("Claim: " + payout.optString("claim_status") +
                        " · Transfer: " + payout.optString("payment_status"),
                        style = MaterialTheme.typography.bodySmall,
                        color = contestStatusColor(payout.optString("claim_status")))
                    when (payout.optString("claim_status")) {
                        "verified", "failed" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !busy && payoutReason.trim().length >= 8,
                                onClick = {
                                    busy = true
                                    scope.launch {
                                        api.adminApprovePayout(payout.optString("prize_id"), payoutReason)
                                            .onSuccess { message = "Winner payout approved by Finance."; payoutReason = ""; revision++ }
                                            .onFailure { message = it.message ?: "Finance approval failed." }
                                        busy = false
                                    }
                                }
                            ) { Text("Approve payout") }
                        }
                        "approved" -> Button(
                            enabled = !busy,
                            onClick = {
                                busy = true
                                scope.launch {
                                    api.adminExecutePayout(payout.optString("prize_id"))
                                        .onSuccess { message = "Transfer submitted to Paystack for processing."; revision++ }
                                        .onFailure { message = it.message ?: "Transfer could not be submitted." }
                                    busy = false
                                }
                            }
                        ) { Text("Execute transfer") }
                        "submitted", "processing" -> OutlinedButton(
                            enabled = !busy,
                            onClick = {
                                busy = true
                                scope.launch {
                                    api.adminReconcilePayout(payout.optString("prize_id"))
                                        .onSuccess { message = "Paystack transfer status reconciled."; revision++ }
                                        .onFailure { message = it.message ?: "Transfer reconciliation failed." }
                                    busy = false
                                }
                            }
                        ) { Text("Reconcile transfer") }
                        "paid" -> Text("Provider-confirmed transfer completed.",
                            color = Color(0xFF2ECC71), fontWeight = FontWeight.SemiBold)
                        else -> Text("This payout requires Finance review.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (selectedContest != null) item {
            Text("Prize payment ledger",style=MaterialTheme.typography.titleLarge)
            val activeContestStatus = contests.firstOrNull { it.optString("id") == selectedContest }
                ?.optString("status").orEmpty()
            if (activeContestStatus == "completed") {
                val prizeRows = insights?.optJSONArray("prizes")?.contestObjects().orEmpty()
                val payoutLocked = prizeRows.any { it.optString("payment_status") in listOf("processing", "paid") } ||
                    payoutRows.any { it.optString("contest_id") == selectedContest }
                Text("Winner corrections are audited and allowed only before any prize payment starts.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedButton(enabled = !busy && !payoutLocked && entries.any { it.optString("status") == "approved" },
                    onClick = {
                        winnerOverrideEntries.clear()
                        winnerOverrideReason = ""
                        winnerOverrideError = null
                        winnerOverrideOpen = true
                    }, modifier = Modifier.fillMaxWidth()) { Text("Correct contest winners") }
                if (payoutLocked) Text("Winner correction is locked because a prize is processing or paid.",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Text("Manual external payment only. This control does not call Paystack; record a receipt only after an independently confirmed transfer.",
                style=MaterialTheme.typography.bodySmall)
            OutlinedTextField(value=paymentReference,onValueChange={paymentReference=it.take(150)},
                enabled=payoutFinanceAccess,
                label={Text("External payment receipt/reference")},
                modifier=Modifier.fillMaxWidth())
            OutlinedTextField(value=paymentNote,onValueChange={paymentNote=it.take(400)},
                enabled=payoutFinanceAccess,
                label={Text("Admin payment note (optional)")},
                modifier=Modifier.fillMaxWidth())
        }
        itemsIndexed(insights?.optJSONArray("prizes")?.contestObjects().orEmpty(),
            key = { index, row -> contestLazyItemKey("prize", index, row) }) { index, prize ->
            ElevatedCard(Modifier.fillMaxWidth().contestEntrance(index).animateContentSize(),
                shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text("#" + prize.optInt("place") + " @" + prize.optString("username") +
                        " · " + contestNaira(prize.optLong("amount_ngn")) + " · " +
                        prize.optString("payment_status"))
                    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                        listOf("processing","failed","paid").forEach { action ->
                            TextButton(
                                enabled=payoutFinanceAccess && !busy && prize.optString("payment_status") != "paid" &&
                                    (action != "paid" || paymentReference.trim().length>=6),
                                onClick={
                                    busy=true
                                    scope.launch {
                                        api.adminPrize(prize.optString("id"),action,paymentReference,paymentNote)
                                            .onSuccess { message="Prize status recorded, not transferred.";revision++ }
                                            .onFailure { message=it.message ?: "Unable to save prize status." }
                                        busy=false
                                    }
                                }) { Text(action.replaceFirstChar { it.uppercase() }) }
                        }
                    }
                }
            }
        }
        itemsIndexed(entries.filter {
            applicantFilter == "All" ||
                it.optString("status").equals(applicantFilter, ignoreCase = true)
        }, key = { index, row -> contestLazyItemKey("entry", index, row) }) { index, entry ->
            ElevatedCard(Modifier.fillMaxWidth().contestEntrance(index).animateContentSize(),
                shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("@" + entry.optString("username"), fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f))
                        BlinkContestStatusChip(
                            entry.optString("status").replaceFirstChar { it.uppercase() },
                            entry.optString("status"),
                            live = entry.optString("status") == "pending")
                    }
                    Text(entry.optString("statement"))
                    TextButton(enabled = !busy, onClick = {
                        reviewHistoryName = entry.optString("username")
                        reviewHistoryEntry = entry.optString("id")
                    }) { Text("Review history") }
                    val media = entry.optString("media_url")
                    if (media.startsWith("https://")) {
                        BlinkContestApplicantMediaCard(media) {
                            scope.launch {
                                api.adminMediaPreview(media)
                                    .onSuccess { previewEntryMedia = it }
                                    .onFailure { message = it.message ?: "Unable to preview private media." }
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        listOf("approve", "reject", "disqualify")
                            .filter { it != entry.optString("status") && !(it == "approve" && entry.optString("status") == "approved") }
                            .forEach { action ->
                            TextButton(enabled = !busy, onClick = {
                                if (action != "approve") {
                                    pendingEntryReason = ""
                                    pendingEntryError = null
                                    pendingEntryDecision = entry.optString("id") to action
                                } else {
                                    busy = true
                                    scope.launch {
                                        api.adminReview(entry.optString("id"), action,
                                            "Application meets contest eligibility rules")
                                            .onSuccess { message = "Entry approved."; revision++ }
                                            .onFailure { message = it.message ?: "Review failed." }
                                        busy = false
                                    }
                                }
                            }) {
                                Text(action.replaceFirstChar { it.uppercase() },
                                    color = if (action == "approve") Color(0xFF2ECC71)
                                        else MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }
    SnackbarHost(hostState = snackbarHostState, modifier = Modifier.align(Alignment.BottomCenter))
    }
    reviewHistoryEntry?.let { entryId ->
        BlinkContestReviewHistoryDialog(
            username = reviewHistoryName,
            history = reviewHistoryRows,
            total = reviewHistoryTotal,
            busy = reviewHistoryBusy,
            error = reviewHistoryError,
            onDismiss = { reviewHistoryEntry = null },
            onRetry = {
                scope.launch {
                    reviewHistoryBusy = true
                    api.adminEntryHistory(entryId)
                        .onSuccess { response ->
                            reviewHistoryRows = response.optJSONArray("history")
                                ?.contestObjects().orEmpty()
                            reviewHistoryTotal = response.optInt("total")
                            reviewHistoryError = null
                        }.onFailure {
                            reviewHistoryError = it.message ?: "Unable to refresh history."
                        }
                    reviewHistoryBusy = false
                }
            }
        )
    }
    previewEntryMedia?.let { media ->
        AlertDialog(
            onDismissRequest = { previewEntryMedia = null },
            title = { Text("Application media") },
            text = {
                when (contestMediaExtension(media)) {
                    "jpg", "jpeg", "png", "webp" -> AsyncImage(
                        model = media,
                        contentDescription = "Contest application photo",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().height(280.dp)
                    )
                    "mp4" -> BlinkContestVideoPreview(
                        media, Modifier.fillMaxWidth().height(280.dp)
                    )
                    else -> Text("This media format cannot be previewed.")
                }
            },
            confirmButton = {
                TextButton(onClick = { previewEntryMedia = null }) { Text("Close") }
            }
        )
    }
    pendingEntryDecision?.let { (entryId, action) ->
        AlertDialog(
            onDismissRequest = {
                if (!busy) { pendingEntryDecision = null; pendingEntryReason = "" }
            },
            title = { Text(if (action == "reject") "Reject application?" else "Disqualify contestant?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("State a specific reason. The contestant will receive it in a notification, and the decision will be audited.")
                    OutlinedTextField(
                        value = pendingEntryReason,
                        onValueChange = { pendingEntryReason = it.take(300) },
                        label = { Text("Reason (8–300 characters)") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    pendingEntryError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && pendingEntryReason.trim().length in 8..300, onClick = {
                    busy = true
                    scope.launch {
                        api.adminReview(entryId, action, pendingEntryReason)
                            .onSuccess {
                                message = "Application updated."
                                pendingEntryDecision = null
                                pendingEntryReason = ""
                                pendingEntryError = null
                                revision++
                            }
                            .onFailure {
                                pendingEntryError = it.message ?: "Review failed. Try again."
                                message = pendingEntryError.orEmpty()
                            }
                        busy = false
                    }
                }) { Text("Confirm " + action) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = {
                    pendingEntryDecision = null
                    pendingEntryReason = ""
                }) { Text("Go back") }
            }
        )
    }
    if (winnerOverrideOpen) {
        val eligible = entries.filter { it.optString("status") == "approved" }
        AlertDialog(
            onDismissRequest = { if (!busy) winnerOverrideOpen = false },
            title = { Text("Correct contest winners") },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Choose up to three approved contestants. Their selection order assigns first, second and third place. Supabase checks prize eligibility and payment locks again.")
                    eligible.forEach { candidate ->
                        val id = candidate.optString("id")
                        val selected = id in winnerOverrideEntries
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = selected, enabled = selected || winnerOverrideEntries.size < 3,
                                onCheckedChange = { checked ->
                                    if (checked && id !in winnerOverrideEntries && winnerOverrideEntries.size < 3) winnerOverrideEntries.add(id)
                                    else winnerOverrideEntries.remove(id)
                                })
                            Column(Modifier.weight(1f)) {
                                Text("@" + candidate.optString("username"), fontWeight = FontWeight.SemiBold)
                                Text(candidate.optString("statement"), style = MaterialTheme.typography.bodySmall, maxLines = 2)
                            }
                            if (selected) Text("#" + (winnerOverrideEntries.indexOf(id) + 1),
                                color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    OutlinedTextField(value = winnerOverrideReason,
                        onValueChange = { winnerOverrideReason = it.take(500) },
                        label = { Text("Audit reason (10–500 characters)") }, minLines = 2,
                        modifier = Modifier.fillMaxWidth())
                    winnerOverrideError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && winnerOverrideEntries.isNotEmpty() && winnerOverrideReason.trim().length in 10..500,
                    onClick = {
                        val winners = JSONArray()
                        winnerOverrideEntries.forEachIndexed { index, entryId ->
                            winners.put(JSONObject().put("place", index + 1).put("entry_id", entryId))
                        }
                        busy = true
                        winnerOverrideError = null
                        scope.launch {
                            api.adminOverrideWinners(selectedContest.orEmpty(), winners, winnerOverrideReason)
                                .onSuccess {
                                    message = "Winner correction saved to the audit trail."
                                    winnerOverrideOpen = false
                                    winnerOverrideEntries.clear()
                                    winnerOverrideReason = ""
                                    revision++
                                }.onFailure {
                                    winnerOverrideError = it.message ?: "Winner correction failed."
                                }
                            busy = false
                        }
                    }) { Text(if (busy) "Saving…" else "Save audited correction") }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { winnerOverrideOpen = false }) { Text("Cancel") }
            }
        )
    }
    pendingContestDecision?.let { (contestId, action) ->
        AlertDialog(
            onDismissRequest = { if (!busy) pendingContestDecision = null },
            title = { Text(if (action == "finalize") "Finalize contest results?" else "Cancel contest?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (action == "finalize")
                        "Check the voting deadline and pending vote reviews before publishing final winners."
                        else "Cancelling will end applications and voting for this contest.")
                    pendingContestError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        val result = if (action == "finalize") api.adminFinalize(contestId)
                        else api.adminTransition(contestId, "cancel")
                        result.onSuccess {
                            message = "Contest updated."
                            pendingContestError = null
                            pendingContestDecision = null
                            revision++
                        }.onFailure {
                            pendingContestError = it.message ?: "Contest action failed. Try again."
                            message = pendingContestError.orEmpty()
                        }
                        busy = false
                    }
                }) { Text(if (action == "finalize") "Finalize" else "Cancel contest") }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { pendingContestDecision = null }) { Text("Go back") }
            }
        )
    }
}

/** Reusable audited moderation timeline, captured by emulator screenshot tests. */
@Composable
internal fun BlinkContestReviewHistoryDialog(
    username: String,
    history: List<JSONObject>,
    total: Int,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onRetry: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Review history · @" + username) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (busy) CircularProgressIndicator()
                error?.let { fault ->
                    Text(fault, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onRetry) { Text("Retry") }
                }
                if (!busy && error == null) {
                    Text("$total recorded decision(s) · displaying the latest 30",
                        style = MaterialTheme.typography.bodySmall)
                    if (history.isEmpty()) Text("No moderation decisions recorded yet.")
                    history.forEach { audit ->
                        HorizontalDivider()
                        Text(
                            audit.optString("previous_status").replaceFirstChar { it.uppercase() } +
                                " → " + audit.optString("next_status").replaceFirstChar { it.uppercase() },
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(audit.optString("reason"))
                        Text("By @" + audit.optString("actor_username") +
                            " · " + audit.optString("created_at").replace('T',' ').take(19) + " UTC",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

/** Readable application-media preview, shared by live admin UI and emulator visual tests. */
@Composable
internal fun BlinkContestApplicantMediaCard(media: String, onPreview: () -> Unit) {
    val isVideo = contestMediaExtension(media) == "mp4"
    val isPrivate = media.contains("/functions/v1/blink-contest-private-media/")
    Surface(
        onClick = onPreview,
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(13.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (isVideo) {
                Surface(
                    color = Color(0xFF19293A), shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.size(76.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.PlayCircleOutline,
                            contentDescription = "Video application",
                            tint = Color(0xFFB1D6FF), modifier = Modifier.size(32.dp))
                    }
                }
            } else if (isPrivate) {
                Box(
                    modifier = Modifier.size(76.dp).clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF19293A)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Private", color = Color(0xFFB1D6FF),
                        style = MaterialTheme.typography.labelMedium)
                }
            } else {
                var imageLoaded by remember(media) { mutableStateOf(false) }
                var imageFailed by remember(media) { mutableStateOf(false) }
                Box(
                    modifier = Modifier.size(76.dp).clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF27303C)),
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model = ImageRequest.Builder(LocalContext.current).data(media)
                            .crossfade(400).build(),
                        contentDescription = if (imageLoaded) "Loaded application photo"
                            else "Submitted application photo",
                        contentScale = ContentScale.Crop,
                        onSuccess = { imageLoaded = true; imageFailed = false },
                        onError = { imageLoaded = false; imageFailed = true },
                        modifier = Modifier.fillMaxSize()
                    )
                    if (imageFailed) {
                        Text("Photo unavailable", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(5.dp))
                    } else if (!imageLoaded) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp)
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                Text(if (isVideo) "View application video" else "View application photo",
                    fontWeight = FontWeight.SemiBold)
                Text(if (isPrivate) "Private until approved · Tap for secure preview"
                    else "Inspect before approving",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Default.ChevronRight, contentDescription = null)
        }
    }
}

/** Device-local picker writes an explicit time zone offset; manual ISO editing stays available. */
@Composable
private fun BlinkContestDateTimeField(
    title: String, value: String, onValueChange: (String) -> Unit
) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value, onValueChange,
            label = { Text(title) },
            modifier = Modifier.weight(1f), singleLine = true,
            placeholder = { Text("ISO date + time") }
        )
        OutlinedButton(onClick = {
            val now = Calendar.getInstance()
            DatePickerDialog(
                context, { _, year, month, day ->
                    TimePickerDialog(context, { _, hour, minute ->
                        val date = LocalDateTime.of(year, month + 1, day, hour, minute)
                        val zoneDate = date.atZone(ZoneId.systemDefault())
                        onValueChange(zoneDate.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                    }, now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE), true).show()
                }, now.get(Calendar.YEAR), now.get(Calendar.MONTH),
                now.get(Calendar.DAY_OF_MONTH)
            ).show()
        }) { Text("Pick") }
    }
}
