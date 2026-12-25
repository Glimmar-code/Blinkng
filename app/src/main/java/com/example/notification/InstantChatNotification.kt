package com.example.notification

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import com.example.MainActivity
import com.example.data.supabase.SupabaseService

/**
 * Fast path for direct-message notifications.
 *
 * Chat pushes must be rendered from the FCM payload immediately. In particular, do not
 * download an avatar before calling notify(): Android only gives onMessageReceived a short
 * execution window and a network fetch here can turn an instant push into a delayed/missed one.
 */
object InstantChatNotification {
    const val KEY_TEXT_REPLY = "blink_direct_reply_text"
    const val EXTRA_NOTIFICATION_ID = "blink_direct_reply_notification_id"
    const val EXTRA_CONVERSATION_ID = "blink_direct_reply_conversation_id"
    const val EXTRA_ORIGINAL_MESSAGE_ID = "blink_direct_reply_original_message_id"
    const val EXTRA_SENDER_USERNAME = "blink_direct_reply_sender_username"
    const val EXTRA_SENDER_NAME = "blink_direct_reply_sender_name"
    const val EXTRA_SENDER_AVATAR = "blink_direct_reply_sender_avatar"
    const val EXTRA_IS_GROUP_CONVERSATION = "blink_direct_reply_is_group_conversation"
    const val EXTRA_CONVERSATION_TITLE = "blink_direct_reply_conversation_title"

    private const val ACTION_DIRECT_REPLY = "com.example.notification.ACTION_DIRECT_REPLY"
    private const val GROUP_KEY_MESSAGES = "blink_group_messages"

    private fun isValidAccountId(userId: String): Boolean =
        userId.matches(Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"))

    private fun scopedMessageGroup(userId: String): String =
        if (isValidAccountId(userId))
            "$GROUP_KEY_MESSAGES:$userId"
        else GROUP_KEY_MESSAGES

    // Keep existing account-scoped, in-memory NotificationMessageHistory and stable
    // NotificationIdentity IDs. Only append a silent group summary when two or
    // more independent conversations are already visible in Android's shade.
    private fun updateGroupSummary(context: Context, userId: String, groupKey: String) {
        if (!isValidAccountId(userId)) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val children = runCatching {
            manager.activeNotifications.filter {
                it.notification.group == groupKey &&
                    it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0
            }
        }.getOrDefault(emptyList())
        val summaryId = positiveHash("blink-dm-group:$userId")
        if (children.size < 2) {
            NotificationManagerCompat.from(context).cancel(summaryId)
            return
        }
        val style = NotificationCompat.InboxStyle()
        children.mapNotNull {
            it.notification.extras.getCharSequence(Notification.EXTRA_TITLE)
                ?.toString()?.trim()?.takeIf(String::isNotBlank)
        }.distinct().take(5).forEach { style.addLine(it) }
        style.setSummaryText("${children.size} conversations")

        val inboxIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            data = Uri.parse("blink://notification/inbox/${Uri.encode(userId)}")
            putExtra(BlinkNotificationHelper.EXTRA_ACTION, BlinkNotificationHelper.ACTION_OPEN_MESSAGES)
        }
        val openInbox = PendingIntent.getActivity(
            context, summaryId, inboxIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        postNotification(
            context, summaryId,
            NotificationCompat.Builder(context, BlinkNotificationHelper.CHANNEL_MESSAGES)
                .setSmallIcon(com.example.R.drawable.ic_stat_blink)
                .setContentTitle("BLINK Messages (${children.size})")
                .setContentText("${children.size} conversations")
                .setStyle(style)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setGroup(groupKey)
                .setGroupSummary(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setContentIntent(openInbox)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .build()
        )
    }

    fun show(
        context: Context,
        senderUsername: String,
        senderName: String,
        messageText: String,
        senderAvatar: String = "",
        conversationId: String = "",
        messageId: String = "",
        isGroupConversation: Boolean = false,
        conversationTitle: String = ""
    ) {
        if (!BlinkNotificationHelper.hasNotificationPermission(context)) return
        if (!NotificationPreferenceStore.isAllowed(context, BlinkNotificationType.MESSAGE)) return
        if (conversationId.isNotBlank() &&
            ConversationNotificationMuteStore.isMuted(context, conversationId)
        ) return
        val accountId = runCatching { SupabaseService().getCurrentUserId().orEmpty() }.getOrDefault("")
        if (accountId.isBlank()) return
        val previewMode = NotificationPreferenceStore.chatPreviewMode(context)
        val displaySenderName = ChatNotificationPreviewPolicy.title(previewMode, senderName)
        val displayTitle = if (isGroupConversation) {
            conversationTitle.trim().ifBlank { "Group chat" }
        } else displaySenderName
        val displayText = ChatNotificationPreviewPolicy.body(previewMode, messageText)
        if (!MessageNotificationLedger.claim(context, messageId)) return
        BlinkNotificationHelper.createNotificationChannels(context)

        val stableConversationKey = conversationId.ifBlank { senderUsername }
        val notificationId = NotificationIdentity.conversationId(stableConversationKey)
        val sender = Person.Builder()
            .setName(displaySenderName)
            .setKey(senderUsername.ifBlank { stableConversationKey })
            .build()
        val me = Person.Builder().setName("You").setKey("blink_self").build()
        val groupKey = scopedMessageGroup(accountId)
        val previews = if (ChatNotificationPreviewPolicy.allowHistory(previewMode)) {
            NotificationMessageHistory.append(
                userId = accountId,
                conversationKey = stableConversationKey,
                messageId = messageId,
                text = displayText
            )
        } else {
            NotificationMessageHistory.clear()
            listOf(NotificationMessageHistory.Preview(messageId, displayText, System.currentTimeMillis()))
        }

        // Show a short conversation history without disk-caching private previews or
        // blocking FCM's time-limited handler with a network/avatar request.
        val messagingStyle = NotificationCompat.MessagingStyle(me)
            .setConversationTitle(displayTitle)
            .setGroupConversation(isGroupConversation)
        previews.forEach { entry ->
            messagingStyle.addMessage(entry.text, entry.timestampMillis, sender)
        }

        val contentIntent = buildChatPendingIntent(
            context = context,
            senderUsername = senderUsername,
            senderName = senderName,
            senderAvatar = senderAvatar,
            conversationId = conversationId,
            isGroupConversation = isGroupConversation
        )
        val replyAction = buildReplyAction(
            context = context,
            notificationId = notificationId,
            senderUsername = senderUsername,
            senderName = senderName,
            senderAvatar = senderAvatar,
            conversationId = conversationId,
            originalMessageId = messageId,
            isGroupConversation = isGroupConversation,
            conversationTitle = displayTitle
        )

        val notification = NotificationCompat.Builder(context, BlinkNotificationHelper.CHANNEL_MESSAGES)
            .setSmallIcon(com.example.R.drawable.ic_stat_blink)
            .setContentTitle(displayTitle)
            .setContentText(displayText)
            .setStyle(messagingStyle)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setShowWhen(true)
            .setWhen(System.currentTimeMillis())
            .setContentIntent(contentIntent)
            .addAction(replyAction)
            .setGroup(groupKey)
            .setGroupSummary(false)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()

        postNotification(context, notificationId, notification)
        updateGroupSummary(context, accountId, groupKey)
    }

    fun showReplyQueued(
        context: Context,
        notificationId: Int,
        senderName: String,
        replyText: String
    ) {
        if (!BlinkNotificationHelper.hasNotificationPermission(context)) return
        BlinkNotificationHelper.createNotificationChannels(context)
        val notification = NotificationCompat.Builder(context, BlinkNotificationHelper.CHANNEL_MESSAGES)
            .setSmallIcon(com.example.R.drawable.ic_stat_blink)
            .setContentTitle("Sending to ${senderName.ifBlank { "Blink user" }}")
            .setContentText(replyText)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setRemoteInputHistory(arrayOf(replyText))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        postNotification(context, notificationId, notification)
    }

    fun showReplySent(
        context: Context,
        notificationId: Int,
        senderName: String,
        replyText: String
    ) {
        if (!BlinkNotificationHelper.hasNotificationPermission(context)) return
        val notification = NotificationCompat.Builder(context, BlinkNotificationHelper.CHANNEL_MESSAGES)
            .setSmallIcon(com.example.R.drawable.ic_stat_blink)
            .setContentTitle("Reply sent to ${senderName.ifBlank { "Blink user" }}")
            .setContentText(replyText)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setRemoteInputHistory(arrayOf(replyText))
            .setTimeoutAfter(3_000L)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        postNotification(context, notificationId, notification)
    }

    fun showReplyWaiting(
        context: Context,
        notificationId: Int,
        senderName: String,
        replyText: String
    ) {
        if (!BlinkNotificationHelper.hasNotificationPermission(context)) return
        val notification = NotificationCompat.Builder(context, BlinkNotificationHelper.CHANNEL_MESSAGES)
            .setSmallIcon(com.example.R.drawable.ic_stat_blink)
            .setContentTitle("Reply waiting for connection")
            .setContentText("To ${senderName.ifBlank { "Blink user" }}: $replyText")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setRemoteInputHistory(arrayOf(replyText))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        postNotification(context, notificationId, notification)
    }

    private fun buildReplyAction(
        context: Context,
        notificationId: Int,
        senderUsername: String,
        senderName: String,
        senderAvatar: String,
        conversationId: String,
        originalMessageId: String,
        isGroupConversation: Boolean,
        conversationTitle: String
    ): NotificationCompat.Action {
        val remoteInput = RemoteInput.Builder(KEY_TEXT_REPLY)
            .setLabel("Reply")
            .build()

        val replyIntent = Intent(context, NotificationReplyReceiver::class.java).apply {
            action = ACTION_DIRECT_REPLY
            // Intent extras do not participate in PendingIntent identity, so give each
            // conversation a distinct data URI as well as a distinct request code.
            data = Uri.parse("blink://notification/reply/${Uri.encode(conversationId.ifBlank { senderUsername })}")
            putExtra(EXTRA_NOTIFICATION_ID, notificationId)
            putExtra(EXTRA_CONVERSATION_ID, conversationId)
            putExtra(EXTRA_ORIGINAL_MESSAGE_ID, originalMessageId)
            putExtra(EXTRA_SENDER_USERNAME, senderUsername)
            putExtra(EXTRA_SENDER_NAME, senderName)
            putExtra(EXTRA_SENDER_AVATAR, senderAvatar)
            putExtra(EXTRA_IS_GROUP_CONVERSATION, isGroupConversation)
            putExtra(EXTRA_CONVERSATION_TITLE, conversationTitle)
        }
        val replyPendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId,
            replyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )

        return NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            "Reply",
            replyPendingIntent
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(true)
            .setShowsUserInterface(false)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .build()
    }

    private fun buildChatPendingIntent(
        context: Context,
        senderUsername: String,
        senderName: String,
        senderAvatar: String,
        conversationId: String,
        isGroupConversation: Boolean
    ): PendingIntent {
        val stableRoute = conversationId.ifBlank { senderUsername }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            data = Uri.parse("blink://chat/${Uri.encode(stableRoute)}")
            putExtra(BlinkNotificationHelper.EXTRA_ACTION, BlinkNotificationHelper.ACTION_OPEN_CHAT)
            putExtra(BlinkNotificationHelper.EXTRA_PARTNER_USERNAME, senderUsername)
            putExtra(BlinkNotificationHelper.EXTRA_PARTNER_NAME, senderName)
            putExtra(BlinkNotificationHelper.EXTRA_PARTNER_AVATAR, senderAvatar)
            putExtra(BlinkNotificationHelper.EXTRA_CHAT_CONVERSATION_ID, conversationId)
            putExtra(BlinkNotificationHelper.EXTRA_CHAT_IS_GROUP, isGroupConversation)
        }
        return PendingIntent.getActivity(
            context,
            positiveHash(stableRoute),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Lint cannot infer the runtime permission contract hidden behind
     * BlinkNotificationHelper.hasNotificationPermission(), so the suppression is scoped to
     * this single guarded call. We still re-check immediately before notify and catch the
     * permission-revoked race instead of allowing a notification callback to crash.
     */
    @SuppressLint("MissingPermission")
    private fun postNotification(context: Context, notificationId: Int, notification: Notification) {
        if (!BlinkNotificationHelper.hasNotificationPermission(context)) return
        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (_: SecurityException) {
            // Permission can be revoked between the check and notify(). Skip safely.
        }
    }

    private fun positiveHash(value: String): Int = value.hashCode() and Int.MAX_VALUE
}
