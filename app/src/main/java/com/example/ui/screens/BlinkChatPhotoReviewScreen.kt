package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Rotate90DegreesCw
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.net.Uri
import coil.compose.AsyncImage
import com.example.data.supabase.BlinkChatPhotoEditor
import com.example.ui.theme.MessagePalette
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

/** One picture waiting to be sent. The caption belongs to this picture only. */
internal data class BlinkPhotoReviewPage(
    val id: String,
    val uri: Uri,
    val caption: String,
)

/**
 * Full-screen "review before sending" for chat photos, laid out like WhatsApp:
 * swipe between pictures, tools on top, thumbnails + caption + recipient + send
 * at the bottom, tap the picture to hide or show the controls. The brand
 * colour comes from [palette]. All editing is delegated to the caller so the
 * existing non-destructive editor and send queue are unchanged.
 */
@Composable
internal fun BlinkChatPhotoReviewScreen(
    pages: List<BlinkPhotoReviewPage>,
    recipientName: String,
    palette: MessagePalette,
    hdSelected: Boolean,
    busy: Boolean,
    reducedMotion: Boolean,
    onHdChange: (Boolean) -> Unit,
    onCaptionChange: (id: String, caption: String) -> Unit,
    onEdit: (id: String) -> Unit,
    onQuickEdit: (id: String, operation: BlinkChatPhotoEditor.Edit) -> Unit,
    onRemove: (id: String) -> Unit,
    onMove: (id: String, delta: Int) -> Unit,
    onAddMore: () -> Unit,
    onSend: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (pages.isEmpty()) return
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { pages.size })
    var chromeVisible by remember { mutableStateOf(true) }
    val currentIndex = pagerState.currentPage.coerceIn(0, pages.lastIndex)
    val current = pages[currentIndex]

    val barEnter: EnterTransition = if (reducedMotion) EnterTransition.None
    else fadeIn(tween(160))
    val barExit: ExitTransition = if (reducedMotion) ExitTransition.None
    else fadeOut(tween(140))
    val topEnter = if (reducedMotion) barEnter else barEnter + slideInVertically(
        spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)
    ) { -it / 2 }
    val topExit = if (reducedMotion) barExit else barExit + slideOutVertically(tween(140)) { -it / 2 }
    val bottomEnter = if (reducedMotion) barEnter else barEnter + slideInVertically(
        spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)
    ) { it / 2 }
    val bottomExit = if (reducedMotion) barExit else barExit + slideOutVertically(tween(140)) { it / 2 }

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        )
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(
                state = pagerState,
                key = { index -> pages.getOrNull(index)?.id ?: index },
                beyondViewportPageCount = 1,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { chromeVisible = !chromeVisible })
                    }
            ) { index ->
                val page = pages.getOrNull(index)
                if (page != null) {
                    val offset = ((pagerState.currentPage - index) +
                        pagerState.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                    val scale = if (reducedMotion) 1f else lerp(1f, 0.88f, offset)
                    val fade = if (reducedMotion) 1f else 1f - 0.35f * offset
                    Box(
                        Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .padding(top = 60.dp, bottom = 236.dp, start = 6.dp, end = 6.dp)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                alpha = fade
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        AsyncImage(
                            model = page.uri,
                            contentDescription = "Photo ${index + 1} of ${pages.size}",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp))
                        )
                    }
                }
            }

            // Top bar: close on the left, quick edits and the full editor on the right.
            AnimatedVisibility(
                visible = chromeVisible,
                enter = topEnter,
                exit = topExit,
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = .72f), Color.Transparent)
                            )
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ReviewToolButton(Icons.Default.Close, "Close", !busy, Color.Black.copy(alpha = .42f)) {
                        onDismiss()
                    }
                    Spacer(Modifier.weight(1f))
                    ReviewToolButton(Icons.Default.Rotate90DegreesCw, "Rotate", !busy, Color.Black.copy(alpha = .42f)) {
                        onQuickEdit(current.id, BlinkChatPhotoEditor.Edit.ROTATE_RIGHT)
                    }
                    ReviewToolButton(Icons.Default.Flip, "Flip", !busy, Color.Black.copy(alpha = .42f)) {
                        onQuickEdit(current.id, BlinkChatPhotoEditor.Edit.FLIP_HORIZONTAL)
                    }
                    ReviewToolButton(Icons.Default.Crop, "Square crop", !busy, Color.Black.copy(alpha = .42f)) {
                        onQuickEdit(current.id, BlinkChatPhotoEditor.Edit.CENTER_SQUARE)
                    }
                    ReviewToolButton(Icons.Default.Edit, "Draw, add text, stickers and filters", !busy, palette.accent) {
                        onEdit(current.id)
                    }
                }
            }

            // Bottom area: arrange, thumbnails, caption, recipient, quality and send.
            AnimatedVisibility(
                visible = chromeVisible,
                enter = bottomEnter,
                exit = bottomExit,
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = .86f))
                            )
                        )
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(start = 12.dp, end = 12.dp, top = 28.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (pages.size > 1) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                        ) {
                            ReviewPill("← Earlier", enabled = !busy && currentIndex > 0) {
                                onMove(current.id, -1)
                                scope.launch { pagerState.animateScrollToPage(currentIndex - 1) }
                            }
                            ReviewPill("Later →", enabled = !busy && currentIndex < pages.lastIndex) {
                                onMove(current.id, 1)
                                scope.launch { pagerState.animateScrollToPage(currentIndex + 1) }
                            }
                            ReviewPill("Remove", enabled = !busy, danger = palette.danger) {
                                onRemove(current.id)
                            }
                        }
                    }

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(pages, key = { _, page -> "thumb:${page.id}" }) { index, page ->
                            val selected = index == currentIndex
                            val thumbScale by animateFloatAsState(
                                targetValue = if (selected && !reducedMotion) 1.1f else 1f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMedium
                                ),
                                label = "photoReviewThumbScale"
                            )
                            val shape = RoundedCornerShape(10.dp)
                            Box(
                                Modifier
                                    .size(54.dp)
                                    .graphicsLayer { scaleX = thumbScale; scaleY = thumbScale }
                                    .clip(shape)
                                    .border(
                                        if (selected) 2.dp else 1.dp,
                                        if (selected) palette.accent else Color.White.copy(alpha = .35f),
                                        shape
                                    )
                                    .clickable(
                                        role = Role.Button,
                                        onClickLabel = "Show photo ${index + 1}"
                                    ) { scope.launch { pagerState.animateScrollToPage(index) } }
                            ) {
                                AsyncImage(
                                    model = page.uri,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        if (pages.size < 10) {
                            item(key = "thumb:add") {
                                Box(
                                    Modifier
                                        .size(54.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color.White.copy(alpha = .16f))
                                        .clickable(
                                            enabled = !busy,
                                            role = Role.Button,
                                            onClickLabel = "Add more photos"
                                        ) { onAddMore() },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, tint = Color.White)
                                }
                            }
                        }
                    }

                    TextField(
                        value = current.caption,
                        onValueChange = { onCaptionChange(current.id, it.take(1024)) },
                        placeholder = { Text("Add a caption…", color = Color.White.copy(alpha = .65f)) },
                        maxLines = 4,
                        enabled = !busy,
                        shape = RoundedCornerShape(26.dp),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.White.copy(alpha = .16f),
                            unfocusedContainerColor = Color.White.copy(alpha = .16f),
                            disabledContainerColor = Color.White.copy(alpha = .10f),
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            disabledTextColor = Color.White.copy(alpha = .6f),
                            cursorColor = palette.accent
                        ),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    )

                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            Modifier
                                .weight(1f, fill = false)
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = .16f))
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Default.Person,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                recipientName.ifBlank { "Chat" },
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        ReviewPill(
                            label = "HD",
                            enabled = !busy,
                            selected = hdSelected,
                            accent = palette.accent,
                            onClickLabel = if (hdSelected) "Send in standard quality" else "Send in original quality"
                        ) { onHdChange(!hdSelected) }
                        Spacer(Modifier.weight(1f))
                        ReviewSendButton(
                            count = pages.size,
                            enabled = !busy,
                            accent = palette.accent,
                            reducedMotion = reducedMotion,
                            onClick = onSend
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = busy,
                enter = if (reducedMotion) EnterTransition.None else fadeIn(tween(120)),
                exit = if (reducedMotion) ExitTransition.None else fadeOut(tween(120)),
                modifier = Modifier.align(Alignment.Center)
            ) {
                CircularProgressIndicator(color = palette.accent)
            }
        }
    }
}

@Composable
private fun ReviewToolButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    background: Color,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(background)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = Color.White.copy(alpha = if (enabled) 1f else .45f),
            modifier = Modifier.size(22.dp)
        )
    }
}

@Composable
private fun ReviewPill(
    label: String,
    enabled: Boolean,
    selected: Boolean = false,
    accent: Color = Color.White,
    danger: Color? = null,
    onClickLabel: String? = null,
    onClick: () -> Unit,
) {
    val container = when {
        selected -> accent
        danger != null -> danger.copy(alpha = .22f)
        else -> Color.White.copy(alpha = .16f)
    }
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(container)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = onClickLabel ?: label, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = Color.White.copy(alpha = if (enabled) 1f else .45f),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun ReviewSendButton(
    count: Int,
    enabled: Boolean,
    accent: Color,
    reducedMotion: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) .9f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "photoReviewSendScale"
    )
    Box(
        Modifier
            .size(56.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(if (enabled) accent else accent.copy(alpha = .45f))
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClickLabel = if (count == 1) "Send photo" else "Send $count photos",
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Default.Send, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
        if (count > 1) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color.White),
                contentAlignment = Alignment.Center
            ) {
                Text("$count", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
