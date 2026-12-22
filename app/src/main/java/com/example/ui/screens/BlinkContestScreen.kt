package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import android.net.Uri
import com.example.data.supabase.BlinkContestMediaUpload
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.ui.AspectRatioFrameLayout
import coil.compose.AsyncImage
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blinkng.shared.BlinkContestPolicy
import com.example.data.supabase.BlinkContestService
import com.example.sharing.ContestVoteTarget
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import coil.request.ImageRequest

internal fun JSONArray.contestObjects(): List<JSONObject> =
    (0 until length()).mapNotNull { optJSONObject(it) }
private fun cash(value: Long) = contestNaira(value)
private fun dateLabel(value: String): String = runCatching {
    OffsetDateTime.parse(value).atZoneSameInstant(ZoneId.of("Africa/Lagos"))
        .format(DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH)) + " WAT"
}.getOrDefault("Date unavailable")

/** An explicit preview: uploaded Contest videos never auto-play in the scrolling UI. */
@Composable
internal fun BlinkContestVideoPreview(url: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val player = remember(url) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(url))
            playWhenReady = false
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = true
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                this.player = player
            }
        },
        update = { it.player = player },
        modifier = modifier
    )
}
internal fun contestMediaExtension(url: String): String =
    runCatching { Uri.parse(url).lastPathSegment.orEmpty().substringAfterLast('.', "").lowercase() }
        .getOrDefault("")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlinkContestScreen(
    onDiscoverPeople: () -> Unit,
    target: ContestVoteTarget? = null,
    onTargetHandled: () -> Unit = {}
) {
    val api = remember { BlinkContestService() }
    val mediaUpload = remember { BlinkContestMediaUpload() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var contests by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var topicRows by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var selectedTopicId by remember { mutableStateOf<String?>(null) }
    var topicDetail by remember { mutableStateOf<JSONObject?>(null) }
    var topicQuery by remember { mutableStateOf("") }
    var topicsSheetOpen by remember { mutableStateOf(false) }
    var payoutInboxOpen by remember { mutableStateOf(false) }
    var contestSearchQuery by remember { mutableStateOf("") }
    var myPrizeClaims by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var payoutMessages by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var claimPrize by remember { mutableStateOf<JSONObject?>(null) }
    var topicFollowed by remember { mutableStateOf(false) }
    var selectedParticipantId by remember { mutableStateOf<String?>(null) }
    var participantProfile by remember { mutableStateOf<JSONObject?>(null) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var detail by remember { mutableStateOf<JSONObject?>(null) }
    // A previous contest must never render during navigation to a new contest.
    var detailContestId by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableStateOf("Ongoing") }
    var statement by remember { mutableStateOf("") }
    var mediaChoice by remember { mutableStateOf<Uri?>(null) }
    val mediaPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { selected -> mediaChoice = selected }
    var error by remember { mutableStateOf<String?>(null) }
    var loadingContests by remember { mutableStateOf(true) }
    var listError by remember { mutableStateOf<String?>(null) }
    var detailLoadError by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var invitedEntryId by remember { mutableStateOf<String?>(null) }
    var invitedCandidate by remember { mutableStateOf<JSONObject?>(null) }
    var ownCandidate by remember { mutableStateOf<JSONObject?>(null) }
    var flyerCandidate by remember { mutableStateOf<JSONObject?>(null) }
    var shareLookupBusy by remember { mutableStateOf(false) }
    var inspectedCandidate by remember { mutableStateOf<JSONObject?>(null) }
    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchOffset by remember { mutableIntStateOf(0) }
    var searchCandidates by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var searchTotal by remember { mutableIntStateOf(0) }
    var searchBusy by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var myAppeal by remember { mutableStateOf<JSONObject?>(null) }
    var appealReason by remember { mutableStateOf("") }
    var appealBusy by remember { mutableStateOf(false) }
    var appealError by remember { mutableStateOf<String?>(null) }

    val haptic = LocalHapticFeedback.current
    var refreshSpin by remember { mutableStateOf(0f) }
    val refreshRotation by animateFloatAsState(refreshSpin, tween(600), label = "refreshSpin")
    LaunchedEffect(notice) {
        if (notice != null) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }
    // Reset attachment state for each contest, including deep-link navigation.
    LaunchedEffect(selectedId) {
        mediaChoice = null
        statement = ""
        searchExpanded = false
        searchQuery = ""
        searchOffset = 0
        searchCandidates = emptyList()
        searchTotal = 0
        searchError = null
        inspectedCandidate = null
        flyerCandidate = null
        shareLookupBusy = false
        notice = null
        error = null
        // The selected contest's detail remains visible only when its ID matches.
        if (detailContestId != selectedId) {
            detail = null
            detailContestId = null
        }
    }
    LaunchedEffect(selectedId, detail?.optString("my_entry_id"), revision) {
        myAppeal = null
        appealError = null
        val entry = detail?.optString("my_entry_id")
            ?.takeUnless { it == "null" }.orEmpty()
        if (!selectedId.isNullOrBlank() && entry.isNotBlank()) {
            api.myAppeal(entry).onSuccess { myAppeal = it }
                .onFailure { appealError = it.message ?: "Could not check appeal status." }
        }
    }
    LaunchedEffect(selectedId, searchExpanded, searchQuery, searchOffset, revision) {
        val id = selectedId
        if (!searchExpanded || id == null || searchQuery.trim().length == 1) {
            searchCandidates = emptyList()
            searchTotal = 0
            searchError = null
            searchBusy = false
        } else {
            searchBusy = true
            searchError = null
            delay(300) // Debounce typing; server performs bounded approved-only lookup.
            api.searchCandidates(id, searchQuery, searchOffset)
                .onSuccess { response ->
                    searchCandidates = response.optJSONArray("entries")?.contestObjects().orEmpty()
                    searchTotal = response.optInt("total")
                }
                .onFailure {
                    searchCandidates = emptyList()
                    searchError = it.message ?: "Cannot load contestants."
                }
            searchBusy = false
        }
    }
    // Keep status and leaderboard state in sync with the server while viewing.
    LaunchedEffect(selectedId) {
        // Avoid polling the entire app every minute while the user is browsing
        // other tabs; only the opened contest needs a live-ish refresh.
        if (selectedId != null) {
            while (true) {
                delay(60_000)
                revision++
            }
        }
    }
    LaunchedEffect(target?.contestId, target?.entryId) {
        if (target != null) {
            selectedId = target.contestId
            invitedEntryId = target.entryId
            onTargetHandled()
        }
    }
    LaunchedEffect(selectedId, invitedEntryId, revision) {
        invitedCandidate = null
        val contest = selectedId
        val entry = invitedEntryId
        if (contest != null && entry != null) {
            api.candidate(contest, entry).onSuccess { invitedCandidate = it }
                .onFailure { error = "This contestant is unavailable or hasn't been approved." }
        }
    }
    LaunchedEffect(selectedId, detail?.optString("my_entry_id"), revision) {
        ownCandidate = null
        val contest = selectedId
        val mine = detail?.optString("my_entry_id")?.takeUnless { it == "null" }.orEmpty()
        if (contest != null && mine.isNotBlank() && detail?.optString("my_entry_status") == "approved") {
            api.candidate(contest, mine).onSuccess { ownCandidate = it }
        }
    }

    LaunchedEffect(revision) {
        api.topicDirectory().onSuccess { topicRows = it.contestObjects() }
        api.myPrizeClaims().onSuccess { myPrizeClaims = it.contestObjects() }
        api.myPayoutMessages().onSuccess { payoutMessages = it.contestObjects() }
        loadingContests = true
        api.contests().onSuccess {
            contests = it.contestObjects()
            listError = null
        }.onFailure { listError = it.message ?: "Unable to load contests." }
        loadingContests = false
    }
    LaunchedEffect(selectedParticipantId) {
        participantProfile = null
        selectedParticipantId?.let { id ->
            api.participantProfile(id).onSuccess { participantProfile = it }
                .onFailure { error = it.message ?: "Unable to load participant history." }
        }
    }
    LaunchedEffect(selectedTopicId, revision) {
        val id = selectedTopicId
        topicDetail = null
        topicFollowed = false
        if (id != null) api.topicDetail(id).onSuccess { loaded ->
            topicDetail = loaded
            topicFollowed = loaded.optJSONObject("topic")?.optBoolean("following") == true
        }.onFailure { error = it.message ?: "Unable to load topic history." }
    }
    LaunchedEffect(selectedId, revision) {
        val id = selectedId
        if (id == null) {
            detail = null
            detailContestId = null
            detailLoadError = null
        } else {
            // Refresh in place: no full-screen loading flicker every 60 seconds.
            // A different ID never reuses the previous contest's details.
            if (detailContestId != id) {
                detail = null
                detailContestId = null
            }
            detailLoadError = null
            api.detail(id).onSuccess {
                detail = it
                detailContestId = id
                detailLoadError = null
            }.onFailure { detailLoadError = it.message ?: "Unable to refresh contest." }
        }
    }

    // Leaderboard rows are intentionally compact. The flyer requires the full
    // approved candidate record (including contest_id), fetched on demand.
    val openFlyer: (JSONObject) -> Unit = { candidate ->
        val currentStatus = detail?.optJSONObject("contest")?.optString("status").orEmpty()
        if (!BlinkContestPolicy.canShareVoteInvite(currentStatus)) {
            error = "Voting invitations are unavailable for this contest."
        } else if (!shareLookupBusy) {
            val contestId = selectedId.orEmpty()
            val entryId = candidate.optString("id")
            if (contestId.isBlank() || entryId.isBlank()) {
                error = "This contestant is not available for sharing."
            } else {
                shareLookupBusy = true
                scope.launch {
                    api.candidate(contestId, entryId)
                        .onSuccess { resolved ->
                            if (BlinkContestPolicy.isRequestedCandidate(
                                    contestId, entryId, selectedId,
                                    resolved.optString("contest_id"), resolved.optString("id")
                                )) {
                                flyerCandidate = resolved
                            } else if (selectedId == contestId) {
                                error = "This contestant is no longer available for sharing."
                            }
                        }
                        .onFailure {
                            if (selectedId == contestId)
                                error = it.message ?: "Unable to prepare the voting flyer."
                        }
                    if (selectedId == contestId) shareLookupBusy = false
                }
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(top = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            AnimatedVisibility(
                visible = selectedId != null || selectedTopicId != null,
                enter = fadeIn() + expandHorizontally(),
                exit = fadeOut() + shrinkHorizontally()
            ) {
                TextButton(onClick = { selectedId = null; selectedTopicId = null; invitedEntryId = null; topicDetail = null }) { Text("Back") }
            }
            Text("BLINK Contests", Modifier.weight(1f), fontSize = 25.sp, fontWeight = FontWeight.Bold)
            TextButton(onClick = { revision++; refreshSpin += 360f }) {
                Text("↻", Modifier.graphicsLayer { rotationZ = refreshRotation }, fontSize = 16.sp)
                Spacer(Modifier.width(6.dp))
                Text("Refresh")
            }
        }
        AnimatedVisibility(visible = loadingContests, enter = fadeIn(), exit = fadeOut()) {
            LinearProgressIndicator(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(2.dp)))
        }
        if (selectedId == null) {
            listError?.let { failure -> BlinkContestBanner(failure, true, "Retry") { revision++ } }
        }
        error?.let { failure -> BlinkContestBanner(failure, true, "Dismiss") { error = null } }
        notice?.let { info -> BlinkContestBanner(info, false) }
        if (selectedId == null && selectedTopicId == null) BlinkContestScreenEnter(fromRight = false) {
            Column(Modifier.fillMaxSize()) {
                Text("Ongoing · ${contests.count { BlinkContestPolicy.section(it.optString("status")) == "Ongoing" }}   " +
                    "Upcoming · ${contests.count { BlinkContestPolicy.section(it.optString("status")) == "Upcoming" }}   " +
                    "Completed · ${contests.count { BlinkContestPolicy.section(it.optString("status")) == "Completed" }}",
                    Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium)

                OutlinedTextField(
                    value = contestSearchQuery,
                    onValueChange = { contestSearchQuery = it.take(80) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp),
                    singleLine = true,
                    placeholder = { Text("Search competitions") },
                    leadingIcon = { Text("⌕") }
                )

                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Discover competitions", fontWeight = FontWeight.Bold,
                        fontSize = 18.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { topicsSheetOpen = true }) {
                        Text("Explore topics →")
                    }
                }

                if (payoutMessages.isNotEmpty()) {
                    val unreadPayouts = payoutMessages.count { it.isNull("read_at") }
                    OutlinedButton(
                        onClick = { payoutInboxOpen = true },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        Text("BLINK Payouts · Official inbox" +
                            if (unreadPayouts > 0) " · $unreadPayouts new" else "")
                    }
                }

                val tabNames = listOf("Ongoing", "Upcoming", "Completed")
                BlinkContestTabs(
                    tabNames, tab,
                    tabNames.associateWith { n ->
                        contests.count { BlinkContestPolicy.section(it.optString("status")) == n }
                    }
                ) { tab = it }

                Crossfade(
                    targetState = tab, modifier = Modifier.weight(1f).fillMaxWidth(),
                    animationSpec = tween(260), label = "contestTab"
                ) { currentTab ->
                    val rows = contests.filter {
                        BlinkContestPolicy.section(it.optString("status")) == currentTab &&
                            (contestSearchQuery.isBlank() ||
                                it.optString("title").contains(contestSearchQuery, true) ||
                                it.optString("category").contains(contestSearchQuery, true) ||
                                it.optString("description").contains(contestSearchQuery, true))
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 100.dp, top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        if (rows.isEmpty()) item {
                            if (loadingContests) {
                                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    BlinkContestSkeletonCard()
                                    BlinkContestSkeletonCard()
                                }
                            } else if (listError == null) {
                                BlinkContestEmptyState(
                                    if (contestSearchQuery.isBlank()) "No " + currentTab.lowercase() + " contests yet"
                                    else "No matching competitions",
                                    "Explore contest topics or check back soon.")
                            } else {
                                Column(Modifier.padding(18.dp)) {
                                    Text(listError.orEmpty(), color = MaterialTheme.colorScheme.error)
                                    Button(onClick = { revision++ }) { Text("Retry loading contests") }
                                }
                            }
                        }
                        val safeContestRows = rows.filter { it.optString("id").trim().isNotEmpty() }
                            .distinctBy { it.optString("id").trim() }
                        itemsIndexed(safeContestRows,
                            key = { _, row -> "contest:${row.optString("id").trim()}" }) { index, contest ->
                            Box(Modifier.contestEntrance(index)) {
                                BlinkContestHeroCard(contest) {
                                    invitedEntryId = null
                                    selectedId = contest.optString("id")
                                    statement = ""; mediaChoice = null; notice = null
                                }
                            }
                        }
                    }
                }
            }
        } else if (selectedId == null && selectedTopicId != null) {
            val topic = topicDetail
            if (topic == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                val info = topic.optJSONObject("topic") ?: JSONObject()
                val topicContests = topic.optJSONArray("contests")?.contestObjects().orEmpty()
                val people = topic.optJSONArray("participants")?.contestObjects().orEmpty()
                val hallOfFame = people.filter { it.optBoolean("historical") && it.optInt("place") in 1..3 }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 100.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Text(info.optString("name"), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text(info.optString("category"), color = MaterialTheme.colorScheme.primary)
                        Text(info.optString("description"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                scope.launch {
                                    val result = if (topicFollowed) api.unfollowTopic(info.optString("id"))
                                        else api.followTopic(info.optString("id"))
                                    result.onSuccess { topicFollowed = !topicFollowed }
                                        .onFailure { error = it.message ?: "Unable to update topic follow." }
                                }
                            }) { Text(if (topicFollowed) "Following" else "Follow topic") }
                            TextButton(onClick = { selectedTopicId = null; topicDetail = null }) { Text("All topics") }
                        }
                    }
                    item {
                        androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                            columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(2),
                            modifier = Modifier.fillMaxWidth().height(164.dp),
                            userScrollEnabled = false,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(4) { index ->
                                val (label, value) = when(index) {
                                    0 -> "Contests" to topic.optInt("total_contests").toString()
                                    1 -> "Participants" to topic.optInt("total_participants").toString()
                                    2 -> "Votes" to NumberFormat.getNumberInstance(Locale.US).format(topic.optLong("total_votes"))
                                    else -> "Prizes awarded" to cash(topic.optLong("prizes_awarded"))
                                }
                                ElevatedCard {
                                    Column(Modifier.padding(10.dp)) {
                                        Text(value, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                    item {
                        Text("${topic.optInt("completed_contests")} completed editions · Permanent records",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    item { Text("Hall of Fame", fontWeight = FontWeight.Bold, fontSize = 18.sp) }
                    items(hallOfFame) { winner ->
                        ElevatedCard(Modifier.fillMaxWidth().clickable {
                            selectedParticipantId = winner.optString("user_id")
                        }) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (winner.optInt("place") == 1) "🏆" else "🏅", fontSize = 22.sp)
                                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                    Text("@${winner.optString("username")}", fontWeight = FontWeight.SemiBold)
                                    Text("${winner.optString("contest_title")} · Place #${winner.optInt("place")}",
                                        fontSize = 11.sp)
                                }
                                Text(cash(winner.optLong("prize_ngn")), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    item { Text("Contest editions", fontWeight = FontWeight.Bold, fontSize = 18.sp) }
                    val safeTopicContests = topicContests.filter { it.optString("id").trim().isNotEmpty() }
                        .distinctBy { it.optString("id").trim() }
                    items(safeTopicContests, key = { "topic-contest:${it.optString("id").trim()}" }) { contest ->
                        ElevatedCard(Modifier.fillMaxWidth().clickable {
                            selectedId = contest.optString("id")
                        }) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(contest.optString("title"), fontWeight = FontWeight.SemiBold)
                                if (!contest.optString("season").isNullOrBlank() && contest.optString("season") != "null") Text(contest.optString("season"), fontSize = 10.sp, color = MaterialTheme.colorScheme.primary)
                                Text("${contest.optString("competition_scope").replaceFirstChar { it.uppercase() }} · ${contest.optString("university").takeUnless { it == "null" }.orEmpty()}",
                                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("Starts: ${dateLabel(contest.optString("start_at").ifBlank { contest.optString("voting_opens_at") })} · Ends: ${dateLabel(contest.optString("end_at").ifBlank { contest.optString("voting_closes_at") })}",
                                    fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("${contest.optInt("participants")} participants · ${contest.optInt("votes")} votes · ${contest.optString("status")}",
                                    fontSize = 11.sp)
                            }
                        }
                    }
                    item { Text("All participants and voting records", fontWeight = FontWeight.Bold, fontSize = 18.sp) }
                    items(people) { person ->
                        Row(Modifier.fillMaxWidth().clickable { selectedParticipantId = person.optString("user_id") }
                            .padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            AsyncImage(model = person.optString("avatar_url").takeIf { it.startsWith("https://") },
                                contentDescription = null, modifier = Modifier.size(42.dp).clip(CircleShape))
                            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                Text(person.optString("username"), fontWeight = FontWeight.SemiBold)
                                Text("${person.optString("contest_title")} · ${person.optString("university").takeUnless { it == "null" }.orEmpty()}",
                                    fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(if (person.optBoolean("historical")) "Final position: ${person.optString("place")} · Prize: ${cash(person.optLong("prize_ngn"))}"
                                    else "Current participant",
                                    fontSize = 10.sp)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(NumberFormat.getNumberInstance(Locale.US).format(person.optLong("votes")),
                                    fontWeight = FontWeight.Bold)
                                Text("votes", fontSize = 10.sp)
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        } else BlinkContestScreenEnter(fromRight = true) {
            val d = detail.takeIf { detailContestId == selectedId }
            if (d == null) Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                if (detailLoadError == null) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        BlinkContestSkeletonCard()
                        BlinkContestSkeletonCard()
                    }
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(detailLoadError.orEmpty(), color = MaterialTheme.colorScheme.error)
                        Button(onClick = { revision++ }) { Text("Retry contest") }
                    }
                }
            } else {
                detailLoadError?.let { failure ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(failure, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { revision++ }) { Text("Retry") }
                    }
                }
                val c = d.optJSONObject("contest") ?: JSONObject()
                val status = c.optString("status")
                val own = d.optString("my_entry_id", "").takeUnless { it == "null" }.orEmpty()
                val myVote = d.optString("my_vote_entry_id", "").takeUnless { it == "null" }.orEmpty()
                val top = d.optJSONArray("leaderboard")?.contestObjects().orEmpty()
                val winners = d.optJSONArray("winners")?.contestObjects().orEmpty()
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 115.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            val cover = c.optString("banner_url")
                            if (cover.startsWith("https://")) Box(
                                Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(22.dp))
                            ) {
                                AsyncImage(
                                    model = ImageRequest.Builder(context).data(cover).crossfade(500).build(),
                                    contentDescription = "Contest cover",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                                    listOf(Color.Transparent, Color(0x99060E19)))))
                            }
                            BlinkContestStatusChip(
                                BlinkContestPolicy.statusLabel(status), status,
                                live = status == "voting" || status == "registration")
                            Text(c.optString("title"), fontSize = 26.sp, lineHeight = 31.sp,
                                fontWeight = FontWeight.Bold)
                            if (status == "cancelled") {
                                Surface(color = MaterialTheme.colorScheme.errorContainer,
                                    shape = RoundedCornerShape(14.dp)) {
                                    Text(
                                        "This contest was cancelled after publication. Applications and voting are closed; no winners or prizes will be awarded.",
                                        modifier = Modifier.padding(12.dp),
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }
                            Text(c.optString("description"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            BlinkContestPrizeRow(
                                c.optLong("prize_first"), c.optLong("prize_second"),
                                c.optLong("prize_third"))
                            when (status) {
                                "upcoming" -> Text(
                                    "Contest starts " + dateLabel(c.optString("start_at").ifBlank {
                                        c.optString("voting_opens_at")
                                    }), fontWeight = FontWeight.Medium
                                )
                                "voting", "registration" -> Text(
                                    "Voting and entries end " + dateLabel(c.optString("end_at").ifBlank {
                                        c.optString("voting_closes_at")
                                    }), fontWeight = FontWeight.Medium
                                )
                            }
                            Surface(color = Color(0xFF0B1626), shape = RoundedCornerShape(14.dp)) {
                                Box(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                                    val (deadlineLabel, deadline) = contestDeadline(c)
                                    BlinkContestCountdown(deadline, deadlineLabel)
                                }
                            }
                            if (c.optString("rules").isNotBlank()) Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Rules: " + c.optString("rules"), Modifier.padding(14.dp))
                            }
                            if (status == "completed") {
                                Text("Official winners", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                                if (winners.isEmpty()) Text("No prize winners recorded.")
                                winners.forEach { w ->
                                    BlinkContestWinnerCard(w)
                                    val myPrize = myPrizeClaims.firstOrNull {
                                        it.optString("contest_id") == c.optString("id") &&
                                            it.optInt("place") == w.optInt("place")
                                    }
                                    if (myPrize != null) {
                                        ElevatedCard(Modifier.fillMaxWidth()) {
                                            Column(Modifier.padding(12.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text("Your BLINK prize", fontWeight = FontWeight.Bold)
                                                Text(cash(myPrize.optLong("amount_ngn")) +
                                                    " · " + myPrize.optString("claim_status")
                                                    .replace('_',' ').replaceFirstChar { it.uppercase() })
                                                Text("Your bank details are submitted only through the secure BLINK Payouts claim form.",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                if (myPrize.optString("claim_status") in listOf("claim_required", "failed")) {
                                                    Button(onClick = { claimPrize = myPrize }) {
                                                        Text("Claim your prize")
                                                    }
                                                } else {
                                                    Text("Payment status: " + myPrize.optString("payment_status"),
                                                        color = MaterialTheme.colorScheme.primary,
                                                        fontWeight = FontWeight.SemiBold)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            Text("One free vote per account. Self-voting is not allowed.",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (own.isNotBlank()) item {
                        Surface(shape = RoundedCornerShape(15.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth().animateContentSize()) {
                            Column(Modifier.padding(15.dp)) {
                                Text("Your application", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                                val entryStatus = d.optString("my_entry_status")
                                BlinkContestStatusChip(
                                    entryStatus.replaceFirstChar { it.uppercase() }, entryStatus,
                                    live = entryStatus == "pending")
                                Text(
                                    when(entryStatus) {
                                        "pending" -> "Under review · No voting until approved"
                                        "approved" -> "Approved · Your entry is public"
                                        "rejected" -> "Not approved · Check Notifications for the review reason"
                                        "disqualified" -> "Disqualified · Check Notifications for the review reason"
                                        else -> entryStatus
                                    }, color = MaterialTheme.colorScheme.primary
                                )
                                if (entryStatus in listOf("rejected", "disqualified")) {
                                    myAppeal?.let { appeal ->
                                        Text(
                                            "Appeal: " + appeal.optString("status")
                                                .replaceFirstChar { it.uppercase() },
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        val decision = appeal.optString("decision_reason")
                                            .takeUnless { it == "null" }.orEmpty()
                                        if (decision.isNotBlank()) Text("Decision: " + decision)
                                    }
                                    appealError?.let {
                                        Text(it, color = MaterialTheme.colorScheme.error)
                                        TextButton(onClick = { revision++ }) { Text("Retry appeal status") }
                                    }
                                    if (myAppeal == null && status !in listOf("cancelled", "completed", "review") &&
                                        !appealBusy) {
                                        OutlinedTextField(
                                            value = appealReason,
                                            onValueChange = { appealReason = it.take(1000) },
                                            label = { Text("Why should your application be reconsidered?") },
                                            minLines = 3,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Button(
                                            enabled = !busy && appealReason.trim().length in 20..1000,
                                            onClick = {
                                                appealBusy = true
                                                appealError = null
                                                scope.launch {
                                                    api.submitAppeal(own, appealReason)
                                                        .onSuccess {
                                                            notice = "Your appeal was submitted for review."
                                                            myAppeal = it
                                                            appealReason = ""
                                                        }
                                                        .onFailure {
                                                            appealError = it.message ?: "Appeal submission failed."
                                                        }
                                                    appealBusy = false
                                                }
                                            }
                                        ) { Text("Submit one appeal") }
                                    }
                                }
                                Text("Your rank: " + if (d.isNull("my_rank")) "Not ranked yet"
                                    else "#" + d.optInt("my_rank") +
                                        BlinkContestRankMovement.label(d,"my_rank_delta"))
                            }
                        }
                    }
                    if (status in setOf("registration", "voting") && own.isBlank()) item {
                        Column(Modifier.animateContentSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = statement, onValueChange = { statement = it.take(500) },
                                label = { Text("Why should people vote for you?") },
                                minLines = 3, modifier = Modifier.fillMaxWidth()
                            )
                            Text("Your entry media", fontWeight = FontWeight.SemiBold)
                            OutlinedButton(
                                onClick = {
                                    mediaPicker.launch(PickVisualMediaRequest(
                                        ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(if (mediaChoice == null) "Choose a photo or video"
                                else "Change selected media") }
                            mediaChoice?.let { selected ->
                                val mime = context.contentResolver.getType(selected).orEmpty()
                                if (mime.startsWith("image/")) AsyncImage(
                                    model = selected, contentDescription = "Selected contest photo",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxWidth().height(160.dp)
                                ) else if (mime.startsWith("video/")) {
                                    BlinkContestVideoPreview(
                                        selected.toString(),
                                        Modifier.fillMaxWidth().height(190.dp)
                                    )
                                } else Text("This media format cannot be previewed.",
                                    color = MaterialTheme.colorScheme.error)
                                TextButton(onClick = { mediaChoice = null }) { Text("Remove attachment") }
                            }
                            Text("A photo or video is required. JPG/PNG/WebP up to 8 MB, or MP4 up to 25 MB. " +
                                "Your selected media is stored privately for moderation. It becomes publicly viewable only after approval.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp)
                            Button(
                                onClick = {
                                    busy = true; error = null; notice = null
                                    scope.launch {
                                        runCatching {
                                            val selectedMedia = mediaChoice
                                                ?: error("Choose a photo or video to apply.")
                                            val url = mediaUpload.upload(
                                                context, selectedMedia, privateEntry = true
                                            ).getOrThrow()
                                            api.apply(c.optString("id"), statement, url).getOrThrow()
                                        }.onSuccess {
                                            notice = "Application submitted: " + it.optString("status")
                                            mediaChoice = null
                                            statement = ""
                                            revision++
                                        }.onFailure { error = it.message }
                                        busy = false
                                    }
                                },
                                enabled = !busy && BlinkContestPolicy.canApplyDuringWindow(
                                    status, statement, mediaChoice != null, ""
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (busy) CircularProgressIndicator(
                                    Modifier.size(18.dp), strokeWidth = 2.dp,
                                    color = LocalContentColor.current)
                                else Text("Apply for free")
                            }
                        }
                    }
                    if (ownCandidate != null && top.none { it.optString("id") == own }) item {
                        val me = ownCandidate!!
                        ElevatedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp)) {
                                Text("Your contestant profile", fontWeight = FontWeight.Bold)
                                BlinkContestCandidateSpotlight(me) { inspectedCandidate = me }
                                Button(onClick = { openFlyer(me) },
                                    enabled = BlinkContestPolicy.canShareVoteInvite(status)
                                ) { Text("Share my personalized flyer") }
                            }
                        }
                    }
                    if (invitedCandidate != null) item {
                        val candidate = invitedCandidate!!
                        ElevatedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("You were invited to vote for", fontWeight = FontWeight.SemiBold)
                                BlinkContestCandidateSpotlight(candidate) { inspectedCandidate = candidate }
                                Text(candidate.optString("statement"), maxLines = 3)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        enabled = !busy && BlinkContestPolicy.canVote(status, myVote, own, candidate.optString("id")),
                                        onClick = {
                                            busy = true; error = null; notice = null
                                            scope.launch {
                                                api.vote(c.optString("id"), candidate.optString("id"))
                                                    .onSuccess {
                                                        notice = if (it.optString("vote_status") == "under_review")
                                                            "Your free vote was received and is pending integrity review."
                                                        else "Your free vote was counted."
                                                        revision++
                                                    }
                                                    .onFailure { error = it.message }
                                                busy = false
                                            }
                                        }
                                    ) { Text("Vote for this contestant") }
                                    OutlinedButton(onClick = { openFlyer(candidate) },
                                        enabled = BlinkContestPolicy.canShareVoteInvite(status)
                                    ) { Text("Share") }
                                }
                            }
                        }
                    }
                    if (top.isNotEmpty()) item {
                        BlinkContestPodium(top) { inspectedCandidate = it }
                    }
                    item {
                        OutlinedButton(onClick = { searchExpanded = !searchExpanded },
                            enabled = status != "cancelled",
                            modifier = Modifier.fillMaxWidth()) {
                            Text(if (searchExpanded) "Hide contestant directory"
                                 else "Find contestants beyond the Top 20")
                        }
                    }
                    if (searchExpanded) {
                        item {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it.take(60); searchOffset = 0 },
                                label = { Text("Search contestants by name or username") },
                                placeholder = { Text("Leave blank to browse all approved entries") },
                                singleLine = true, modifier = Modifier.fillMaxWidth()
                            )
                            Text("Only approved contestants appear. Up to 20 per page.",
                                style = MaterialTheme.typography.bodySmall)
                            if (searchQuery.trim().length == 1) {
                                Text("Type at least two characters, or clear to browse everyone.",
                                    color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                            } else if (searchBusy) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            } else {
                                Text("$searchTotal approved results",
                                    style = MaterialTheme.typography.labelMedium)
                            }
                            searchError?.let {
                                Text(it, color = MaterialTheme.colorScheme.error)
                                TextButton(onClick = { revision++ }) { Text("Retry search") }
                            }
                        }
                        val safeSearchCandidates = searchCandidates
                            .filter { it.optString("id").trim().isNotEmpty() }
                            .distinctBy { it.optString("id").trim() }
                        items(safeSearchCandidates, key = { "search-candidate:${it.optString("id").trim()}" }) { candidate ->
                            ElevatedCard(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("#" + candidate.optInt("rank"),
                                            fontWeight = FontWeight.Bold)
                                        BlinkContestAvatar(candidate.optString("avatar_url"),
                                            candidate.optString("username"), 40.dp)
                                        Column(Modifier.weight(1f)) {
                                            Text("@" + candidate.optString("username"),
                                                fontWeight = FontWeight.SemiBold)
                                            Text(candidate.optInt("votes").toString() + " votes",
                                                style = MaterialTheme.typography.bodySmall)
                                        }
                                        TextButton(onClick = { inspectedCandidate = candidate }) {
                                            Text("Profile")
                                        }
                                    }
                                    Text(candidate.optString("statement"), maxLines = 2)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(onClick = { openFlyer(candidate) },
                                        enabled = BlinkContestPolicy.canShareVoteInvite(status)
                                    ) { Text("Share") }
                                        Button(
                                            enabled = !busy && BlinkContestPolicy.canVote(
                                                status, myVote, own, candidate.optString("id")),
                                            onClick = {
                                                busy = true
                                                scope.launch {
                                                    api.vote(c.optString("id"), candidate.optString("id"))
                                                        .onSuccess {
                                                            notice = if (it.optString("vote_status") == "under_review")
                                                                "Free vote received; pending review."
                                                            else "Your free vote was counted."
                                                            revision++
                                                        }
                                                        .onFailure { error = it.message }
                                                    busy = false
                                                }
                                            }) { Text("Vote") }
                                    }
                                }
                            }
                        }
                        if (!searchBusy && searchCandidates.isEmpty() && searchError == null &&
                            searchQuery.trim().length != 1) item {
                            Text("No approved contestants found.")
                        }
                        if (searchTotal > 20) item {
                            Row(Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                OutlinedButton(enabled = !searchBusy && searchOffset > 0,
                                    onClick = { searchOffset = (searchOffset - 20).coerceAtLeast(0) }) {
                                    Text("Previous")
                                }
                                Text("Page " + (searchOffset / 20 + 1),
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.labelMedium)
                                OutlinedButton(
                                    enabled = !searchBusy && searchOffset + 20 < searchTotal &&
                                        searchOffset < 10000,
                                    onClick = { searchOffset += 20 }) { Text("Next") }
                            }
                        }
                    }
                    item {
                        Text("Top 20 · " + d.optInt("total_ranked") + " ranked contestants",
                            fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        if (myVote.isNotBlank()) Text("You've already voted in this contest.", fontSize = 12.sp)
                    }
                    if (top.isEmpty()) item { Text("No approved contestants yet.") }
                    val safeLeaderboard = top.filterNot {
                        it.optString("id") == invitedEntryId && invitedCandidate != null
                    }.filter { it.optString("id").trim().isNotEmpty() }
                        .distinctBy { it.optString("id").trim() }
                    itemsIndexed(safeLeaderboard,
                        key = { _, row -> "leaderboard:${row.optString("id").trim()}" }) { index, candidate ->
                        BlinkContestLeaderboardRow(
                            candidate = candidate,
                            index = index,
                            leaderVotes = top.firstOrNull()?.optInt("votes") ?: 0,
                            isMine = own.isNotBlank() && candidate.optString("id") == own,
                            sharingEnabled = !shareLookupBusy &&
                                BlinkContestPolicy.canShareVoteInvite(status),
                            votingEnabled = !busy && BlinkContestPolicy.canVote(
                                status, myVote, own, candidate.optString("id")),
                            onView = { inspectedCandidate = candidate },
                            onShare = { openFlyer(candidate) },
                            onVote = {
                                busy = true; error = null; notice = null
                                scope.launch {
                                    api.vote(c.optString("id"), candidate.optString("id"))
                                        .onSuccess {
                                            notice = if (it.optString("vote_status") == "under_review")
                                                "Vote received; awaiting integrity review."
                                            else "Your free vote was counted."
                                            revision++
                                        }
                                        .onFailure { error = it.message }
                                    busy = false
                                }
                            }
                        )
                    }
                }
            }
        }
    }
    if (topicsSheetOpen) {
        ModalBottomSheet(onDismissRequest = { topicsSheetOpen = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Explore contest topics", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                OutlinedTextField(
                    value = topicQuery, onValueChange = { topicQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Search 100+ topics") }
                )
                if (topicRows.isEmpty()) {
                    Text("Topics are loading or currently unavailable.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                        contentPadding = PaddingValues(bottom = 36.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val filteredTopics = topicRows.filter {
                            it.optString("name").contains(topicQuery, true) ||
                                it.optString("category").contains(topicQuery, true)
                        }.filter { it.optString("id").isNotBlank() }
                            .distinctBy { it.optString("id") }
                        items(filteredTopics, key = { "contest-topic:${it.optString("id")}" }) { topic ->
                            ElevatedCard(Modifier.fillMaxWidth().clickable {
                                selectedTopicId = topic.optString("id")
                                topicsSheetOpen = false
                            }) {
                                Column(Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(topic.optString("name"), fontWeight = FontWeight.SemiBold)
                                    Text(topic.optString("category"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodySmall)
                                    Text(
                                        "${topic.optInt("contests_total")} contests · " +
                                            "${topic.optInt("participants")} participants · " +
                                            "${topic.optInt("followers")} following",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                    Text("Prizes awarded: ${cash(topic.optLong("prizes_awarded"))}",
                                        color = MaterialTheme.colorScheme.primary,
                                        style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (payoutInboxOpen) {
        ModalBottomSheet(onDismissRequest = { payoutInboxOpen = false }) {
            Column(Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("BLINK Payouts", fontWeight = FontWeight.Bold, fontSize = 22.sp)
                Text("Official BLINK system messages · Private to your account",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (payoutMessages.isEmpty()) Text("No payout messages yet.")
                payoutMessages.forEach { note ->
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("BLINK Payouts", fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f))
                                Text("OFFICIAL", color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelSmall)
                            }
                            Text(note.optString("title"), fontWeight = FontWeight.SemiBold)
                            Text(note.optString("body"))
                            Text(dateLabel(note.optString("created_at")),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val prizeId = note.optString("prize_id")
                            val prize = myPrizeClaims.firstOrNull { it.optString("prize_id") == prizeId }
                            if (prize != null && prize.optString("claim_status") in listOf("claim_required","failed")) {
                                Button(onClick = {
                                    payoutInboxOpen = false
                                    claimPrize = prize
                                }) { Text("Claim your prize") }
                            } else if (prize != null) {
                                Text("Payment status: " + prize.optString("claim_status")
                                    .replace('_',' ').replaceFirstChar { it.uppercase() },
                                    color = MaterialTheme.colorScheme.primary)
                            }
                            if (note.isNull("read_at")) {
                                TextButton(onClick = {
                                    scope.launch {
                                        api.markPayoutMessageRead(note.optString("id"))
                                        revision++
                                    }
                                }) { Text("Mark as read") }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }
    claimPrize?.let { prize ->
        BlinkContestPrizeClaimDialog(
            api = api,
            prize = prize,
            onDismiss = { claimPrize = null },
            onSubmitted = { revision++ }
        )
    }
    inspectedCandidate?.let { candidate ->
        val votes = candidate.optInt("votes")
        val highest = detail?.optJSONArray("leaderboard")
            ?.optJSONObject(0)?.optInt("votes")?.coerceAtLeast(1) ?: 1
        val shownProgress = contestAnimatedFloat((votes.toFloat() / highest).coerceIn(0f, 1f))
        AlertDialog(
            onDismissRequest = { inspectedCandidate = null },
            title = { Text("Contestant profile") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BlinkContestAvatar(candidate.optString("avatar_url"),
                            candidate.optString("username"), 70.dp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(candidate.optString("name").takeIf { it.isNotBlank() && it != "null" }
                                ?: ("@" + candidate.optString("username")),
                                fontWeight = FontWeight.Bold)
                            Text("@" + candidate.optString("username"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp)
                            Text("Rank #" + candidate.optInt("rank") + " · "
                                + votes + " votes", color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    Text(candidate.optString("statement"), maxLines = 6)
                    Text("Votes relative to current leader", fontSize = 11.sp)
                    LinearProgressIndicator(
                        progress = { shownProgress },
                        modifier = Modifier.fillMaxWidth(),
                        color = Color(0xFF1685FF)
                    )
                    val image = candidate.optString("media_url")
                    if (image.startsWith("https://")) {
                        when (contestMediaExtension(image)) {
                            "jpg", "jpeg", "png", "webp" ->
                                AsyncImage(model = image, contentDescription = "Contestant entry photo",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp))
                            "mp4" ->
                                BlinkContestVideoPreview(image, Modifier.fillMaxWidth().height(240.dp))
                        }
                    }
                    Text("One free vote per account. Self-voting isn't permitted.",
                        fontSize = 11.sp)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && BlinkContestPolicy.canVote(
                        detail?.optJSONObject("contest")?.optString("status").orEmpty(),
                        detail?.optString("my_vote_entry_id").orEmpty(),
                        detail?.optString("my_entry_id").orEmpty(),
                        candidate.optString("id")),
                    onClick = {
                        val contestId = selectedId ?: return@TextButton
                        busy = true
                        scope.launch {
                            api.vote(contestId, candidate.optString("id"))
                                .onSuccess {
                                    notice = if (it.optString("vote_status") == "under_review")
                                        "Vote received; pending review." else "Free vote counted."
                                    revision++; inspectedCandidate = null
                                }.onFailure { error = it.message }
                            busy = false
                        }
                    }
                ) { Text("Vote free") }
            },
            dismissButton = {
                TextButton(
                    enabled = BlinkContestPolicy.canShareVoteInvite(
                        detail?.optJSONObject("contest")?.optString("status").orEmpty()),
                    onClick = {
                        openFlyer(candidate)
                        inspectedCandidate = null
                    }
                ) { Text("Share flyer") }
            }
        )
    }
    participantProfile?.let { profile ->
        val person = profile.optJSONObject("participant") ?: JSONObject()
        val history = profile.optJSONArray("history")?.contestObjects().orEmpty()
        AlertDialog(
            onDismissRequest = { selectedParticipantId = null; participantProfile = null },
            title = { Text("Contest profile") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BlinkContestAvatar(person.optString("avatar_url"), person.optString("username"), 56.dp)
                        Column(Modifier.padding(start = 10.dp)) {
                            Text("@" + person.optString("username"), fontWeight = FontWeight.Bold)
                            Text(person.optString("university"), fontSize = 11.sp)
                        }
                    }
                    Text("${profile.optInt("contests_entered")} contests · ${profile.optInt("wins")} wins")
                    Text("${NumberFormat.getNumberInstance(Locale.US).format(profile.optLong("total_votes"))} career votes")
                    Text("Prizes won: ${cash(profile.optLong("prizes_won_ngn"))}")
                    history.take(8).forEach { row ->
                        Text("${row.optString("contest_title")} · ${row.optString("status")} · ${row.optInt("votes")} votes · ${if (row.isNull("place")) "No final rank" else "Place #${row.optInt("place")}"}")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedParticipantId = null; participantProfile = null }) { Text("Close") }
            }
        )
    }
    flyerCandidate?.let { candidate ->
        BlinkContestShareDialog(candidate = candidate, onDismiss = { flyerCandidate = null })
    }
}
 

/** Shared live leaderboard row and compact-device screenshot fixture. */
@Composable
internal fun BlinkContestLeaderboardRow(
    candidate: JSONObject,
    sharingEnabled: Boolean = true,
    votingEnabled: Boolean = true,
    onView: () -> Unit,
    onShare: () -> Unit,
    onVote: () -> Unit,
    index: Int = 0,
    leaderVotes: Int = 0,
    isMine: Boolean = false
) {
    val rank = candidate.optInt("rank")
    val votes = contestAnimatedInt(candidate.optInt("votes"))
    val share = contestAnimatedFloat(
        if (leaderVotes > 0) (candidate.optInt("votes").toFloat() / leaderVotes).coerceIn(0f, 1f) else 0f)
    val topThree = rank in 1..3
    val accent = if (topThree) contestMedalColor(rank) else MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(18.dp)
    ElevatedCard(
        Modifier.fillMaxWidth().contestEntrance(index)
            .then(if (isMine) Modifier.border(1.5.dp, accent, shape) else Modifier)
            .contestPressable(onClick = onView),
        shape = shape
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(accent.copy(alpha = .18f)),
                    contentAlignment = Alignment.Center) {
                    Text("#" + rank, color = accent, fontWeight = FontWeight.Bold,
                        fontSize = if (rank >= 100) 10.sp else 13.sp, maxLines = 1)
                }
                BlinkContestAvatar(candidate.optString("avatar_url"),
                    candidate.optString("username"), 44.dp,
                    ring = accent.takeIf { topThree || isMine })
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("@" + candidate.optString("username"),
                            fontWeight = FontWeight.SemiBold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false))
                        if (isMine) BlinkContestStatusChip("You", "open")
                    }
                    Text(contestCount(votes) + " votes" +
                        BlinkContestRankMovement.label(candidate),
                        fontSize = 12.sp, color = accent, fontWeight = FontWeight.Medium)
                    Text(candidate.optString("statement"), fontSize = 12.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = onView) { Text("View") }
            }
            if (leaderVotes > 0) LinearProgressIndicator(
                progress = { share },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                color = accent, trackColor = accent.copy(alpha = .15f)
            )
            // Actions occupy a separate row so both remain operable at 320dp.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onShare, enabled = sharingEnabled,
                    modifier = Modifier.weight(1f)) { Text("Share flyer") }
                Button(onClick = onVote, enabled = votingEnabled,
                    modifier = Modifier.weight(1f)) { Text("Vote free") }
            }
        }
    }
}
