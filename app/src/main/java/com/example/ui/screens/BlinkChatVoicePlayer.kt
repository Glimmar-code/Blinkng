package com.example.ui.screens

import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import com.example.media.BlinkVoiceWaveformAnalyzer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * Plays received private voice notes in the conversation without sharing the
 * authenticated/signed storage URL with another application.
 *
 * MediaPlayer uses asynchronous prepare so a slow network doesn't block Compose.
 * Only a user tap creates a player, and changing conversations releases it.
 */
@Composable
internal fun BlinkChatVoicePlayer(
    url: String?,
    durationLabel: String,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    var player by remember(url) { mutableStateOf<MediaPlayer?>(null) }
    var preparing by remember(url) { mutableStateOf(false) }
    var isPlaying by remember(url) { mutableStateOf(false) }
    var ready by remember(url) { mutableStateOf(false) }
    var failed by remember(url) { mutableStateOf(false) }
    var elapsed by remember(url) { mutableIntStateOf(0) }
    var duration by remember(url) { mutableIntStateOf(0) }
    var speedStep by remember(url) { mutableIntStateOf(0) }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var measuredHeights by remember(url) { mutableStateOf<List<Int>?>(null) }
    LaunchedEffect(ready, url) {
        if (ready && url != null) {
            measuredHeights = BlinkVoiceWaveformAnalyzer.analyze(context.cacheDir, url)
        }
    }
    val speeds = listOf(1f, 1.5f, 2f)
    DisposableEffect(url, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                player?.let { live -> runCatching { if (live.isPlaying) live.pause() } }
                isPlaying = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            player?.let { runCatching { it.reset(); it.release() } }
            player = null
        }
    }
    LaunchedEffect(player, isPlaying) {
        while (isPlaying) {
            val p = player
            if (p == null) break
            elapsed = runCatching { p.currentPosition }.getOrDefault(0)
            duration = runCatching { p.duration.coerceAtLeast(1) }.getOrDefault(duration)
            delay(350L)
        }
    }
    Row(
        modifier = modifier.fillMaxWidth().testTag("chat_voice_playback"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            modifier = Modifier.size(40.dp)
                .background(Color(0xFF0879F8), CircleShape)
                .testTag("chat_reference_voice_play"),
            // Failed preparations must remain retriable; previously the
            // button became permanently disabled until leaving the chat.
            enabled = url?.startsWith("https://") == true && !preparing,
            onClick = {
                if (failed) {
                    player?.let { runCatching { it.reset(); it.release() } }
                    player = null
                    ready = false
                    failed = false
                    elapsed = 0
                }
                val live = player
                if (live != null && ready) {
                    runCatching {
                        if (live.isPlaying) {
                            live.pause()
                            isPlaying = false
                        } else {
                            live.start()
                            isPlaying = true
                        }
                    }.onFailure {
                        isPlaying = false
                        failed = true
                        runCatching { live.reset(); live.release() }
                        player = null
                        ready = false
                    }
                } else if (live == null && !url.isNullOrBlank()) {
                    val next = MediaPlayer()
                    player = next
                    preparing = true
                    next.setOnPreparedListener { current ->
                        if (player === current) {
                            duration = runCatching { current.duration }.getOrDefault(0)
                            preparing = false
                            ready = true
                            runCatching { current.start(); isPlaying = true }
                                .onFailure { isPlaying = false; failed = true }
                        }
                    }
                    next.setOnCompletionListener {
                        isPlaying = false
                        elapsed = 0
                    }
                    next.setOnErrorListener { _, _, _ ->
                        preparing = false
                        isPlaying = false
                        failed = true
                        ready = false
                        // MediaPlayer error state must be discarded before retry.
                        // Release is deferred to the next explicit attempt/dispose.
                        true
                    }
                    runCatching {
                        next.setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        next.setDataSource(url)
                        next.prepareAsync()
                    }.onFailure {
                        preparing = false
                        failed = true
                        ready = false
                        runCatching { next.release() }
                        player = null
                    }
                }
            }
        ) {
            Icon(
                when {
                    failed -> Icons.Rounded.ErrorOutline
                    isPlaying -> Icons.Default.Pause
                    else -> Icons.Default.PlayArrow
                },
                contentDescription = when {
                    failed -> "Retry voice note playback"
                    isPlaying -> "Pause voice note"
                    preparing -> "Loading voice note"
                    url.isNullOrBlank() -> "Voice note unavailable"
                    else -> "Play voice note"
                },
                tint = Color.White,
                modifier = Modifier.size(24.dp)
            )
        }
        Spacer(Modifier.width(7.dp))
        val progress = if (duration > 0) {
            (elapsed.toFloat() / duration).coerceIn(0f, 1f)
        } else 0f
        // Waveform, duration, and playback speed share one slim reference row.
        // Real measured samples replace stable placeholders when available.
        Row(
            Modifier.weight(1f).height(24.dp)
                .testTag("chat_reference_voice_waveform")
                .semantics {
                    contentDescription = if (ready) "Seek within voice message"
                        else "Voice message waveform"
                }
                .pointerInput(player, duration, ready) {
                    if (ready && duration > 0) detectTapGestures { position ->
                        val fraction = (position.x / size.width.coerceAtLeast(1))
                            .coerceIn(0f, 1f)
                        val toMs = blinkVoiceSeekPositionMs(fraction, duration)
                        player?.let { runCatching {
                            it.seekTo(toMs)
                            elapsed = toMs
                        } }
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            val heights = measuredHeights ?: List(32) { index ->
                listOf(8, 13, 18, 10, 20, 13, 7, 16, 23, 12, 17, 9)[index % 12]
            }
            heights.forEachIndexed { index, height ->
                Box(
                    Modifier.weight(1f)
                        .height(height.coerceIn(4, 21).dp)
                        .background(
                            if (index.toFloat() / heights.size <= progress)
                                Color(0xFF1685FF) else Color(0xFF6B747E),
                            RoundedCornerShape(2.dp)
                        )
                )
            }
        }
        Spacer(Modifier.width(5.dp))
        Text(
            when {
                failed -> "Error"
                preparing -> "Loading"
                url.isNullOrBlank() -> "—"
                duration > 0 && elapsed > 0 -> formatBlinkVoiceDuration(elapsed)
                duration > 0 -> formatBlinkVoiceDuration(duration)
                else -> durationLabel.ifBlank { "0:00" }
            },
            color = tint.copy(alpha = .82f),
            fontSize = 10.sp,
            maxLines = 1,
            modifier = Modifier.testTag("chat_reference_voice_duration")
        )
        Spacer(Modifier.width(5.dp))
        TextButton(
            enabled = ready,
            onClick = {
                speedStep = (speedStep + 1) % speeds.size
                player?.let { live ->
                    runCatching {
                        live.playbackParams = live.playbackParams.setSpeed(speeds[speedStep])
                    }
                }
            },
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.width(38.dp).height(36.dp)
                .testTag("chat_reference_voice_speed")
        ) {
            Text(
                when (speedStep) {
                    0 -> "1x"
                    1 -> "1.5x"
                    else -> "2x"
                },
                color = tint, fontSize = 12.sp,
                maxLines = 1
            )
        }
    }
}


/** Human-readable voice position and total length for the compact player. */
internal fun formatBlinkVoiceDuration(milliseconds: Int): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

/** Maps a touch position to the bounded MediaPlayer seek time. */
internal fun blinkVoiceSeekPositionMs(fraction: Float, durationMs: Int): Int =
    (fraction.coerceIn(0f, 1f) * durationMs.coerceAtLeast(0)).toInt()
