package com.example.data.models

enum class NotificationFilter(val label: String, val icon: String) {
    ALL("All", "🔔"),
    COMMENTS("Mentions & Comments", "💬"),
    LIKES("Likes & Saves", "❤️"),
    MARKET("Campus & Market", "🛍️")
}

data class PollOption(
    val id: String,
    val text: String,
    var votes: Int = 0,
    var isVotedByMe: Boolean = false
)

data class PostPoll(
    val question: String,
    val options: List<PollOption>,
    val totalVotes: Int = 0,
    val hasVoted: Boolean = false,
    val allowsMultiple: Boolean = false,
    val expiresAtMillis: Long? = null
)

data class CreatePostRequest(
    val clientRequestId: String,
    val text: String,
    val faculty: String,
    val imageUris: List<String> = emptyList(),
    val videoUri: String? = null,
    val tags: List<String> = emptyList(),
    val mentions: List<String> = emptyList(),
    val poll: PostPoll? = null,
    val isReel: Boolean = false,
    val audience: String = "Everyone",
    val category: String = "Campus Life",
    val location: String? = null,
    val linkUrl: String? = null,
    val allowComments: Boolean = true,
    val hideLikes: Boolean = false,
    val isPinned: Boolean = false,
    val isDisappearing: Boolean = false,
    val audioTitle: String? = null,
    val altText: String? = null,
    val textStyle: String? = null
)

data class FeedPost(
    val id: String,
    val author: String,
    val authorAvatar: String,
    val facultyTag: String = "",
    val isVerified: Boolean = false,
    val verificationBadge: VerificationBadge = VerificationBadge.NONE,
    val authorIsVip: Boolean = false,
    val timeAgo: String,
    val text: String,
    val images: List<String> = emptyList(),
    var likes: Int,
    var isLiked: Boolean = false,
    var commentsCount: Int,
    var sharesCount: Int,
    var repostsCount: Int = 0,
    var isRepostedByMe: Boolean = false,
    val repostId: String? = null,
    val repostedById: String? = null,
    val repostedByUsername: String? = null,
    var viewsCount: Int = 0,
    /** Public aggregate supplied by the authenticated backend; null when unavailable. */
    var savesCount: Int? = null,
    var isBookmarked: Boolean = false,
    val isReel: Boolean = false,
    val videoDuration: String = "0:00",
    val videoUrl: String? = null,
    val tags: List<String> = emptyList(),
    val mentions: List<String> = emptyList(),
    val poll: PostPoll? = null,
    val audience: String = "Everyone",
    val category: String = "Campus Life",
    val location: String? = null,
    val linkUrl: String? = null,
    val allowComments: Boolean = true,
    val hideLikes: Boolean = false,
    val isPinned: Boolean = false,
    val isDisappearing: Boolean = false,
    val audioTitle: String? = null,
    val altText: String? = null,
    val isSponsored: Boolean = false,
    val adLabel: String? = null,
    val adCta: String? = null,
    val createdAt: String = "",
    val authorUsername: String = "",
    /** Public author UUID from the server; needed for Follow when the profile list is partial. */
    val authorProfileId: String = "",
    val textStyle: String? = null,
    /** Cursor RPC flag; null for legacy endpoints without explicit pagination metadata. */
    val hasMore: Boolean? = null,
    /** Author verification expiry supplied by the public profile projection. */
    val authorVerificationExpiresAtMillis: Long = 0L,
    val authorVerificationActiveFromServer: Boolean? = null
) {
    fun hasActiveVerification(nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (verificationBadge == VerificationBadge.NONE) return false
        return when {
            authorVerificationExpiresAtMillis > 0L -> authorVerificationExpiresAtMillis > nowMillis
            verificationBadge == VerificationBadge.GOLD -> true
            authorVerificationActiveFromServer != null -> authorVerificationActiveFromServer == true
            else -> false
        }
    }
}

data class PostDraft(
    val id: String = "draft_${System.currentTimeMillis()}",
    val text: String = "",
    val faculty: String = "SIMME",
    val imageUri: String? = null,
    val videoUri: String? = null,
    val isReel: Boolean = false,
    val tags: List<String> = emptyList(),
    val mentions: List<String> = emptyList(),
    val category: String = "Campus Life",
    val audience: String = "Everyone",
    val location: String? = null,
    val linkUrl: String? = null,
    val allowComments: Boolean = true,
    val hideLikes: Boolean = false,
    val isPinned: Boolean = false,
    val isDisappearing: Boolean = false,
    val pollQuestion: String = "",
    val pollOptions: List<String> = emptyList(),
    val pollDurationHours: Int = 24,
    val savedAtTimestamp: Long = System.currentTimeMillis(),
    val audioTrack: String? = null,
    val altText: String? = null,
    val textStyle: String? = null
)

data class ScheduledPost(
    val id: String = "sched_${System.currentTimeMillis()}",
    val post: FeedPost,
    val scheduledTimeMillis: Long,
    val scheduledTimeFormatted: String,
    val status: String = "pending",
    val errorMessage: String? = null
)

data class Story(
    val id: String,
    val username: String,
    val avatar: String,
    val hasUnseen: Boolean = true,
    val isUser: Boolean = false,
    val storyImage: String = "",
    val caption: String = "",
    val timeAgo: String = "",
    val faculty: String = "",
    val university: String = "",
    val likesCount: Int = 0,
    val isLiked: Boolean = false,
    val verificationBadge: VerificationBadge = VerificationBadge.NONE,
    val isVip: Boolean = false,
    val displayName: String = ""
) {
    val displayLabel: String
        get() = displayName.trim().ifBlank { username.trim().removePrefix("@") }
}

data class ActivityItem(
    val id: String,
    val user: String,
    val avatar: String,
    val action: String,
    val time: String,
    val rawTimestamp: String = "",
    val isUnread: Boolean = false,
    val category: NotificationFilter = NotificationFilter.ALL,
    val targetPostId: String? = null,
    val targetMarketId: String? = null,
    val targetUsername: String? = null,
    val targetType: String? = null,
    // Stable backend entity key, including the id shared by official notice mirrors.
    val previewText: String? = null,
    val verificationBadge: VerificationBadge = VerificationBadge.NONE,
    val actorIsVip: Boolean = false,
    val vipPriority: Boolean = false,
    val targetEntityId: String? = null,
    val targetResourceId: String? = null,
    val eventType: String? = null // Backend event identity, not display copy
)

data class MarketItem(
    val id: String,
    val title: String,
    val price: Long,
    val images: List<String>,
    val sellerUsername: String,
    val sellerAvatar: String,
    val sellerName: String,
    val sellerPhone: String = "",
    val sellerWhatsapp: String = "",
    val sellerIsVerified: Boolean = false,
    val verificationBadge: VerificationBadge = VerificationBadge.NONE,
    val sellerIsVip: Boolean = false,
    val sellerRating: Double = 0.0,
    val sellerReviewCount: Int = 0,
    val university: String = "",
    val location: String = "",
    val category: String,
    val condition: String = "Like New",
    val description: String,
    val postedTime: String = "Recently",
    val isFeatured: Boolean = false,
    val isSold: Boolean = false,
    val quantity: Int = 1,
    val currency: String = "NGN",
    val status: String = "active",
    val isNegotiable: Boolean = false,
    val deliveryMethod: String = "meetup",
    val pickupLocation: String = "",
    val viewsCount: Long = 0L,
    val savesCount: Long = 0L,
    val isSaved: Boolean = false,
    val createdAt: String = "",
    val sellerId: String = "",
    val videoUrl: String = "",
    val mediaDigest: String = "",
    val moderationState: String = "approved"
)

data class LeaderboardUser(
    val rank: Int,
    val username: String,
    val fullName: String,
    val avatar: String,
    val points: Int,
    val faculty: String,
    val university: String,
    val level: String,
    val streakDays: Int = 0,
    val coins: Int = 0,
    val bestStreak: Int = 0,
    val verificationBadge: VerificationBadge = VerificationBadge.NONE,
    val isVip: Boolean = false,
    val userId: String = "",
    val verificationExpiresAtMillis: Long = 0L,
    val verificationActiveFromServer: Boolean? = null
) {
    fun hasActiveVerification(nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (verificationBadge == VerificationBadge.NONE) return false
        return when {
            verificationExpiresAtMillis > 0L -> verificationExpiresAtMillis > nowMillis
            verificationBadge == VerificationBadge.GOLD -> true
            verificationActiveFromServer != null -> verificationActiveFromServer == true
            else -> false
        }
    }
}

data class GameActionResult(
    val awardedScore: Int = 0,
    val awardedCoins: Int = 0,
    val streak: Int = 0,
    val bestStreak: Int = 0
)

data class CommentReply(
    val id: String,
    val user: String,
    val avatar: String,
    val text: String,
    val time: String = "Just now",
    var likes: Int = 0,
    var isLiked: Boolean = false,
    val verificationBadge: VerificationBadge = VerificationBadge.NONE,
    val isVip: Boolean = false,
    val postId: String = "",
    val parentCommentId: String = "",
    val authorId: String = "",
    val displayName: String = "",
    val premiumStyleId: String? = null,
    val premiumStyleSource: String? = null,
)

data class Comment(
    val id: String,
    val user: String,
    val avatar: String,
    val text: String,
    val time: String,
    var likes: Int,
    var isLiked: Boolean = false,
    val replies: List<CommentReply> = emptyList(),
    val verificationBadge: VerificationBadge = VerificationBadge.NONE,
    val isVip: Boolean = false,
    val postId: String = "",
    val authorId: String = "",
    val displayName: String = "",
    val premiumStyleId: String? = null,
    val premiumStyleSource: String? = null,
)

enum class MessageStatus {
    SENDING,
    SENT,
    DELIVERED,
    READ,
    FAILED
}

data class ChatMessage(
    val id: String = "",
    val senderId: String = "",
    val text: String = "",
    val timestamp: String = "Just now",
    val isFromMe: Boolean = false,
    val conversationId: String? = null,
    val senderUsername: String = "",
    val receiverId: String = "",
    val receiverUsername: String = "",
    val rawTimestamp: String = "",
    val isRead: Boolean = true,
    val status: MessageStatus = MessageStatus.SENT,
    val isVoiceNote: Boolean = false,
    val voiceDuration: String = "",
    val attachedImageUrl: String? = null,
    val attachedVideoUrl: String? = null,
    val replyToMessageId: String? = null,
    val editedAt: String? = null,
    val deletedForEveryone: Boolean = false,
    val reactionCounts: Map<String, Int> = emptyMap(),
    val myReactions: Set<String> = emptySet(),
    val isStarred: Boolean = false,
    val isPinned: Boolean = false,
    val messageType: String = "text",
    val attachedAudioUrl: String? = null,
    val attachedDocumentUrl: String? = null,
    val attachmentName: String? = null,
    val attachmentMimeType: String? = null,
    val locationLabel: String? = null,
    val locationLatitude: Double? = null,
    val locationLongitude: Double? = null,
    val contactName: String? = null,
    val contactPhone: String? = null,
    val forwardedFromMessageId: String? = null,
    val isForwarded: Boolean = false,
    val localAttachmentUri: String? = null,
    // Additional private picture metadata, additive to main's richer message model.
    val uploadProgress: Int? = null,
    val voiceAudioUrl: String? = null,
    val attachedDocumentName: String? = null,
    val imageAlbumId: String? = null,
    val imageAlbumPosition: Int = 0,
    val imageAlbumSize: Int = 1,
    val imagePreviewUrl: String? = null,
    val imageViewOnce: Boolean = false
)

data class ChatConversation(
    val id: String,
    val partnerUsername: String,
    val partnerId: String = "",
    val partnerName: String,
    val partnerAvatar: String,
    val isOnline: Boolean = false,
    val lastMessage: String = "",
    val lastMessageTime: String = "",
    val lastMessageRawTime: String = "",
    val unreadCount: Int = 0,
    val isVerified: Boolean = false,
    val verificationBadge: VerificationBadge = VerificationBadge.NONE,
    val partnerIsVip: Boolean = false,
    val faculty: String = "SIMME",
    val lastSeen: String = "Last seen recently",
    val isMuted: Boolean = false,
    val messages: MutableList<ChatMessage> = mutableListOf(),
    val isArchived: Boolean = false,
    val isConversationPinned: Boolean = false,
    val isMarkedUnread: Boolean = false,
    val inboxCategory: String = "primary",
    val notificationMode: String = "all",
    val muteUntil: String? = null,
    val presenceLabel: String = "",
    val lastOutgoingStatus: MessageStatus? = null,
    val lastReceiptMessageId: String = "",
    /** Server-derived conversation kind. Never infer group-ness from a username. */
    val isGroup: Boolean = false
)

data class ChatPrivacySettings(
    val whoCanMessage: String = "everyone",
    val whoCanCall: String = "everyone",
    val whoCanGroupInvite: String = "everyone",
    val showOnline: Boolean = true,
    val showLastSeen: Boolean = true,
    val sendReadReceipts: Boolean = true,
    val showTyping: Boolean = true,
    val showRecording: Boolean = true,
    val showProfilePhotoInChat: Boolean = true,
    val allowLinkPreviews: Boolean = true,
    val notificationPreview: String = "full"
)
