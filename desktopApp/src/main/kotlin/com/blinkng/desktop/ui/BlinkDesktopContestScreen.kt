package com.blinkng.desktop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.blinkng.desktop.DesktopAppState
import com.blinkng.desktop.data.DesktopRpcActions
import com.blinkng.shared.BlinkContestDraftValidator
import com.blinkng.shared.BlinkContestPolicy
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

private fun JSONArray.rows(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
private fun prize(v: Int) = "₦" + "%,d".format(v)
private fun dt(v: String) = v.replace('T', ' ').take(16)

@Composable
fun BlinkDesktopContestScreen(state: DesktopAppState) {
    val api = remember(state.client) { DesktopRpcActions(state.client) }
    val scope = rememberCoroutineScope()
    var contests by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var topics by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var selectedTopic by remember { mutableStateOf<String?>(null) }
    var topicDetail by remember { mutableStateOf<JSONObject?>(null) }
    var topicQuery by remember { mutableStateOf("") }
    var topicsDialogOpen by remember { mutableStateOf(false) }
    var contestSearchQuery by remember { mutableStateOf("") }
    var myPrizeClaims by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var payoutMessages by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var claimPrize by remember { mutableStateOf<JSONObject?>(null) }
    var payoutInboxOpen by remember { mutableStateOf(false) }
    var payoutBanks by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var claimBankQuery by remember { mutableStateOf("") }
    var claimBankCode by remember { mutableStateOf("") }
    var claimBankName by remember { mutableStateOf("") }
    var claimAccountNumber by remember { mutableStateOf("") }
    var claimResolvedName by remember { mutableStateOf("") }
    var claimConfirmedName by remember { mutableStateOf("") }
    var claimMaskedAccount by remember { mutableStateOf("") }
    var claimBusy by remember { mutableStateOf(false) }
    var claimError by remember { mutableStateOf("") }
    var topicFollowed by remember { mutableStateOf(false) }
    var selectedParticipant by remember { mutableStateOf<String?>(null) }
    var participantProfile by remember { mutableStateOf<JSONObject?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    var detail by remember { mutableStateOf<JSONObject?>(null) }
    var detailError by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableStateOf("Ongoing") }
    var statement by remember { mutableStateOf("") }
    var mediaUrl by remember { mutableStateOf("") }
    var entryFile by remember(selected) { mutableStateOf<java.io.File?>(null) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var ownCandidate by remember { mutableStateOf<JSONObject?>(null) }
    var sharingCandidate by remember { mutableStateOf<JSONObject?>(null) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchOffset by remember { mutableIntStateOf(0) }
    var searchResults by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var searchTotal by remember { mutableIntStateOf(0) }
    var searchBusy by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf("") }
    var appeal by remember { mutableStateOf<JSONObject?>(null) }
    var appealReason by remember { mutableStateOf("") }
    var appealError by remember { mutableStateOf("") }
    var appealBusy by remember { mutableStateOf(false) }

    LaunchedEffect(selected) {
        searchOpen = false
        searchQuery = ""
        searchOffset = 0
        searchResults = emptyList()
        searchError = ""
    }
    LaunchedEffect(selected, detail?.optString("my_entry_id"), revision) {
        appeal = null
        appealError = ""
        val entry = detail?.optString("my_entry_id")
            ?.takeUnless { it == "null" }.orEmpty()
        if (selected != null && entry.isNotBlank()) {
            runCatching { api.contestMyAppeal(entry) }
                .onSuccess { appeal = it }
                .onFailure { appealError = it.message ?: "Appeal status unavailable." }
        }
    }
    LaunchedEffect(selected, searchOpen, searchQuery, searchOffset, revision) {
        val id = selected
        if (!searchOpen || id == null || searchQuery.trim().length == 1) {
            searchResults = emptyList()
            searchTotal = 0
            searchBusy = false
        } else {
            searchBusy = true
            searchError = ""
            delay(300)
            runCatching { api.contestSearchCandidates(id, searchQuery, searchOffset) }
                .onSuccess {
                    searchResults = it.optJSONArray("entries")?.rows().orEmpty()
                    searchTotal = it.optInt("total")
                }.onFailure {
                    searchResults = emptyList()
                    searchError = it.message ?: "Cannot search contestants."
                }
            searchBusy = false
        }
    }
    LaunchedEffect(selected, detail?.optString("my_entry_id"), revision) {
        ownCandidate = null
        val contest = selected
        val mine = detail?.optString("my_entry_id")?.takeUnless { it == "null" }.orEmpty()
        if (contest != null && mine.isNotBlank() && detail?.optString("my_entry_status") == "approved") {
            runCatching { api.contestCandidate(contest, mine) }.onSuccess { ownCandidate = it }
        }
    }
    LaunchedEffect(revision) {
        runCatching { api.contestTopicDirectory() }.onSuccess { topics = it.rows() }
        runCatching { api.contestList() }.onSuccess { contests = it.rows() }
            .onFailure { message = it.message.orEmpty() }
        runCatching { api.myContestPrizeClaims() }.onSuccess { myPrizeClaims = it.rows() }
        runCatching { api.myContestPayoutMessages() }.onSuccess { payoutMessages = it.rows() }
    }

    LaunchedEffect(claimPrize?.optString("prize_id")) {
        claimBankQuery = ""
        claimBankCode = ""
        claimBankName = ""
        claimAccountNumber = ""
        claimResolvedName = ""
        claimConfirmedName = ""
        claimMaskedAccount = ""
        claimError = ""
        payoutBanks = emptyList()
        if (claimPrize != null) {
            runCatching { api.contestPayoutBanks() }
                .onSuccess { payoutBanks = it.rows() }
                .onFailure { claimError = it.message ?: "Bank list is unavailable." }
        }
    }
    LaunchedEffect(selectedParticipant) {
        participantProfile = null
        selectedParticipant?.let { id ->
            runCatching { api.contestParticipantProfile(id) }.onSuccess { participantProfile = it }
                .onFailure { message = it.message ?: "Participant history unavailable." }
        }
    }
    LaunchedEffect(selectedTopic, revision) {
        topicDetail = null
        topicFollowed = false
        selectedTopic?.let { id ->
            runCatching { api.contestTopicDetail(id) }.onSuccess {
                topicDetail = it
                topicFollowed = it.optJSONObject("topic")?.optBoolean("following") == true
            }.onFailure { message = it.message ?: "Unable to load topic history." }
        }
    }
    LaunchedEffect(selected, revision) {
        detail = null
        detailError = null
        selected?.let { id ->
            runCatching { api.contestDetail(id) }.onSuccess { detail = it }
                .onFailure { detailError = it.message ?: "Unable to load this contest." }
        }
    }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (selected != null || selectedTopic != null) TextButton(onClick = { selected = null; selectedTopic = null; topicDetail = null }) { Text("Back") }
            Text("Contest", style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { revision++ }) { Text("Refresh") }
        }
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
        if (selected == null && selectedTopic != null) {
            val topic = topicDetail
            if (topic == null) CircularProgressIndicator()
            else {
                val info = topic.optJSONObject("topic") ?: JSONObject()
                val topicContests = topic.optJSONArray("contests")?.rows().orEmpty()
                val participants = topic.optJSONArray("participants")?.rows().orEmpty()
                val hallOfFame = participants.filter { it.optBoolean("historical") && it.optInt("place") in 1..3 }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        Text(info.optString("name"), style = MaterialTheme.typography.headlineMedium)
                        Text(info.optString("category"), color = MaterialTheme.colorScheme.primary)
                        Text(info.optString("description"))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        if (topicFollowed) api.contestUnfollowTopic(info.optString("id"))
                                        else api.contestFollowTopic(info.optString("id"))
                                    }.onSuccess { topicFollowed = !topicFollowed }
                                        .onFailure { message = it.message ?: "Unable to follow topic." }
                                }
                            }) { Text(if (topicFollowed) "Following" else "Follow topic") }
                        }
                        Text("Contests: ${topic.optInt("total_contests")}  ·  Participants: ${topic.optInt("total_participants")}  ·  Votes: ${topic.optLong("total_votes")}  ·  Prizes awarded: ${prize(topic.optInt("prizes_awarded"))}")
                    }
                    item { Text("${topic.optInt("completed_contests")} completed editions · Permanent history") }
                    item { Text("Hall of Fame", style = MaterialTheme.typography.titleLarge) }
                    items(hallOfFame) { winner ->
                        Surface(Modifier.fillMaxWidth().clickable {
                            selectedParticipant = winner.optString("user_id")
                        }, color = Color(0xFF111C2B), shape = RoundedCornerShape(12.dp)) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (winner.optInt("place") == 1) "🏆" else "🏅")
                                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                    Text("@${winner.optString("username")}", color = Color.White)
                                    Text("${winner.optString("contest_title")} · Place #${winner.optInt("place")}",
                                        color = Color(0xFFBDDFFF), fontSize = 11.sp)
                                }
                                Text(prize(winner.optInt("prize_ngn")), color = Color.White)
                            }
                        }
                    }
                    item { Text("Contest editions", style = MaterialTheme.typography.titleLarge) }
                    val safeTopicContests = topicContests
                        .filter { it.optString("id").trim().isNotEmpty() }
                        .distinctBy { it.optString("id").trim() }
                    items(safeTopicContests, key = { "topic-contest:${it.optString("id").trim()}" }) { contest ->
                        Surface(Modifier.fillMaxWidth().clickable { selected = contest.optString("id") },
                            color = Color(0xFF0B1626), shape = RoundedCornerShape(14.dp)) {
                            Column(Modifier.padding(12.dp)) {
                                Text(contest.optString("title"), color = Color.White, fontWeight = FontWeight.Bold)
                                if (contest.optString("season").isNotBlank() && contest.optString("season") != "null") Text(contest.optString("season"), color = Color(0xFF8BCBFF), fontSize = 10.sp)
                                Text("${contest.optString("competition_scope")} · ${contest.optString("university")} · ${contest.optString("status")} · Starts: ${dt(contest.optString("start_at").ifBlank { contest.optString("voting_opens_at") })} · Ends: ${dt(contest.optString("end_at").ifBlank { contest.optString("voting_closes_at") })}",
                                    color = Color(0xFFBDDFFF), fontSize = 11.sp)
                                Text("${contest.optInt("participants")} participants · ${contest.optInt("votes")} votes",
                                    color = Color.White, fontSize = 11.sp)
                            }
                        }
                    }
                    item { Text("All participants and voting records", style = MaterialTheme.typography.titleLarge) }
                    items(participants) { person ->
                        Row(Modifier.fillMaxWidth().clickable { selectedParticipant = person.optString("user_id") }
                            .padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            AsyncImage(model = person.optString("avatar_url").takeIf { it.startsWith("https://") },
                                contentDescription = null, modifier = Modifier.size(42.dp).clip(CircleShape))
                            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                Text(person.optString("username"), fontWeight = FontWeight.SemiBold)
                                Text("${person.optString("contest_title")} · ${person.optString("university")}",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                                Text(if (person.optBoolean("historical")) "Place: ${person.optString("place")} · Prize: ${prize(person.optInt("prize_ngn"))}" else "Current participant",
                                    fontSize = 10.sp)
                            }
                            Text("${person.optInt("votes")} votes", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        } else if (selected == null) {
            val ongoingCount = contests.count { BlinkContestPolicy.section(it.optString("status")) == "Ongoing" }
            val upcomingCount = contests.count { BlinkContestPolicy.section(it.optString("status")) == "Upcoming" }
            val completedCount = contests.count { BlinkContestPolicy.section(it.optString("status")) == "Completed" }
            Text(
                "Ongoing · $ongoingCount     Upcoming · $upcomingCount     Completed · $completedCount",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium
            )
            OutlinedTextField(
                contestSearchQuery,
                { contestSearchQuery = it.take(80) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Search competitions") }
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Discover competitions", style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f))
                TextButton(onClick = { topicsDialogOpen = true }) { Text("Explore topics →") }
            }
            if (payoutMessages.isNotEmpty()) {
                val unread = payoutMessages.count { it.isNull("read_at") }
                OutlinedButton(onClick = { payoutInboxOpen = true }) {
                    Text("BLINK Payouts · Official inbox" + if (unread > 0) " · $unread new" else "")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Ongoing", "Upcoming", "Completed").forEach { t ->
                    FilterChip(selected = tab == t, onClick = { tab = t }, label = { Text(t) })
                }
            }
            val rows = contests.filter {
                BlinkContestPolicy.section(it.optString("status")) == tab &&
                    (contestSearchQuery.isBlank() ||
                        it.optString("title").contains(contestSearchQuery, true) ||
                        it.optString("category").contains(contestSearchQuery, true) ||
                        it.optString("description").contains(contestSearchQuery, true))
            }.filter { it.optString("id").trim().isNotEmpty() }
                .distinctBy { it.optString("id").trim() }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (rows.isEmpty()) item { Text("No competitions in this section yet.") }
                items(rows, key = { "contest:${it.optString("id").trim()}" }) { c ->
                    Surface(
                        color = Color(0xFF0B1626), shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth().clickable {
                            selected = c.optString("id"); statement = ""; mediaUrl = ""; message = ""
                        }
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            val banner = c.optString("banner_url")
                            if (banner.startsWith("https://")) AsyncImage(
                                model = banner, contentDescription = "Contest cover",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(105.dp).clip(RoundedCornerShape(12.dp))
                            )
                            Column(Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                val status = c.optString("status")
                                Text(
                                    (if (status == "voting") "LIVE NOW" else status.uppercase()) +
                                        " · FREE ENTRY",
                                    color = Color(0xFF69B9FF), fontSize = 10.sp, fontWeight = FontWeight.Bold
                                )
                                Text(c.optString("title"), color = Color.White,
                                    style = MaterialTheme.typography.titleLarge)
                                Text(c.optString("description"), color = Color(0xFFCDD9EB), maxLines = 2)
                                Text("🥇 " + prize(c.optInt("prize_first")) +
                                    "    🥈 " + prize(c.optInt("prize_second")) +
                                    "    🥉 " + prize(c.optInt("prize_third")),
                                    color = Color.White, fontWeight = FontWeight.Bold)
                                val participantCount = c.optInt("participants", c.optInt("contestants"))
                                Text("$participantCount participants · ${c.optInt("votes")} valid votes",
                                    color = Color(0xFF8BCBFF), fontSize = 12.sp)
                                val eligibility = c.optString("eligibility_label").ifBlank {
                                    if (c.optString("competition_scope") == "campus" &&
                                        c.optString("university").isNotBlank())
                                        "Students at " + c.optString("university")
                                    else if (c.optString("competition_scope") == "campus")
                                        "Campus competition" else "Open competition"
                                }
                                Text(eligibility, color = Color(0xFFBDDFFF), fontSize = 11.sp)
                                Text(
                                    when (status) {
                                        "completed" -> "View results →"
                                        "voting" -> "Vote now →"
                                        "registration" -> "Apply →"
                                        else -> "View contest →"
                                    }, color = Color(0xFF8BCBFF), fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
            if (topicsDialogOpen) {
                AlertDialog(
                    onDismissRequest = { topicsDialogOpen = false },
                    title = { Text("Explore contest topics") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                topicQuery, { topicQuery = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("Search 100+ topics") }
                            )
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                val safeTopics = topics.filter { topic ->
                                    topic.optString("id").trim().isNotEmpty() &&
                                        (topic.optString("name").contains(topicQuery, true) ||
                                            topic.optString("category").contains(topicQuery, true))
                                }.distinctBy { it.optString("id").trim() }
                                items(safeTopics, key = { "topic:${it.optString("id").trim()}" }) { topic ->
                                    TextButton(
                                        onClick = {
                                            selectedTopic = topic.optString("id")
                                            topicsDialogOpen = false
                                        }
                                    ) {
                                        Column(Modifier.fillMaxWidth()) {
                                            Text(topic.optString("name"), fontWeight = FontWeight.SemiBold)
                                            Text(
                                                "${topic.optInt("contests_total")} contests · " +
                                                    "${topic.optInt("participants")} participants · " +
                                                    "${topic.optInt("followers")} following",
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { topicsDialogOpen = false }) { Text("Close") }
                    }
                )
            }
        } else {
            val d = detail
            if (d == null) {
                if (detailError != null) {
                    Text(detailError.orEmpty(), color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = { revision++ }) { Text("Retry contest") }
                } else CircularProgressIndicator()
            } else {
                val c = d.optJSONObject("contest") ?: JSONObject()
                val status = c.optString("status")
                val own = d.optString("my_entry_id", "").takeUnless { it == "null" }.orEmpty()
                val voted = d.optString("my_vote_entry_id", "").takeUnless { it == "null" }.orEmpty()
                val leaders = d.optJSONArray("leaderboard")?.rows().orEmpty()
                val winners = d.optJSONArray("winners")?.rows().orEmpty()
                LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        Text(c.optString("title"), style = MaterialTheme.typography.headlineSmall)
                        Text(BlinkContestPolicy.statusLabel(status))
                        if (status == "cancelled") {
                            Text(
                                "This contest was cancelled after publication. Applications and voting are closed; no prizes will be awarded.",
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        Text(c.optString("description"))
                        Text("1st " + prize(c.optInt("prize_first")) +
                            " · 2nd " + prize(c.optInt("prize_second")) +
                            " · 3rd " + prize(c.optInt("prize_third")), fontWeight = FontWeight.Bold)
                        Text("Voting and entries end: " + dt(c.optString("end_at").ifBlank {
                            c.optString("voting_closes_at")
                        }))
                        Text("Results announced: " + dt(c.optString("results_at")))
                        if (c.optString("rules").isNotBlank()) Text("Rules: " + c.optString("rules"))
                        if (status == "completed") {
                            Text("Official winners",style=MaterialTheme.typography.titleLarge)
                            if (winners.isEmpty()) Text("No prize winners were recorded.")
                            winners.forEach { winner ->
                                Surface(color = Color(0xFF0B1626),
                                    shape = RoundedCornerShape(12.dp)) {
                                    Row(Modifier.padding(12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Text(when (winner.optInt("place")) {
                                            1 -> "🥇"; 2 -> "🥈"; else -> "🥉" }, fontSize = 25.sp)
                                        DesktopContestAvatar(winner.optString("avatar_url"),
                                            winner.optString("username"), 42.dp)
                                        Column {
                                            Text("@" + winner.optString("username"),
                                                color = Color.White, fontWeight = FontWeight.Bold)
                                            Text(prize(winner.optInt("prize_amount")),
                                                color = Color(0xFF8BCBFF))
                                            Text("Claim: " + winner.optString("claim_status", "claim_required")
                                                .replace('_',' ').replaceFirstChar { it.uppercase() },
                                                color = Color(0xFFB7C7DA), fontSize = 11.sp)
                                            Text("Transfer: " + winner.optString("payment_status"),
                                                color = Color(0xFFB7C7DA), fontSize = 11.sp)
                                        }
                                    }
                                }
                                val ownPrize = myPrizeClaims.firstOrNull {
                                    it.optString("contest_id") == c.optString("id") &&
                                        it.optInt("place") == winner.optInt("place")
                                }
                                if (ownPrize != null) {
                                    ElevatedCard(Modifier.fillMaxWidth()) {
                                        Column(Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text("Your BLINK prize", fontWeight = FontWeight.Bold)
                                            Text(prize(ownPrize.optInt("amount_ngn")) +
                                                " · " + ownPrize.optString("claim_status")
                                                .replace('_',' ').replaceFirstChar { it.uppercase() })
                                            Text("Submit bank details only through this secure claim form. They are never sent in ordinary chat.",
                                                style = MaterialTheme.typography.bodySmall)
                                            if (ownPrize.optString("claim_status") in listOf("claim_required","failed")) {
                                                Button(onClick = { claimPrize = ownPrize }) { Text("Claim your prize") }
                                            } else {
                                                Text("Transfer: " + ownPrize.optString("payment_status"),
                                                    color = MaterialTheme.colorScheme.primary)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Text("Your rank: " + if (d.isNull("my_rank")) "Not ranked yet"
                            else "#" + d.optInt("my_rank") +
                                DesktopContestRankMovement.label(d,"my_rank_delta"))
                        if (own.isNotBlank()) {
                            val current = d.optString("my_entry_status")
                            Text("Your application: " + current)
                            if (current == "rejected" || current == "disqualified") {
                                Text("Check Notifications for the moderator's reason.",
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall)
                                appeal?.let { record ->
                                    Text("Appeal: " + record.optString("status"))
                                    val decision = record.optString("decision_reason")
                                        .takeUnless { it == "null" }.orEmpty()
                                    if (decision.isNotBlank()) Text("Decision: " + decision)
                                }
                                if (appealError.isNotBlank()) {
                                    Text(appealError, color = MaterialTheme.colorScheme.error)
                                    TextButton(onClick = { revision++ }) { Text("Retry appeal status") }
                                }
                                if (appeal == null && status !in listOf("cancelled", "completed", "review")) {
                                    OutlinedTextField(
                                        value = appealReason,
                                        onValueChange = { appealReason = it.take(1000) },
                                        label = { Text("Explain why your application should be reconsidered") },
                                        minLines = 3, modifier = Modifier.fillMaxWidth()
                                    )
                                    Button(
                                        enabled = !busy && !appealBusy && appealReason.trim().length in 20..1000,
                                        onClick = {
                                            appealBusy = true
                                            scope.launch {
                                                runCatching { api.contestSubmitAppeal(own, appealReason) }
                                                    .onSuccess {
                                                        appeal = it
                                                        appealReason = ""
                                                        message = "Appeal submitted for admin review."
                                                    }.onFailure {
                                                        appealError = it.message ?: "Appeal failed."
                                                    }
                                                appealBusy = false
                                            }
                                        }) { Text("Submit one appeal") }
                                }
                            }
                        }
                        if (voted.isNotBlank()) Text("You've already used your free vote.")
                    }
                    if (status in setOf("registration", "voting") && own.isBlank()) item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(statement, { statement = it.take(500) },
                                label = { Text("Why should people vote for you?") },
                                modifier = Modifier.fillMaxWidth())
                            Text(
                                if (mediaUrl.isBlank()) "No private entry media uploaded yet."
                                else "Private photo or video uploaded and ready to submit.",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text("Contestant media stays private until approved. Choose a file and upload it before applying.", style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(enabled = !busy, onClick = {
                                scope.launch {
                                    entryFile = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        var picked: java.io.File? = null
                                        javax.swing.SwingUtilities.invokeAndWait {
                                            val chooser = javax.swing.JFileChooser().apply {
                                                fileFilter = javax.swing.filechooser.FileNameExtensionFilter("Contest photo or video", "jpg", "jpeg", "png", "webp", "mp4")
                                                isAcceptAllFileFilterUsed = false
                                            }
                                            if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) picked = chooser.selectedFile
                                        }
                                        picked
                                    }
                                }
                            }) { Text("Choose photo or video") }
                            entryFile?.let { file ->
                                Text(file.name)
                                OutlinedButton(enabled = !busy, onClick = {
                                    busy = true
                                    scope.launch {
                                        try {
                                            mediaUrl = api.uploadContestMedia(file)
                                            message = "Private media uploaded. Submit your application to finish."
                                            entryFile = null
                                        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                                        catch (failure: Exception) { message = failure.message ?: "Media upload failed. Try again." }
                                        finally { busy = false }
                                    }
                                }) { Text("Upload public preview") }
                            }
                            Button(enabled = !busy && BlinkContestPolicy.canApplyDuringWindow(
                                status, statement, false, mediaUrl
                            ), onClick = {
                                busy = true
                                scope.launch {
                                    runCatching { api.contestApply(c.optString("id"), statement, mediaUrl) }
                                        .onSuccess { message = "Application submitted."; revision++ }
                                        .onFailure { message = it.message.orEmpty() }
                                    busy = false
                                }
                            }) { Text("Apply for free") }
                        }
                    }
                    if (ownCandidate != null && leaders.none { it.optString("id") == own }) item {
                        ElevatedCard(Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Your position: #" + ownCandidate!!.optInt("rank"),
                                    modifier = Modifier.weight(1f))
                                OutlinedButton(onClick = { sharingCandidate = ownCandidate }) {
                                    Text("Share my flyer")
                                }
                            }
                        }
                    }
                    if (leaders.isNotEmpty()) item {
                        Text("Top three leaders", style = MaterialTheme.typography.titleLarge)
                        Row(Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Bottom) {
                            listOf(1, 0, 2).forEach { index ->
                                val entry = leaders.getOrNull(index)
                                if (entry == null) Spacer(Modifier.weight(1f))
                                else {
                                    Column(
                                        Modifier.weight(1f).height(
                                            if (index == 0) 140.dp else 165.dp
                                        ).clip(RoundedCornerShape(14.dp))
                                            .background(Color(0xFF102843)).padding(10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.SpaceEvenly
                                    ) {
                                        Text(when(entry.optInt("rank")) {
                                            1 -> "🥇"; 2 -> "🥈"; else -> "🥉" })
                                        DesktopContestAvatar(entry.optString("avatar_url"),
                                            entry.optString("username"), 48.dp)
                                        Text("@" + entry.optString("username"),
                                            color = Color.White, maxLines = 1)
                                        Text(entry.optInt("votes").toString() + " votes" + DesktopContestRankMovement.label(entry),
                                            color = Color(0xFF9ACFFF), fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                    item {
                        OutlinedButton(onClick = { searchOpen = !searchOpen },
                            modifier = Modifier.fillMaxWidth()) {
                            Text(if (searchOpen) "Hide contestant directory"
                                else "Find contestants beyond the Top 20")
                        }
                    }
                    if (searchOpen) {
                        item {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it.take(60); searchOffset = 0 },
                                label = { Text("Search name or username") },
                                singleLine = true, modifier = Modifier.fillMaxWidth()
                            )
                            Text("Leave blank to browse all approved contestants.",
                                style = MaterialTheme.typography.bodySmall)
                            if (searchQuery.trim().length == 1) {
                                Text("Enter at least two characters, or clear to browse.",
                                    color = MaterialTheme.colorScheme.error)
                            } else if (searchBusy) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            } else {
                                Text("$searchTotal approved results")
                            }
                            if (searchError.isNotEmpty()) {
                                Text(searchError, color = MaterialTheme.colorScheme.error)
                                TextButton(onClick = { revision++ }) { Text("Retry search") }
                            }
                        }
                        val safeSearchResults = searchResults
                            .filter { it.optString("id").trim().isNotEmpty() }
                            .distinctBy { it.optString("id").trim() }
                        items(safeSearchResults, key = { "directory:${it.optString("id").trim()}" }) { candidate ->
                            ElevatedCard {
                                Row(Modifier.fillMaxWidth().padding(12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text("#" + candidate.optInt("rank"),
                                        fontWeight = FontWeight.Bold)
                                    DesktopContestAvatar(candidate.optString("avatar_url"),
                                        candidate.optString("username"), 42.dp)
                                    Column(Modifier.weight(1f)) {
                                        Text("@" + candidate.optString("username"),
                                            fontWeight = FontWeight.SemiBold)
                                        Text(candidate.optInt("votes").toString() + " votes",
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                    OutlinedButton(onClick = {
                                        scope.launch {
                                            runCatching { api.contestCandidate(c.optString("id"), candidate.optString("id")) }
                                                .onSuccess { sharingCandidate = it }
                                                .onFailure { message = it.message.orEmpty() }
                                        }
                                    }) { Text("Share") }
                                    Button(enabled = !busy && BlinkContestPolicy.canVote(
                                        status, voted, own, candidate.optString("id")),
                                        onClick = {
                                            busy = true
                                            scope.launch {
                                                runCatching { api.contestVote(c.optString("id"), candidate.optString("id")) }
                                                    .onSuccess {
                                                        message = if (it.optString("vote_status") == "under_review")
                                                            "Free vote received; pending integrity review."
                                                        else "Your free vote was counted."
                                                        revision++
                                                    }
                                                    .onFailure { message = it.message.orEmpty() }
                                                busy = false
                                            }
                                        }) { Text("Vote") }
                                }
                            }
                        }
                        if (!searchBusy && searchError.isEmpty() && searchResults.isEmpty() &&
                            searchQuery.trim().length != 1) item {
                            Text("No approved contestants found.")
                        }
                        if (searchTotal > 20) item {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                OutlinedButton(enabled = !searchBusy && searchOffset > 0,
                                    onClick = { searchOffset = (searchOffset - 20).coerceAtLeast(0) }) {
                                    Text("Previous")
                                }
                                Text("Page " + (searchOffset / 20 + 1),
                                    modifier = Modifier.weight(1f))
                                OutlinedButton(
                                    enabled = !searchBusy && searchOffset + 20 < searchTotal &&
                                        searchOffset < 10000,
                                    onClick = { searchOffset += 20 }) { Text("Next") }
                            }
                        }
                    }
                    item { Text("Top 20 · " + d.optInt("total_ranked") + " ranked contestants",
                        style = MaterialTheme.typography.titleLarge) }
                    if (leaders.isEmpty()) item { Text("No approved contestants yet.") }
                    val safeLeaders = leaders
                        .filter { it.optString("id").trim().isNotEmpty() }
                        .distinctBy { it.optString("id").trim() }
                    items(safeLeaders, key = { "leaderboard:${it.optString("id").trim()}" }) { entry ->
                        ElevatedCard {
                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("#" + entry.optInt("rank"), fontWeight = FontWeight.Bold)
                                Spacer(Modifier.width(10.dp))
                                DesktopContestAvatar(entry.optString("avatar_url"),
                                    entry.optString("username"), 42.dp)
                                Spacer(Modifier.width(10.dp))
                                Text("@" + entry.optString("username"),
                                    modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                                Text(entry.optInt("votes").toString() + " votes")
                                Spacer(Modifier.width(16.dp))
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        runCatching { api.contestCandidate(c.optString("id"), entry.optString("id")) }
                                            .onSuccess { sharingCandidate = it }
                                            .onFailure { message = it.message.orEmpty() }
                                    }
                                }) { Text("Share") }
                                Spacer(Modifier.width(10.dp))
                                Button(enabled = !busy && BlinkContestPolicy.canVote(
                                    status, voted, own, entry.optString("id")), onClick = {
                                    busy = true
                                    scope.launch {
                                        runCatching { api.contestVote(c.optString("id"), entry.optString("id")) }
                                            .onSuccess {
                                                message = if (it.optString("vote_status") == "under_review")
                                                    "Free vote received; pending integrity review."
                                                else "Your free vote was counted."
                                                revision++
                                            }
                                            .onFailure { message = it.message.orEmpty() }
                                        busy = false
                                    }
                                }) { Text("Vote") }
                            }
                            Text(entry.optString("statement"), modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                        }
                    }
                }
            }
        }
    }
    if (payoutInboxOpen) {
        AlertDialog(
            onDismissRequest = { payoutInboxOpen = false },
            title = { Text("BLINK Payouts · Official") },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Private system messages for your contest prizes. BLINK never requests bank details in an ordinary DM.",
                        style = MaterialTheme.typography.bodySmall)
                    if (payoutMessages.isEmpty()) Text("No payout messages yet.")
                    payoutMessages.forEach { note ->
                        ElevatedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text("BLINK Payouts · OFFICIAL",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelSmall)
                                Text(note.optString("title"), fontWeight = FontWeight.SemiBold)
                                Text(note.optString("body"))
                                val prizeId = note.optString("prize_id")
                                val ownPrize = myPrizeClaims.firstOrNull {
                                    it.optString("prize_id") == prizeId
                                }
                                if (ownPrize != null &&
                                    ownPrize.optString("claim_status") in listOf("claim_required","failed")) {
                                    Button(onClick = {
                                        payoutInboxOpen = false
                                        claimPrize = ownPrize
                                    }) { Text("Claim your prize") }
                                } else if (ownPrize != null) {
                                    Text("Transfer status: " + ownPrize.optString("payment_status"),
                                        color = MaterialTheme.colorScheme.primary)
                                }
                                if (note.isNull("read_at")) {
                                    TextButton(onClick = {
                                        scope.launch {
                                            runCatching { api.markContestPayoutMessageRead(note.optString("id")) }
                                            revision++
                                        }
                                    }) { Text("Mark as read") }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { payoutInboxOpen = false }) { Text("Close") }
            }
        )
    }

    claimPrize?.let { prizeRow ->
        AlertDialog(
            onDismissRequest = { if (!claimBusy) claimPrize = null },
            title = { Text("Claim your BLINK prize") },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(prizeRow.optString("contest_title") + " · Place #" + prizeRow.optInt("place"),
                        fontWeight = FontWeight.SemiBold)
                    Text(prize(prizeRow.optInt("amount_ngn")), fontWeight = FontWeight.Bold)
                    Text("Choose your bank and enter your own 10-digit account number.")
                    OutlinedTextField(
                        value = claimBankQuery,
                        onValueChange = { claimBankQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Search Nigerian banks") },
                        singleLine = true,
                        enabled = !claimBusy
                    )
                    if (claimBankCode.isNotBlank()) {
                        Text("Selected: $claimBankName")
                    } else {
                        Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
                            payoutBanks.filter {
                                it.optString("name").contains(claimBankQuery, true)
                            }.take(12).forEach { bank ->
                                TextButton(onClick = {
                                    claimBankCode = bank.optString("code")
                                    claimBankName = bank.optString("name")
                                    claimBankQuery = claimBankName
                                }) {
                                    Text(bank.optString("name"))
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = claimAccountNumber,
                        onValueChange = {
                            claimAccountNumber = it.filter(Char::isDigit).take(10)
                            claimResolvedName = ""
                            claimConfirmedName = ""
                            claimMaskedAccount = ""
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("10-digit account number") },
                        singleLine = true,
                        enabled = !claimBusy
                    )
                    if (claimResolvedName.isNotBlank()) {
                        Text("Paystack verified account name", fontWeight = FontWeight.SemiBold)
                        Text(claimResolvedName)
                        Text("Receiving account: $claimMaskedAccount · $claimBankName")
                        OutlinedTextField(
                            value = claimConfirmedName,
                            onValueChange = { claimConfirmedName = it.take(120) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Type the account name to confirm") },
                            singleLine = true,
                            enabled = !claimBusy
                        )
                    }
                    if (claimError.isNotBlank()) Text(claimError, color = MaterialTheme.colorScheme.error)
                    Text("The full account number is sent to Paystack for verification only. BLINK stores only the Paystack recipient code and masked account; the full number is not saved or sent in messages.",
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                if (claimResolvedName.isBlank()) {
                    Button(
                        enabled = !claimBusy && claimBankCode.isNotBlank() && claimAccountNumber.length == 10,
                        onClick = {
                            claimBusy = true
                            claimError = ""
                            scope.launch {
                                runCatching {
                                    api.resolveContestPrizeAccount(
                                        prizeRow.optString("prize_id"), claimBankCode, claimAccountNumber
                                    )
                                }.onSuccess {
                                    claimResolvedName = it.optString("account_name")
                                    claimMaskedAccount = it.optString("masked_account")
                                    claimConfirmedName = ""
                                }.onFailure { claimError = it.message ?: "Paystack could not verify this account." }
                                claimBusy = false
                            }
                        }
                    ) { Text(if (claimBusy) "Verifying…" else "Verify account") }
                } else {
                    Button(
                        enabled = !claimBusy && claimConfirmedName.isNotBlank(),
                        onClick = {
                            claimBusy = true
                            claimError = ""
                            scope.launch {
                                runCatching {
                                    api.submitContestPrizeClaim(
                                        prizeRow.optString("prize_id"), claimBankCode,
                                        claimAccountNumber, claimConfirmedName
                                    )
                                }.onSuccess {
                                    message = "Prize claim verified. Awaiting BLINK Finance approval."
                                    claimPrize = null
                                    revision++
                                }.onFailure { claimError = it.message ?: "Unable to submit prize claim." }
                                claimBusy = false
                            }
                        }
                    ) { Text(if (claimBusy) "Submitting…" else "Confirm and submit") }
                }
            },
            dismissButton = {
                TextButton(enabled = !claimBusy, onClick = { claimPrize = null }) { Text("Cancel") }
            }
        )
    }

    sharingCandidate?.let { candidate ->
        BlinkDesktopContestShareDialog(
            candidate, onDismiss = { sharingCandidate = null },
            onShareRecorded = { channel ->
                scope.launch {
                    runCatching {
                        api.contestRecordShare(candidate.optString("contest_id"),
                            candidate.optString("id"), channel)
                    }
                }
            }
        )
    }
    participantProfile?.let { profile ->
        val person = profile.optJSONObject("participant") ?: JSONObject()
        val history = profile.optJSONArray("history")?.rows().orEmpty()
        AlertDialog(
            onDismissRequest = { selectedParticipant = null; participantProfile = null },
            title = { Text("Contest profile · @" + person.optString("username")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(person.optString("university"))
                    Text("${profile.optInt("contests_entered")} contests · ${profile.optInt("wins")} wins")
                    Text("${profile.optLong("total_votes")} career votes")
                    Text("Prizes won: ${prize(profile.optInt("prizes_won_ngn"))}")
                    history.take(10).forEach { item ->
                        Text("${item.optString("contest_title")} · ${item.optInt("votes")} votes · ${item.optString("status")}")
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selectedParticipant = null; participantProfile = null }) { Text("Close") } }
        )
    }
}

@Composable
fun BlinkDesktopContestAdminScreen(state: DesktopAppState) {
    val api = remember(state.client) { DesktopRpcActions(state.client) }
    val scope = rememberCoroutineScope()
    var contests by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var topics by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var topicsLoading by remember { mutableStateOf(false) }
    var topicLoadError by remember { mutableStateOf<String?>(null) }
    var topicId by remember { mutableStateOf("") }
    var topicMenu by remember { mutableStateOf(false) }
    var scopeType by remember { mutableStateOf("campus") }
    var university by remember { mutableStateOf("") }
    var season by remember { mutableStateOf("") }
    var customTopicName by remember { mutableStateOf("") }
    var customTopicCategory by remember { mutableStateOf("") }
    var customTopicDescription by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var appeals by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var cleanupPreview by remember { mutableStateOf<JSONObject?>(null) }
    var cleanupAuditBusy by remember { mutableStateOf(false) }
    var appealReviewReason by remember { mutableStateOf("") }
    var appealReviewError by remember { mutableStateOf("") }
    var inspectId by remember { mutableStateOf<String?>(null) }
    var insights by remember { mutableStateOf<JSONObject?>(null) }
    var reviewNote by remember { mutableStateOf("") }
    var applicationReviewReason by remember { mutableStateOf("") }
    var historyEntry by remember { mutableStateOf<String?>(null) }
    var historyUsername by remember { mutableStateOf("") }
    var historyRows by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var historyTotal by remember { mutableIntStateOf(0) }
    var historyBusy by remember { mutableStateOf(false) }
    var historyError by remember { mutableStateOf("") }
    var previewEntryMedia by remember { mutableStateOf<String?>(null) }
    var paymentReference by remember { mutableStateOf("") }
    var paymentNote by remember { mutableStateOf("") }
    var payoutRows by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var payoutFinanceAccess by remember { mutableStateOf(false) }
    var payoutApprovalReason by remember { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var rules by remember { mutableStateOf("") }
    var contestStart by remember { mutableStateOf("") }
    var contestEnd by remember { mutableStateOf("") }
    var results by remember { mutableStateOf("") }
    var first by remember { mutableStateOf("0") }
    var second by remember { mutableStateOf("0") }
    var third by remember { mutableStateOf("0") }

    LaunchedEffect(revision) {
        topicsLoading = true
        topicLoadError = null
        runCatching { api.contestTopicDirectory() }
            .onSuccess { topics = it.rows() }
            .onFailure { topicLoadError = it.message ?: "Contest topics could not be loaded." }
        topicsLoading = false
        runCatching { api.adminContestList() }.onSuccess { contests = it.rows() }
            .onFailure { message = it.message.orEmpty() }
    }
    LaunchedEffect(inspectId) { historyEntry = null }
    LaunchedEffect(historyEntry, revision) {
        historyRows = emptyList()
        historyTotal = 0
        historyError = ""
        val id = historyEntry
        if (id != null) {
            historyBusy = true
            runCatching { api.adminContestEntryHistory(id) }
                .onSuccess {
                    historyRows = it.optJSONArray("history")?.rows().orEmpty()
                    historyTotal = it.optInt("total")
                }
                .onFailure { historyError = it.message ?: "Review history unavailable." }
            historyBusy = false
        }
    }
    LaunchedEffect(inspectId, revision) {
        entries = emptyList()
        appeals = emptyList()
        insights = null
        payoutRows = emptyList()
        payoutFinanceAccess = false
        inspectId?.let { id ->
            runCatching { api.adminContestAppeals(id) }
                .onSuccess { appeals = it.rows(); appealReviewError = "" }
                .onFailure { appealReviewError = it.message ?: "Could not load appeals." }
            runCatching { api.adminContestEntries(id) }.onSuccess { entries = it.rows() }
                .onFailure { message = it.message.orEmpty() }
            runCatching { api.adminContestInsights(id) }.onSuccess { insights = it }
                .onFailure { message = it.message.orEmpty() }
            runCatching { api.adminContestPayouts() }
                .onSuccess { payoutRows = it.rows(); payoutFinanceAccess = true }
                .onFailure { payoutRows = emptyList(); payoutFinanceAccess = false }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Contest administration", style = MaterialTheme.typography.headlineMedium)
        Text("Free entry and free voting. Enter ISO dates with timezone, e.g. 2026-11-01T09:00:00+01:00")
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
        Text("Create a contest", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(title, { title = it }, label = { Text("Title") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(description, { description = it }, label = { Text("Description") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(rules, { rules = it }, label = { Text("Rules and eligibility") }, modifier = Modifier.fillMaxWidth())
        Box {
            OutlinedButton(enabled = !topicsLoading && topicLoadError == null && topics.isNotEmpty(),
                onClick = { topicMenu = true }, modifier = Modifier.fillMaxWidth()) {
                Text(topics.firstOrNull { it.optString("id") == topicId }?.optString("name") ?: "Select contest topic")
            }
            DropdownMenu(expanded = topicMenu, onDismissRequest = { topicMenu = false }) {
                topics.forEach { topic ->
                    DropdownMenuItem(text = { Text(topic.optString("name")) }, onClick = {
                        topicId = topic.optString("id"); topicMenu = false
                    })
                }
            }
        }
        if (topicsLoading) CircularProgressIndicator()
        topicLoadError?.let { Text("Topics unavailable: $it. Refresh before creating a contest.",
            color = MaterialTheme.colorScheme.error) }
        if (!topicsLoading && topicLoadError == null && topics.isEmpty()) Text(
            "No contest topics are available. Add a topic to the library first.", color = MaterialTheme.colorScheme.error)
        if (topicId.isBlank() && !topicsLoading && topicLoadError == null) Text(
            "Select a contest topic before saving.", color = MaterialTheme.colorScheme.error)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = scopeType == "campus", onClick = { scopeType = "campus" }, label = { Text("Campus") })
            FilterChip(selected = scopeType == "nationwide", onClick = { scopeType = "nationwide"; university = "" },
                label = { Text("Nationwide") })
        }
        if (scopeType == "campus") OutlinedTextField(university, { university = it },
            label = { Text("University (required)") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(season, { season = it }, label = { Text("Season (optional)") }, modifier = Modifier.fillMaxWidth())
        Text("Add a custom topic", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(customTopicName, { customTopicName = it }, label = { Text("Topic name") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(customTopicCategory, { customTopicCategory = it }, label = { Text("Topic category") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(customTopicDescription, { customTopicDescription = it }, label = { Text("Description") }, modifier = Modifier.fillMaxWidth())
        OutlinedButton(enabled = !busy && customTopicName.trim().length >= 3 &&
            customTopicCategory.trim().length >= 2, onClick = {
            busy = true
            scope.launch {
                runCatching { api.adminContestSaveTopic(JSONObject().put("name", customTopicName.trim())
                    .put("category", customTopicCategory.trim()).put("description", customTopicDescription.trim())) }
                    .onSuccess {
                        topicId = it.optString("id")
                        customTopicName = ""; customTopicCategory = ""; customTopicDescription = ""
                        message = "Topic added to the public directory."
                        revision++
                    }.onFailure { message = it.message ?: "Unable to add topic." }
                busy = false
            }
        }) { Text("Add topic") }
        listOf(
            "Contest start" to contestStart, "Contest end" to contestEnd,
            "Results announcement" to results
        ).forEach { (label, value) ->
            OutlinedTextField(value, {
                when(label) {
                    "Contest start" -> contestStart = it
                    "Contest end" -> contestEnd = it
                    else -> results = it
                }
            }, label = { Text(label) }, modifier = Modifier.fillMaxWidth())
        }
        val timingError = BlinkContestDraftValidator.error(
            title, listOf(contestStart, contestEnd, results), listOf(first, second, third),
            "", "", false
        )
        if (timingError != null) Text(timingError, color = MaterialTheme.colorScheme.error)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(first, { first = it }, label = { Text("1st prize ₦") }, modifier = Modifier.weight(1f))
            OutlinedTextField(second, { second = it }, label = { Text("2nd prize ₦") }, modifier = Modifier.weight(1f))
            OutlinedTextField(third, { third = it }, label = { Text("3rd prize ₦") }, modifier = Modifier.weight(1f))
        }
        Button(enabled = !busy && timingError == null && topicId.isNotBlank() &&
            !topicsLoading && topicLoadError == null &&
            (scopeType != "campus" || university.isNotBlank()), onClick = {
            busy = true
            val data = JSONObject().put("title", title).put("description", description)
                .put("rules", rules).put("category", topics.firstOrNull { it.optString("id") == topicId }?.optString("category") ?: "General")
                .put("topic_id", if (topicId.isBlank()) JSONObject.NULL else topicId)
                .put("competition_scope", scopeType).put("university", university.trim())
                .put("season", season.trim())
                .put("start_at", contestStart).put("end_at", contestEnd)
                .put("results_at", results).put("prize_first", first.toIntOrNull() ?: 0)
                .put("prize_second", second.toIntOrNull() ?: 0)
                .put("prize_third", third.toIntOrNull() ?: 0)
                .put("auto_approve", false)
            scope.launch {
                runCatching { api.adminContestSave(data) }
                    .onSuccess { message = "Contest draft saved."; revision++ }
                    .onFailure { message = it.message.orEmpty() }
                busy = false
            }
        }) { Text("Save draft") }
        HorizontalDivider()
        HorizontalDivider()
        Text("Private media maintenance", style = MaterialTheme.typography.titleLarge)
        Text("Read-only audit of unreferenced uploads older than 72 hours. Nothing is deleted.",
            style = MaterialTheme.typography.bodySmall)
        OutlinedButton(enabled = !cleanupAuditBusy, onClick = {
            cleanupAuditBusy = true
            scope.launch {
                runCatching { api.adminContestOrphanMedia() }
                    .onSuccess { cleanupPreview = it }
                    .onFailure { message = it.message ?: "Media audit failed." }
                cleanupAuditBusy = false
            }
        }) { Text(if (cleanupAuditBusy) "Checking…" else "Inspect unreferenced media") }
        cleanupPreview?.let { report ->
            val candidates = report.optJSONArray("objects")?.rows().orEmpty()
            Text(candidates.size.toString() + " candidate upload(s) in first 50 examined")
            candidates.forEach { candidate ->
                Text(candidate.optString("path") + " · " +
                    candidate.optString("created_at").take(10),
                    style = MaterialTheme.typography.bodySmall)
            }
            Text("Deletion is disabled until verified storage cleanup is available.",
                style = MaterialTheme.typography.bodySmall)
        }
        Text("Manage contests", style = MaterialTheme.typography.titleLarge)
        contests.forEach { contest ->
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(contest.optString("title") + " · " + contest.optString("status"))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { inspectId = contest.optString("id") }) { Text("Applications") }
                        val action = when(contest.optString("status")) {
                            "draft" -> "publish"
                            "published" -> "pause"
                            "paused" -> "resume"
                            else -> ""
                        }
                        if (action.isNotBlank()) TextButton(enabled = !busy, onClick = {
                            busy = true
                            scope.launch {
                                runCatching { api.adminContestAction(contest.optString("id"), action) }
                                    .onSuccess { message = "Contest updated."; revision++ }
                                    .onFailure { message = it.message.orEmpty() }
                                busy = false
                            }
                        }) { Text(action.replaceFirstChar { it.uppercase() }) }
                        if (contest.optString("status") in listOf("published", "paused")) {
                            TextButton(enabled = !busy, onClick = {
                                busy = true
                                scope.launch {
                                    runCatching { api.adminContestFinalize(contest.optString("id")) }
                                        .onSuccess { message = "Final results confirmed."; revision++ }
                                        .onFailure { message = it.message.orEmpty() }
                                    busy = false
                                }
                            }) { Text("Finalize") }
                        }
                    }
                }
            }
        }
        if (inspectId != null) {
            Text("Growth and fraud monitoring",style=MaterialTheme.typography.titleLarge)
            val stat = insights
            if (stat != null) {
                Text("Shares: " + stat.optInt("shares") + " · Unique sharers: " +
                    stat.optInt("unique_sharers"))
                Text("Counted votes: " + stat.optInt("counted_votes") +
                    " · Under review: " + stat.optInt("review_votes") +
                    " · Invalidated: " + stat.optInt("rejected_votes"))
            }
            Text("Share totals represent authenticated share actions, not page visits.",
                style=MaterialTheme.typography.bodySmall)
            Text("Vote integrity review",style=MaterialTheme.typography.titleMedium)
            OutlinedTextField(reviewNote,{reviewNote=it.take(300)},
                label={Text("Reason for approving/invalidating (8+ characters)")},
                modifier=Modifier.fillMaxWidth())
            insights?.optJSONArray("review_queue")?.rows().orEmpty().forEach { vote ->
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Vote " + vote.optString("id").take(8) + " · " +
                            vote.optString("reason"))
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            listOf("approve","invalidate").forEach { action ->
                                TextButton(enabled=!busy && reviewNote.trim().length>=8,onClick={
                                    busy=true
                                    scope.launch {
                                        runCatching {
                                            api.adminContestVoteReview(vote.optString("id"),action,reviewNote)
                                        }.onSuccess { message="Vote reviewed.";revision++ }
                                            .onFailure { message=it.message.orEmpty() }
                                        busy=false
                                    }
                                }) { Text(action) }
                            }
                        }
                    }
                }
            }
            Text("BLINK Payouts · Finance queue", style = MaterialTheme.typography.titleLarge)
            if (!payoutFinanceAccess) {
                Text("Requires the separate contest_payouts Finance permission. General contest-admin access does not grant payout rights.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val contestPrizes = insights?.optJSONArray("prizes")?.rows().orEmpty()
                val contestClaims = payoutRows.filter { it.optString("contest_id") == inspectId }
                val claimPrizeIds = payoutRows.map { it.optString("prize_id") }.toSet()
                val pendingClaims = contestPrizes.count {
                    it.optString("payment_status") !in listOf("paid", "processing") &&
                        it.optString("id") !in claimPrizeIds
                }
                Text(
                    "Pending claims: $pendingClaims · Verified: ${contestClaims.count { it.optString("claim_status") in listOf("verified", "approved") }} · " +
                        "Processing: ${contestClaims.count { it.optString("claim_status") in listOf("submitted", "processing") }} · " +
                        "Failed: ${contestClaims.count { it.optString("claim_status") == "failed" }} · " +
                        "Paid: ${contestClaims.count { it.optString("claim_status") == "paid" }}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text("Beneficiary details are masked. The full account number is never shown to Finance or stored by BLINK.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    payoutApprovalReason,
                    { payoutApprovalReason = it.take(300) },
                    label = { Text("Finance approval reason (8–300 characters)") },
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Automatic transfers are off by default until Paystack test-mode and Finance acceptance checks pass.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
                payoutRows.filter { it.optString("contest_id") == inspectId }.forEach { row ->
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Place #${row.optInt("place")} · @${row.optString("username")}",
                                fontWeight = FontWeight.Bold)
                            Text(prize(row.optInt("amount_ngn")) + " · " +
                                row.optString("payment_status"))
                            Text(
                                row.optString("account_name") + " · " +
                                    row.optString("bank_name") + " · " +
                                    row.optString("masked_account"),
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text("Claim: " + row.optString("claim_status") +
                                " · Transfer: " + row.optString("payment_status"),
                                color = MaterialTheme.colorScheme.primary)
                            when (row.optString("claim_status")) {
                                "verified", "failed" -> Button(
                                    enabled = !busy && payoutApprovalReason.trim().length >= 8,
                                    onClick = {
                                        busy = true
                                        scope.launch {
                                            runCatching {
                                                api.adminApproveContestPayout(
                                                    row.optString("prize_id"), payoutApprovalReason
                                                )
                                            }.onSuccess {
                                                payoutApprovalReason = ""
                                                message = "Winner payout approved by Finance."
                                                revision++
                                            }.onFailure { message = it.message ?: "Finance approval failed." }
                                            busy = false
                                        }
                                    }
                                ) { Text("Approve payout") }
                                "approved" -> Button(
                                    enabled = !busy,
                                    onClick = {
                                        busy = true
                                        scope.launch {
                                            runCatching { api.adminExecuteContestPayout(row.optString("prize_id")) }
                                                .onSuccess {
                                                    message = "Paystack accepted the transfer request for processing."
                                                    revision++
                                                }.onFailure { message = it.message ?: "Transfer was not submitted." }
                                            busy = false
                                        }
                                    }
                                ) { Text("Execute transfer") }
                                "submitted", "processing" -> OutlinedButton(
                                    enabled = !busy,
                                    onClick = {
                                        busy = true
                                        scope.launch {
                                            runCatching { api.adminReconcileContestPayout(row.optString("prize_id")) }
                                                .onSuccess {
                                                    message = "Provider transfer status reconciled."
                                                    revision++
                                                }.onFailure { message = it.message ?: "Transfer reconciliation failed." }
                                            busy = false
                                        }
                                    }
                                ) { Text("Reconcile transfer") }
                                "paid" -> Text("Provider-confirmed payment complete.",
                                    color = Color(0xFF27AE60), fontWeight = FontWeight.SemiBold)
                                else -> Text("Awaiting winner claim.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            Text("Prize payment ledger",style=MaterialTheme.typography.titleLarge)
            Text("Manual external payment only. These controls do not call Paystack; record a receipt only after an independently confirmed transfer.",
                style=MaterialTheme.typography.bodySmall)
            OutlinedTextField(paymentReference,{paymentReference=it.take(150)},
                enabled = payoutFinanceAccess,
                label={Text("External receipt / transfer reference")},modifier=Modifier.fillMaxWidth())
            OutlinedTextField(paymentNote,{paymentNote=it.take(400)},
                enabled = payoutFinanceAccess,
                label={Text("Admin note")},modifier=Modifier.fillMaxWidth())
            insights?.optJSONArray("prizes")?.rows().orEmpty().forEach { row ->
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("#" + row.optInt("place") + " @" + row.optString("username") +
                            " · " + prize(row.optInt("amount_ngn")) +
                            " · " + row.optString("payment_status"))
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            listOf("processing","failed","paid").forEach { action ->
                                TextButton(enabled=payoutFinanceAccess && !busy && row.optString("payment_status")!="paid" &&
                                    (action!="paid" || paymentReference.trim().length>=6),onClick={
                                    busy=true
                                    scope.launch {
                                        runCatching { api.adminContestPrize(row.optString("id"),
                                            action,paymentReference,paymentNote) }
                                            .onSuccess { message="Prize record saved, not transferred.";revision++ }
                                            .onFailure { message=it.message.orEmpty() }
                                        busy=false
                                    }
                                }) { Text(action) }
                            }
                        }
                    }
                }
            }
            Text("Contestant appeals", style = MaterialTheme.typography.titleLarge)
            Text("One appeal per entry. Accepting reinstates through the audited review process.",
                style = MaterialTheme.typography.bodySmall)
            if (appealReviewError.isNotBlank()) {
                Text(appealReviewError, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { revision++ }) { Text("Retry appeals") }
            }
            if (appeals.isEmpty() && appealReviewError.isBlank()) {
                Text("No pending appeals.", style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(
                value = appealReviewReason,
                onValueChange = { appealReviewReason = it.take(300) },
                label = { Text("Appeal decision reason (8–300 characters)") },
                minLines = 2, modifier = Modifier.fillMaxWidth()
            )
            appeals.forEach { appeal ->
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("@" + appeal.optString("username") + " · Pending appeal",
                            fontWeight = FontWeight.SemiBold)
                        Text(appeal.optString("statement"))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            listOf("accept","deny").forEach { action ->
                                TextButton(enabled = !busy &&
                                    appealReviewReason.trim().length in 8..300,
                                    onClick = {
                                        busy = true
                                        scope.launch {
                                            runCatching { api.adminContestAppealDecision(
                                                appeal.optString("id"),action,appealReviewReason) }
                                                .onSuccess {
                                                    message = "Appeal " + it.optString("status") +
                                                        "; applicant notified."
                                                    appealReviewReason = ""
                                                    revision++
                                                }.onFailure { message = it.message.orEmpty() }
                                            busy = false
                                        }
                                    }) { Text(action.replaceFirstChar { it.uppercase() }) }
                            }
                        }
                    }
                }
            }
            Text("Contest applications", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = applicationReviewReason,
                onValueChange = { applicationReviewReason = it.take(300) },
                label = { Text("Reason for rejection/disqualification (8–300 characters)") },
                modifier = Modifier.fillMaxWidth(), minLines = 2
            )
            Text("The applicant receives this reason in a notification; every moderation decision is audited.",
                style = MaterialTheme.typography.bodySmall)
            entries.forEach { entry ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("@" + entry.optString("username") + " · " + entry.optString("status"),
                        modifier = Modifier.weight(1f))
                    listOf("approve", "reject", "disqualify")
                        .filter { action ->
                            val targetStatus = when (action) {
                                "approve" -> "approved"
                                "reject" -> "rejected"
                                else -> "disqualified"
                            }
                            entry.optString("status") != targetStatus
                        }.forEach { action ->
                        TextButton(enabled = !busy &&
                            (action == "approve" || applicationReviewReason.trim().length in 8..300),
                            onClick = {
                                busy = true
                                val reason = if (action == "approve")
                                    "Application meets contest eligibility rules"
                                else applicationReviewReason.trim()
                                scope.launch {
                                    runCatching {
                                        api.adminContestReview(entry.optString("id"), action, reason)
                                    }.onSuccess {
                                        message = "Entry reviewed; applicant notified."
                                        applicationReviewReason = ""
                                        revision++
                                    }.onFailure { message = it.message.orEmpty() }
                                    busy = false
                                }
                            }) { Text(action.replaceFirstChar { it.uppercase() }) }
                    }
                }
                Text(entry.optString("statement"))
                val media = entry.optString("media_url")
                if (media.startsWith("https://")) {
                    TextButton(enabled = !busy, onClick = {
                        scope.launch {
                            runCatching { api.adminContestMediaPreview(media) }
                                .onSuccess { previewEntryMedia = it }
                                .onFailure { message = it.message ?: "Unable to preview application media." }
                        }
                    }) { Text("Preview application photo/video") }
                }
                TextButton(enabled = !busy, onClick = {
                    historyUsername = entry.optString("username")
                    historyEntry = entry.optString("id")
                }) { Text("Review history") }
            }
        }
    }
    previewEntryMedia?.let { media ->
        AlertDialog(
            onDismissRequest = { previewEntryMedia = null },
            title = { Text("Contest application media") },
            text = {
                val mediaPath = media.substringBefore('?').lowercase()
                if (mediaPath.endsWith(".mp4")) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Video preview opens in your default browser.")
                        Button(onClick = {
                            runCatching {
                                java.awt.Desktop.getDesktop().browse(java.net.URI(media))
                            }.onFailure {
                                message = it.message ?: "Unable to open video."
                            }
                        }) { Text("Open video") }
                    }
                } else {
                    AsyncImage(
                        model = media, contentDescription = "Contest application photo",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().height(340.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { previewEntryMedia = null }) { Text("Close") }
            }
        )
    }
    historyEntry?.let {
        AlertDialog(
            onDismissRequest = { historyEntry = null },
            title = { Text("Review history · @" + historyUsername) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (historyBusy) CircularProgressIndicator()
                    if (historyError.isNotEmpty()) Text(historyError,
                        color = MaterialTheme.colorScheme.error)
                    if (!historyBusy && historyError.isEmpty()) {
                        Text("$historyTotal recorded decisions · newest 30 shown",
                            style = MaterialTheme.typography.bodySmall)
                        if (historyRows.isEmpty()) Text("No moderation decisions recorded.")
                        historyRows.forEach { audit ->
                            HorizontalDivider()
                            Text(audit.optString("previous_status").replaceFirstChar { it.uppercase() } +
                                " → " + audit.optString("next_status").replaceFirstChar { it.uppercase() },
                                fontWeight = FontWeight.SemiBold)
                            Text(audit.optString("reason"))
                            Text("By @" + audit.optString("actor_username") + " · " +
                                audit.optString("created_at").replace('T',' ').take(19) + " UTC",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { historyEntry = null }) { Text("Close") } }
        )
    }
}

@Composable
private fun DesktopContestAvatar(url: String, username: String, size: androidx.compose.ui.unit.Dp) {
    Box(Modifier.size(size).clip(CircleShape).background(Color(0xFF28415D)),
        contentAlignment = Alignment.Center) {
        if (url.startsWith("https://")) AsyncImage(
            model = url, contentDescription = "Contestant @" + username,
            contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
        ) else Text(username.take(1).uppercase().ifBlank { "B" }, color = Color.White,
            fontWeight = FontWeight.Bold)
    }
}

private object DesktopContestRankMovement {
    fun label(entry: JSONObject, field: String = "rank_delta"): String {
        if (!entry.has(field) || entry.isNull(field)) return ""
        val delta = entry.optInt(field)
        return when {
            delta > 0 -> " ↑" + delta
            delta < 0 -> " ↓" + (-delta)
            else -> " —"
        }
    }
}
