package com.example.ui.screens

import com.example.performance.rememberBlinkReduceMotion
import com.example.ui.components.BlinkSkeletonBlock

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import com.example.ui.components.blinkPressFeedback
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import com.blinkng.shared.BlinkElasticGesturePhysics
import com.blinkng.shared.MarketContactChannel
import com.blinkng.shared.MarketContactPolicy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PauseCircleOutline
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.models.MarketItem
import com.example.data.models.VerificationBadge
import com.example.data.views.rememberDelayedMarketViewCount
import com.example.sharing.ShareContentType
import com.example.sharing.ShareLinkManager
import com.example.ui.components.VerifiedMark
import com.example.ui.theme.BlinkPink
import com.example.util.startActivitySafely
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProductDetailScreen(
    item: MarketItem,
    onBack: () -> Unit,
    onDirectMessage: (String, String, String) -> Unit,
    onSellerProfileClick: (String) -> Unit,
    onToggleSave: (MarketItem) -> Unit = {},
    onRequestOrder: (MarketItem, Int) -> Unit = { _, _ -> },
    paystackCheckoutAvailable: Boolean = false,
    onPaystackBuy: (MarketItem) -> Unit = {},
    onReport: (MarketItem, String, String) -> Unit = { _, _, _ -> },
    onMakeOffer: (MarketItem, Long, String) -> Unit = { _, _, _ -> },
    onConfirmAvailability: (MarketItem) -> Unit = {},
    onBoostListing: (MarketItem) -> Unit = {},
    onRequestModerationReview: (MarketItem, String) -> Unit = { _, _ -> },

    isOwner: Boolean = false,
    onUpdateListingStatus: (MarketItem, String) -> Unit = { _, _ -> },
    onDeleteListing: (MarketItem) -> Unit = {},
    isSubmittingOrder: Boolean = false,
    // Phase 1: seller-enabled contact channels and contact-intent hook. The listing's
    // persisted options are authoritative; defaults preserve compatibility for callers.
    contactChannels: List<String> = item.contactOptions,
    onContactIntent: (MarketItem, String) -> Unit = { _, _ -> },
    isDark: Boolean
) {
    val context = LocalContext.current
    val nairaFormat = remember { NumberFormat.getNumberInstance(Locale.US) }
    val displayedMarketViews = rememberDelayedMarketViewCount(item.id, item.viewsCount)
    var selectedImageIndex by remember(item.id) { mutableIntStateOf(0) }
    var imageSwipeDrag by remember(item.id) { mutableFloatStateOf(0f) }
    var imageSwipeActive by remember(item.id) { mutableStateOf(false) }
    val imageSwipeActivation = with(LocalDensity.current) { 88.dp.toPx() }
    val imageSwipeFlick = with(LocalDensity.current) { 28.dp.toPx() }
    val imageSwipeVelocity = with(LocalDensity.current) { 1100.dp.toPx() }
    val reducedMotion = rememberBlinkReduceMotion()
    val imageVisualX by animateFloatAsState(
        if (reducedMotion) 0f else BlinkElasticGesturePhysics.visualDistance(imageSwipeDrag, imageSwipeActivation),
        if (imageSwipeActive || reducedMotion) snap() else spring(
            dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium
        ), label = "marketImageElastic"
    )
    var showOrderDialog by remember { mutableStateOf(false) }
    var showOfferDialog by remember { mutableStateOf(false) }
    var showModerationAppeal by remember { mutableStateOf(false) }
    var moderationAppealReason by remember { mutableStateOf("") }
    var offerPrice by remember(item.id) { mutableStateOf("") }
    var offerMessage by remember(item.id) { mutableStateOf("") }
    var sellerCard by remember(item.sellerId) { mutableStateOf<org.json.JSONObject?>(null) }
    val sellerService = remember { com.example.data.supabase.SupabaseService() }
    val contactIntentScope = rememberCoroutineScope()
    LaunchedEffect(item.sellerId) {
        sellerCard = if (item.sellerId.isNotBlank()) sellerService.getMarketSellerCard(item.sellerId) else null
    }
    var contactStats by remember(item.id, isOwner) {
        mutableStateOf<List<com.example.data.supabase.SupabaseService.MarketContactStat>?>(null)
    }
    var contactStatsLoading by remember(item.id, isOwner) { mutableStateOf(isOwner) }
    LaunchedEffect(item.id, isOwner) {
        contactStatsLoading = isOwner
        contactStats = if (isOwner) sellerService.fetchMarketContactSummary(item.id) else null
        contactStatsLoading = false
    }
    var showReportDialog by remember { mutableStateOf(false) }
    var showOwnerMenu by remember { mutableStateOf(false) }
    var showRemoveConfirmation by remember(item.id) { mutableStateOf(false) }
    var quantity by remember(item.id) { mutableIntStateOf(1) }
    var reportReason by remember { mutableStateOf("Misleading listing") }
    var reportDetails by remember { mutableStateOf("") }

    val availableQuantity = item.quantity.coerceAtLeast(0)
    val available = !item.isSold && item.status == "active" && availableQuantity > 0
    val visibleContactChannels = remember(contactChannels, item.sellerUsername, item.sellerWhatsapp, item.sellerPhone) {
        MarketContactPolicy.visibleChannels(
            enabled = contactChannels,
            hasUsername = item.sellerUsername.isNotBlank(),
            hasWhatsapp = MarketContactPolicy.normalizeNigerianWhatsapp(item.sellerWhatsapp).isNotBlank(),
            hasPhone = MarketContactPolicy.normalizePhoneForDial(item.sellerPhone).isNotBlank()
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("product_detail_screen")
    ) {
        LazyColumn(
            contentPadding = PaddingValues(bottom = 104.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(360.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    val currentImage = item.images.getOrNull(selectedImageIndex)
                        ?: item.images.firstOrNull()
                    var imageLoading by remember(currentImage) { mutableStateOf(currentImage != null) }
                    if (imageLoading) {
                        BlinkSkeletonBlock(modifier = Modifier.fillMaxSize(), shape = RoundedCornerShape(0.dp))
                    }
                    AsyncImage(
                        model = currentImage,
                        onLoading = { imageLoading = true },
                        onSuccess = { imageLoading = false },
                        onError = { imageLoading = false },
                        error = painterResource(android.R.drawable.ic_menu_gallery),
                        fallback = painterResource(android.R.drawable.ic_menu_gallery),
                        contentDescription = item.title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { translationX = imageVisualX }
                            .pointerInput(item.id, item.images.size, imageSwipeActivation) {
                                if (item.images.size < 2) return@pointerInput
                                var velocity = VelocityTracker()
                                detectHorizontalDragGestures(
                                    onDragStart = {
                                        velocity = VelocityTracker()
                                        imageSwipeDrag = 0f
                                        imageSwipeActive = true
                                    },
                                    onHorizontalDrag = { change, amount ->
                                        imageSwipeDrag += amount
                                        velocity.addPosition(change.uptimeMillis, change.position)
                                        change.consume()
                                    },
                                    onDragEnd = {
                                        val movePage = BlinkElasticGesturePhysics.shouldCommit(
                                            imageSwipeDrag, velocity.calculateVelocity().x,
                                            imageSwipeActivation, imageSwipeFlick, imageSwipeVelocity
                                        )
                                        if (movePage) {
                                            selectedImageIndex = (
                                                selectedImageIndex + if (imageSwipeDrag < 0f) 1 else -1
                                            ).coerceIn(0, item.images.lastIndex)
                                        }
                                        imageSwipeActive = false
                                        imageSwipeDrag = 0f
                                    },
                                    onDragCancel = {
                                        imageSwipeActive = false
                                        imageSwipeDrag = 0f
                                    }
                                )
                            }
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 44.dp, start = 14.dp, end = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier
                                .size(42.dp)
                                .background(Color.Black.copy(alpha = 0.58f), CircleShape)
                        ) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Color.White)
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!isOwner) {
                                IconButton(
                                    onClick = { onToggleSave(item) },
                                    modifier = Modifier
                                        .size(42.dp)
                                        .background(Color.Black.copy(alpha = 0.58f), CircleShape)
                                ) {
                                    Icon(
                                        if (item.isSaved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                        contentDescription = if (item.isSaved) "Remove saved listing" else "Save listing",
                                        tint = if (item.isSaved) BlinkPink else Color.White
                                    )
                                }
                            }

                            IconButton(
                                onClick = {
                                    ShareLinkManager.share(
                                        context = context,
                                        type = ShareContentType.MARKET,
                                        id = item.id,
                                        title = "Share Market listing",
                                        message = "Check out ${item.title} on BLINK Market for ₦${nairaFormat.format(item.price)}",
                                        previewImageUrl = item.images.firstOrNull()
                                    )
                                },
                                modifier = Modifier
                                    .size(42.dp)
                                    .background(Color.Black.copy(alpha = 0.58f), CircleShape)
                            ) {
                                Icon(Icons.Default.Share, contentDescription = "Share", tint = Color.White)
                            }

                            Box {
                                IconButton(
                                    onClick = {
                                        if (isOwner) showOwnerMenu = true else showReportDialog = true
                                    },
                                    modifier = Modifier
                                        .size(42.dp)
                                        .background(Color.Black.copy(alpha = 0.58f), CircleShape)
                                ) {
                                    Icon(Icons.Default.MoreVert, contentDescription = "More", tint = Color.White)
                                }
                                if (isOwner) {
                                    DropdownMenu(
                                        expanded = showOwnerMenu,
                                        onDismissRequest = { showOwnerMenu = false }
                                    ) {
                                        if (item.status == "active") {
                                            DropdownMenuItem(
                                                text = { Text("Pause listing") },
                                                leadingIcon = { Icon(Icons.Default.PauseCircleOutline, null) },
                                                onClick = {
                                                    showOwnerMenu = false
                                                    onUpdateListingStatus(item, "paused")
                                                }
                                            )
                                        } else if (item.status == "paused") {
                                            DropdownMenuItem(
                                                text = { Text("Relist") },
                                                leadingIcon = { Icon(Icons.Default.PlayCircleOutline, null) },
                                                onClick = {
                                                    showOwnerMenu = false
                                                    onUpdateListingStatus(item, "active")
                                                }
                                            )
                                        }
                                        if (!item.isSold) {
                                            DropdownMenuItem(
                                                text = { Text("Mark sold") },
                                                leadingIcon = { Icon(Icons.Default.Sell, null) },
                                                onClick = {
                                                    showOwnerMenu = false
                                                    onUpdateListingStatus(item, "sold")
                                                }
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = { Text("Remove listing", color = MaterialTheme.colorScheme.error) },
                                            leadingIcon = { Icon(Icons.Default.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) },
                                            onClick = {
                                                showOwnerMenu = false
                                                showRemoveConfirmation = true
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (!available) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.72f),
                            shape = RoundedCornerShape(MarketTokens.PillRadius),
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(16.dp)
                        ) {
                            Text(
                                when {
                                    item.isSold || item.status == "sold" -> "SOLD"
                                    item.status == "paused" -> "PAUSED"
                                    item.quantity == 0 -> "OUT OF STOCK"
                                    else -> item.status.uppercase()
                                },
                                color = Color.White,
                                fontWeight = FontWeight.Black,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            if (item.images.size > 1) {
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(item.images.indices.toList(), key = { it }) { index ->
                            val thumbInteraction = remember { MutableInteractionSource() }
                            val reduceThumbnailMotion = rememberBlinkReduceMotion()
                            val selectedBorder by animateColorAsState(
                                targetValue = if (selectedImageIndex == index) BlinkPink else MaterialTheme.colorScheme.outlineVariant,
                                animationSpec = tween(if (reduceThumbnailMotion) 0 else 170),
                                label = "productGallerySelection"
                            )
                            AsyncImage(
                                model = item.images[index],
                                contentDescription = "Product photo ${index + 1}",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(58.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .border(
                                        width = if (selectedImageIndex == index) 2.dp else 1.dp,
                                        color = selectedBorder,
                                        shape = RoundedCornerShape(10.dp)
                                    )
                                    .blinkPressFeedback(thumbInteraction)
                                    .clickable(
                                        interactionSource = thumbInteraction,
                                        indication = null,
                                        onClick = { selectedImageIndex = index }
                                    )
                            )
                        }
                    }
                }
            }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "₦${nairaFormat.format(item.price)}",
                            fontSize = 27.sp,
                            fontWeight = FontWeight.Black,
                            color = BlinkPink
                        )
                        if (item.isNegotiable) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                color = BlinkPink.copy(alpha = 0.12f),
                                shape = RoundedCornerShape(MarketTokens.PillRadius)
                            ) {
                                Text(
                                    "NEGOTIABLE",
                                    color = BlinkPink,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Black,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        item.title,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            Surface(shape = RoundedCornerShape(MarketTokens.ButtonRadius), color = MaterialTheme.colorScheme.surfaceVariant) {
                                Text(item.condition, modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp))
                            }
                        }
                        item {
                            Surface(shape = RoundedCornerShape(MarketTokens.ButtonRadius), color = MaterialTheme.colorScheme.surfaceVariant) {
                                Text(item.category, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp))
                            }
                        }
                        item {
                            Surface(shape = RoundedCornerShape(MarketTokens.ButtonRadius), color = MaterialTheme.colorScheme.surfaceVariant) {
                                Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Inventory2, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text("${availableQuantity} available")
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Visibility, null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("${displayedMarketViews}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (!isOwner) {
                            Text(
                                "${item.savesCount} saved",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            item.postedTime,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (item.location.isNotBlank() || item.university.isNotBlank()) {
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.LocationOn, null, tint = BlinkPink, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                listOf(item.pickupLocation.ifBlank { item.location }, item.university)
                                    .filter(String::isNotBlank)
                                    .distinct()
                                    .joinToString(" • "),
                                fontSize = 13.sp
                            )
                        }
                    }

                    if (item.deliveryMethod.isNotBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            "Fulfilment: " + when (item.deliveryMethod) {
                                "delivery" -> "Delivery available"
                                "pickup" -> "Pickup"
                                else -> "Campus meetup"
                            },
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(modifier = Modifier.height(18.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(modifier = Modifier.height(18.dp))

                    Text("Description", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(7.dp))
                    Text(
                        item.description,
                        fontSize = 13.5.sp,
                        lineHeight = 21.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    com.example.ui.components.BlinkRichLinkPreview(
                        text = item.description,
                        modifier = Modifier.padding(top = 8.dp)
                    )

                    Spacer(modifier = Modifier.height(22.dp))
                    val sellerInteraction = remember { MutableInteractionSource() }
                    Card(
                        shape = RoundedCornerShape(MarketTokens.ButtonRadius),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .blinkPressFeedback(
                                sellerInteraction,
                                enabled = item.sellerUsername.isNotBlank()
                            )
                            .clickable(
                                interactionSource = sellerInteraction,
                                indication = null,
                                enabled = item.sellerUsername.isNotBlank(),
                                onClick = { onSellerProfileClick(item.sellerUsername) }
                            )
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(14.dp)
                        ) {
                            AsyncImage(
                                model = item.sellerAvatar,
                                error = painterResource(R.drawable.ic_default_profile),
                                fallback = painterResource(R.drawable.ic_default_profile),
                                contentDescription = item.sellerName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(50.dp)
                                    .clip(CircleShape)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        item.sellerName.ifBlank { item.sellerUsername },
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    if (item.verificationBadge != VerificationBadge.NONE) {
                                        Spacer(modifier = Modifier.width(5.dp))
                                        VerifiedMark(badge = item.verificationBadge, size = 14.dp)
                                    } else if (item.sellerIsVerified) {
                                        Spacer(modifier = Modifier.width(5.dp))
                                        VerifiedMark(badge = VerificationBadge.BLUE, size = 14.dp)
                                    }
                                }
                                Text(
                                    buildString {
                                        if (item.sellerUsername.isNotBlank()) append("@${item.sellerUsername}")
                                        if (item.sellerReviewCount > 0) {
                                            if (isNotEmpty()) append(" • ")
                                            append(String.format(Locale.US, "%.1f ★ (%d reviews)", item.sellerRating, item.sellerReviewCount))
                                        } else if (!isOwner) {
                                            if (isNotEmpty()) append(" • ")
                                            append("No completed-order reviews yet")
                                        }
                                    },
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(Icons.Default.ChevronRight, contentDescription = "View seller")
                        }
                    }

                    if (sellerCard != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        val approved = sellerCard?.optBoolean("verified_seller") == true
                        Text(
                            if (approved) "✓ Verified Seller · BLINK Market approved"
                            else "Seller badge not approved yet",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        Text(
                            "Reliability: ${sellerCard?.optInt("reliability_score") ?: 0}/100 · " +
                                "${sellerCard?.optInt("completed_orders") ?: 0} completed orders",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "Badges and ratings do not guarantee a safe transaction.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (isOwner) {
                        val chatStat = contactStats?.firstOrNull { it.channel == MarketContactChannel.BLINK_CHAT }
                        val whatsappStat = contactStats?.firstOrNull { it.channel == MarketContactChannel.WHATSAPP }
                        val phoneStat = contactStats?.firstOrNull { it.channel == MarketContactChannel.PHONE }
                        androidx.compose.animation.AnimatedVisibility(
                            visible = true,
                            enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.expandVertically(),
                            exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.shrinkVertically()
                        ) {
                            Surface(
                                color = BlinkPink.copy(alpha = 0.08f),
                                shape = RoundedCornerShape(MarketTokens.ButtonRadius),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 10.dp)
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        "Buyer interest (last 30 days)",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    when {
                                        contactStatsLoading -> {
                                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                            Text("Loading buyer activity…", fontSize = 12.sp)
                                        }
                                        contactStats == null -> Text(
                                            "Insights are temporarily unavailable. Try again when you're back online.",
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        else -> {
                                            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                                androidx.compose.animation.AnimatedContent(
                                                    targetState = chatStat?.contacts ?: 0L,
                                                    label = "marketChatInsightCount"
                                                ) { count ->
                                                    Text("$count chats", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = BlinkPink)
                                                }
                                                androidx.compose.animation.AnimatedContent(
                                                    targetState = whatsappStat?.contacts ?: 0L,
                                                    label = "marketWhatsappInsightCount"
                                                ) { count ->
                                                    Text("$count WhatsApp clicks", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = BlinkPink)
                                                }
                                                if (phoneStat != null) {
                                                    androidx.compose.animation.AnimatedContent(
                                                        targetState = phoneStat.contacts,
                                                        label = "marketPhoneInsightCount"
                                                    ) { count ->
                                                        Text("$count calls", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = BlinkPink)
                                                    }
                                                }
                                            }
                                            if (contactStats?.isEmpty() == true) {
                                                Text("No buyer contacts yet. Eligible buyer taps will appear here.", fontSize = 12.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            } else {
                                                Text(
                                                    "Unique buyers · chat ${chatStat?.uniqueBuyers ?: 0L} · WhatsApp ${whatsappStat?.uniqueBuyers ?: 0L} · calls ${phoneStat?.uniqueBuyers ?: 0L}",
                                                    fontSize = 11.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (item.moderationState != "approved") {
                            Text(
                                "This listing is paused for moderation. You can request a review.",
                                color = MaterialTheme.colorScheme.error
                            )
                            OutlinedButton(
                                onClick = { showModerationAppeal = true },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Request a Moderation Review") }
                        }
                        OutlinedButton(
                            onClick = { onConfirmAvailability(item) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Confirm this item is still available") }
                        OutlinedButton(
                            onClick = { onBoostListing(item) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Promote this listing · Blink Coins") }
                    }
                    if (!isOwner) {
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = { showOfferDialog = true },
                            enabled = available,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Make a Private Offer") }
                        TextButton(onClick = { showReportDialog = true }) {
                            Icon(Icons.Default.Flag, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Report listing")
                        }
                    }
                }
            }
        }

        if (item.videoUrl.contains("/storage/v1/object/public/market-video/")) {
            OutlinedButton(
                onClick = {
                    context.startActivitySafely(
                        Intent(Intent.ACTION_VIEW, Uri.parse(item.videoUrl)),
                        "Couldn't open the product video."
                    )
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = if (isOwner) 12.dp else 92.dp)
            ) { Text("Watch Product Video") }
        }

        if (!isOwner) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 12.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                  if (visibleContactChannels.isNotEmpty()) {
                    MarketContactButtons(
                        channels = visibleContactChannels,
                        onChat = { onDirectMessage(item.sellerUsername, item.sellerName, item.sellerAvatar) },
                        onWhatsapp = {
                            val link = runCatching {
                                ShareLinkManager.generateShareLink(ShareContentType.MARKET, item.id)
                            }.getOrDefault("")
                            val whatsappUrl = MarketContactPolicy.whatsappUrl(
                                rawNumber = item.sellerWhatsapp,
                                title = item.title,
                                price = item.price.toLong(),
                                link = link
                            )
                            if (whatsappUrl.isNotBlank()) {
                                context.startActivitySafely(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(whatsappUrl)),
                                    "Unable to open WhatsApp for this listing."
                                )
                            }
                        },
                        onPhone = {
                            val phoneNumber = MarketContactPolicy.normalizePhoneForDial(item.sellerPhone)
                            if (phoneNumber.isNotBlank()) {
                                context.startActivitySafely(
                                    Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phoneNumber")),
                                    "Unable to open the phone dialer."
                                )
                            }
                        },
                        onContact = { channel ->
                            onContactIntent(item, channel)
                            // Fire-and-forget: the backend de-duplicates per buyer/listing/
                            // channel/day and no-ops until the staged migration is applied,
                            // so this never blocks or affects the button's own animation.
                            contactIntentScope.launch {
                                runCatching { sellerService.recordMarketContact(item.id, channel) }
                            }
                        }
                    )
                  }
                  Button(
                      onClick = { showOrderDialog = true },
                      enabled = available && !isSubmittingOrder,
                      colors = ButtonDefaults.buttonColors(containerColor = BlinkPink),
                      shape = RoundedCornerShape(MarketTokens.PillRadius),
                      modifier = Modifier.fillMaxWidth()
                  ) {
                      Icon(Icons.Default.ShoppingBag, null, modifier = Modifier.size(17.dp))
                      Spacer(modifier = Modifier.width(5.dp))
                      Text(if (isSubmittingOrder) "Sending" else "Request to buy", fontWeight = FontWeight.Bold)
                  }
                  OutlinedButton(
                      onClick = { onPaystackBuy(item) },
                      enabled = available && paystackCheckoutAvailable && !isSubmittingOrder,
                      modifier = Modifier.fillMaxWidth(),
                      shape = RoundedCornerShape(MarketTokens.PillRadius),
                  ) {
                      Text(if (paystackCheckoutAvailable) "Pay with Paystack · 1 item"
                           else "Secure Paystack checkout coming soon")
                  }
                }
            }
        }
    }

    if (showModerationAppeal) {
        AlertDialog(
            onDismissRequest = { showModerationAppeal = false },
            title = { Text("Request a Market Review") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Tell moderators why this listing should be reconsidered.")
                    OutlinedTextField(
                        value = moderationAppealReason,
                        onValueChange = { moderationAppealReason = it.take(1000) },
                        label = { Text("Review explanation") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRequestModerationReview(item, moderationAppealReason.trim())
                        showModerationAppeal = false
                        moderationAppealReason = ""
                    },
                    enabled = moderationAppealReason.trim().length >= 15
                ) { Text("Submit for Review") }
            },
            dismissButton = {
                TextButton(onClick = { showModerationAppeal = false }) { Text("Cancel") }
            }
        )
    }

    if (showOfferDialog) {
        AlertDialog(
            onDismissRequest = { showOfferDialog = false },
            title = { Text("Offer a Price", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Offers are private. Payment is not collected here.")
                    OutlinedTextField(
                        value = offerPrice,
                        onValueChange = { offerPrice = it.filter(Char::isDigit).take(12) },
                        label = { Text("Your offer (₦)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = offerMessage,
                        onValueChange = { offerMessage = it.take(500) },
                        label = { Text("Message to seller (optional)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onMakeOffer(item, offerPrice.toLong(), offerMessage)
                        showOfferDialog = false
                    },
                    enabled = offerPrice.toLongOrNull()?.let { it > 0 && it <= item.price * 3 } == true
                ) { Text("Send Offer") }
            },
            dismissButton = {
                TextButton(onClick = { showOfferDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showOrderDialog) {
        AlertDialog(
            onDismissRequest = { showOrderDialog = false },
            title = { Text("Send purchase request", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "BLINK will create a tracked order request for the seller. Payment is not taken in this screen; agree on pickup, delivery and payment with the seller in BLINK DM."
                    )
                    if (availableQuantity > 1) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Quantity", modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            OutlinedButton(
                                onClick = { quantity = (quantity - 1).coerceAtLeast(1) },
                                enabled = quantity > 1
                            ) { Text("−") }
                            Text(
                                quantity.toString(),
                                modifier = Modifier.padding(horizontal = 14.dp),
                                fontWeight = FontWeight.Bold
                            )
                            OutlinedButton(
                                onClick = { quantity = (quantity + 1).coerceAtMost(availableQuantity.coerceAtMost(20)) },
                                enabled = quantity < availableQuantity.coerceAtMost(20)
                            ) { Text("+") }
                        }
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(MarketTokens.ButtonRadius),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("Request total", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                "₦${nairaFormat.format(item.price * quantity)}",
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Black,
                                color = BlinkPink
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showOrderDialog = false
                        onRequestOrder(item, quantity)
                    },
                    enabled = !isSubmittingOrder && available && quantity <= availableQuantity,
                    colors = ButtonDefaults.buttonColors(containerColor = BlinkPink)
                ) {
                    Text("Send request")
                }
            },
            dismissButton = {
                TextButton(onClick = { showOrderDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showReportDialog) {
        AlertDialog(
            onDismissRequest = { showReportDialog = false },
            title = { Text("Report listing", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("Misleading listing", "Suspected scam", "Prohibited item", "Duplicate / spam").forEach { reason ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { reportReason = reason }
                        ) {
                            RadioButton(selected = reportReason == reason, onClick = { reportReason = reason })
                            Text(reason)
                        }
                    }
                    OutlinedTextField(
                        value = reportDetails,
                        onValueChange = { if (it.length <= 1000) reportDetails = it },
                        label = { Text("Extra details (optional)") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showReportDialog = false
                        onReport(item, reportReason, reportDetails)
                        reportDetails = ""
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BlinkPink)
                ) { Text("Report") }
            },
            dismissButton = {
                TextButton(onClick = { showReportDialog = false }) { Text("Cancel") }
            }
        )
    }
    if (showRemoveConfirmation) {
        AlertDialog(
            onDismissRequest = { showRemoveConfirmation = false },
            title = { Text("Remove this listing?") },
            text = { Text("This listing will no longer be visible to buyers.") },
            confirmButton = {
                Button(onClick = {
                    showRemoveConfirmation = false
                    onDeleteListing(item)
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { showRemoveConfirmation = false }) { Text("Cancel") } }
        )
    }

}
